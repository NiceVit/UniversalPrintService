package dev.universalprint.service

import android.content.Context
import android.print.PageRange
import android.print.PrintAttributes
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

class IppException(val status: Int) : IOException("IPP status 0x%04x".format(status))

/** A printer that answered Get-Printer-Attributes. [caps] is built from its IPP attributes. */
data class IppPrinter(val host: String, val port: Int, val path: String, val pdf: Boolean, val caps: Caps) {
    val uri: String get() = "ipp://$host:$port/${path.trimStart('/')}"
}

/**
 * Minimal IPP/1.1 client (plain HTTP over a raw socket, no TLS): Get-Printer-Attributes and Print-Job with the
 * PDF the Android framework gives us. Used before Gutenprint; Gutenprint is the fallback.
 */
object Ipp {
    private const val OP_PRINT_JOB = 0x0002
    private const val OP_GET_ATTRS = 0x000B
    private const val TTL_MS = 60_000L

    private class Attr(val tag: Int, val value: ByteArray)
    private class Response(val status: Int, val attrs: Map<String, List<Attr>>) {
        fun strings(n: String) = attrs[n]?.map { String(it.value, Charsets.UTF_8) } ?: emptyList()
        fun ints(n: String) = attrs[n]?.filter { it.value.size == 4 }?.map { ByteBuffer.wrap(it.value).int } ?: emptyList()
        fun bool(n: String): Boolean? = attrs[n]?.firstOrNull()?.value?.firstOrNull()?.let { it.toInt() != 0 }
    }

    private val cache = ConcurrentHashMap<String, Pair<Long, IppPrinter?>>()

    // ---------- request encoding ----------

    private class Req(op: Int) {
        private val out = ByteArrayOutputStream()
        private val buf = ByteBuffer.allocate(8)

        init {
            out.write(0x01); out.write(0x01)  // IPP 1.1
            w16(op)
            w32(1)
        }

        private fun w16(v: Int) { out.write((v shr 8) and 0xff); out.write(v and 0xff) }
        private fun w32(v: Int) { w16(v ushr 16); w16(v and 0xffff) }

        fun group(tag: Int) = out.write(tag)

        fun attr(tag: Int, name: String, value: ByteArray) {
            out.write(tag)
            val n = name.toByteArray(Charsets.US_ASCII)
            w16(n.size); out.write(n)
            w16(value.size); out.write(value)
        }

        fun str(tag: Int, name: String, v: String) = attr(tag, name, v.toByteArray(Charsets.UTF_8))
        fun int(tag: Int, name: String, v: Int) = attr(tag, name, ByteBuffer.allocate(4).putInt(v).array())

        fun opAttrs(uri: String) {
            group(0x01)
            str(0x47, "attributes-charset", "utf-8")
            str(0x48, "attributes-natural-language", "en")
            str(0x45, "printer-uri", uri)
        }

        fun bytes(): ByteArray { out.write(0x03); return out.toByteArray() }
    }

    // ---------- HTTP transport ----------

    private fun readLine(i: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val c = i.read()
            if (c < 0) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) return sb.toString().trimEnd('\r')
            sb.append(c.toChar())
            if (sb.length > 8192) throw IOException("HTTP line too long")
        }
    }

    private fun readFully(i: BufferedInputStream, n: Int): ByteArray {
        val b = ByteArray(n)
        var off = 0
        while (off < n) {
            val r = i.read(b, off, n - off)
            if (r < 0) throw IOException("Unexpected end of HTTP body")
            off += r
        }
        return b
    }

    private fun exchange(
        ctx: Context, host: String, port: Int, path: String, ipp: ByteArray, file: File?,
        onSocket: ((Socket) -> Unit)?, connectMs: Int, readMs: Int,
    ): Response {
        val s = Socket()
        onSocket?.invoke(s)
        try {
            Net.bindToLan(ctx, s)
            s.connect(InetSocketAddress(host, port), connectMs)
            s.soTimeout = readMs
            val total = ipp.size + (file?.length() ?: 0L)
            val out = BufferedOutputStream(s.getOutputStream(), 64 * 1024)
            val head = "POST /${path.trimStart('/')} HTTP/1.1\r\nHost: $host:$port\r\n" +
                "User-Agent: UniversalPrint/1.0\r\nContent-Type: application/ipp\r\n" +
                "Content-Length: $total\r\nConnection: close\r\n\r\n"
            out.write(head.toByteArray(Charsets.ISO_8859_1))
            out.write(ipp)
            file?.inputStream()?.use { it.copyTo(out) }
            out.flush()

            val input = BufferedInputStream(s.getInputStream())
            val statusLine = readLine(input) ?: throw IOException("Empty HTTP response")
            val code = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("Bad HTTP status")
            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val idx = line.indexOf(':')
                if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
            }
            if (code != 200) throw IOException("HTTP $code")
            val body = when {
                headers["transfer-encoding"]?.contains("chunked", true) == true -> {
                    val bo = ByteArrayOutputStream()
                    while (true) {
                        val size = (readLine(input) ?: throw IOException("Bad chunk")).substringBefore(';').trim().toInt(16)
                        if (size == 0) break
                        bo.write(readFully(input, size))
                        readLine(input)
                        if (bo.size() > 4_000_000) throw IOException("Response too large")
                    }
                    bo.toByteArray()
                }
                headers["content-length"] != null -> {
                    val n = headers["content-length"]!!.toInt()
                    if (n > 4_000_000) throw IOException("Response too large")
                    readFully(input, n)
                }
                else -> input.readBytes()
            }
            return parse(body)
        } finally {
            try { s.close() } catch (e: IOException) { }
        }
    }

    private fun parse(body: ByteArray): Response {
        try {
            val b = ByteBuffer.wrap(body)
            b.position(2)  // version
            val status = b.short.toInt() and 0xffff
            b.int          // request id
            val map = LinkedHashMap<String, MutableList<Attr>>()
            var name = ""
            while (b.hasRemaining()) {
                val tag = b.get().toInt() and 0xff
                if (tag == 0x03) break
                if (tag <= 0x05) continue  // group delimiters
                val nl = b.short.toInt() and 0xffff
                if (nl > 0) {
                    val nb = ByteArray(nl); b.get(nb); name = String(nb, Charsets.US_ASCII)
                }
                val vl = b.short.toInt() and 0xffff
                val v = ByteArray(vl); b.get(v)
                map.getOrPut(name) { mutableListOf() }.add(Attr(tag, v))
            }
            return Response(status, map)
        } catch (e: BufferUnderflowException) {
            throw IOException("Malformed IPP response")
        }
    }

    // ---------- Get-Printer-Attributes -> Caps ----------

    private val sizeRe = Regex("_([0-9]+(?:\\.[0-9]+)?)x([0-9]+(?:\\.[0-9]+)?)(mm|in)$")

    private fun probe(ctx: Context, host: String, port: Int, path: String): IppPrinter? {
        val uri = "ipp://$host:$port/${path.trimStart('/')}"
        val r = Req(OP_GET_ATTRS)
        r.opAttrs(uri)
        val wanted = listOf(
            "document-format-supported", "media-supported", "media-default", "sides-supported",
            "print-color-mode-supported", "color-supported", "printer-resolution-supported",
            "media-left-margin-supported", "media-right-margin-supported",
            "media-top-margin-supported", "media-bottom-margin-supported",
        )
        wanted.forEachIndexed { i, n -> r.attr(0x44, if (i == 0) "requested-attributes" else "", n.toByteArray()) }
        val resp = exchange(ctx, host, port, path, r.bytes(), null, null, 2500, 5000)
        if (resp.status >= 0x0100) return null

        val pdf = resp.strings("document-format-supported").any { it.equals("application/pdf", true) }
        val defMedia = resp.strings("media-default").firstOrNull()

        var marginMm100 = -1
        for (n in listOf("media-left-margin-supported", "media-right-margin-supported",
            "media-top-margin-supported", "media-bottom-margin-supported")) {
            resp.ints(n).maxOrNull()?.let { marginMm100 = maxOf(marginMm100, it) }
        }
        val margin = if (marginMm100 >= 0) marginMm100 / 100f / 25.4f * 72f else 12f

        val seen = HashSet<Pair<Int, Int>>()
        val papers = ArrayList<Paper>()
        for (k in resp.strings("media-supported")) {
            if (k.startsWith("custom")) continue
            val m = sizeRe.find(k) ?: continue
            var w = m.groupValues[1].toFloat()
            var h = m.groupValues[2].toFloat()
            val f = if (m.groupValues[3] == "mm") 72f / 25.4f else 72f
            w *= f; h *= f
            if (w <= 0 || h <= 0) continue
            if (!seen.add(minOf(w, h).toInt() / 2 to maxOf(w, h).toInt() / 2)) continue
            val mid = k.split('_').getOrNull(1) ?: k
            papers += Paper(k, mid.replaceFirstChar { it.uppercase() }, w, h, margin, w - margin, h - margin, margin)
            if (papers.size >= 60) break
        }

        val resolutions = ArrayList<Res>()
        for (a in resp.attrs["printer-resolution-supported"] ?: emptyList()) {
            if (a.tag != 0x32 || a.value.size != 9) continue
            val bb = ByteBuffer.wrap(a.value)
            var x = bb.int; var y = bb.int
            if (bb.get().toInt() == 4) { x = (x * 2.54).toInt(); y = (y * 2.54).toInt() }  // dots per cm
            if (x > 0 && y > 0 && resolutions.none { it.x == x && it.y == y }) {
                resolutions += Res("$x", "$x dpi", x, y)
            }
        }
        if (resolutions.isEmpty()) resolutions += Res("300", "300 dpi", 300, 300)
        val sortedRes = resolutions.sortedBy { it.x.toLong() * it.y }.take(6)

        val modes = resp.strings("print-color-mode-supported")
        var color = modes.contains("color")
        var mono = modes.contains("monochrome")
        if (modes.isEmpty()) {
            when (resp.bool("color-supported")) {
                false -> mono = true
                else -> { color = true; mono = true }
            }
        }
        val sides = resp.strings("sides-supported")

        var dp = papers.indexOfFirst { it.name == defMedia }
        if (dp < 0) dp = papers.indexOfFirst { it.name.contains("a4") || it.name.contains("letter") }
        if (dp < 0) dp = 0
        val dr = sortedRes.indices.minByOrNull { abs(sortedRes[it].x - 300) } ?: 0
        val caps = Caps(
            papers, sortedRes, color, mono, dp, dr,
            duplexLong = sides.contains("two-sided-long-edge"),
            duplexShort = sides.contains("two-sided-short-edge"),
        )
        return IppPrinter(host, port, path, pdf, caps)
    }

    /** IPP description of the printer at [host], or null if it does not speak plain IPP. Cached for a minute. */
    fun lookup(ctx: Context, host: String): IppPrinter? {
        val now = System.currentTimeMillis()
        cache[host]?.let { if (now - it.first < TTL_MS) return it.second }
        val candidates = ArrayList<Pair<Int, String>>()
        PrinterStore(ctx).getIpp(host)?.let { candidates += it }
        candidates += listOf(631 to "ipp/print", 631 to "ipp")
        var result: IppPrinter? = null
        for ((port, path) in candidates.distinct()) {
            result = try { probe(ctx, host, port, path) } catch (e: Exception) { null }
            if (result != null) break
        }
        cache[host] = now to result
        return result
    }

    // ---------- Print-Job ----------

    fun printPdf(
        ctx: Context, p: IppPrinter, pdf: File, jobName: String, copies: Int,
        attrs: PrintAttributes, paper: Paper?, ranges: Array<PageRange>?, onSocket: (Socket) -> Unit,
    ) {
        val caps = p.caps
        val r = Req(OP_PRINT_JOB)
        r.opAttrs(p.uri)
        r.str(0x42, "requesting-user-name", "android")
        r.str(0x42, "job-name", jobName.ifBlank { "Print job" })
        r.str(0x49, "document-format", "application/pdf")
        r.group(0x02)
        if (copies > 1) r.int(0x21, "copies", copies)
        if (paper != null) r.str(0x44, "media", paper.name)
        if (caps.duplexLong || caps.duplexShort) {
            val sides = when {
                attrs.duplexMode == PrintAttributes.DUPLEX_MODE_LONG_EDGE && caps.duplexLong -> "two-sided-long-edge"
                attrs.duplexMode == PrintAttributes.DUPLEX_MODE_SHORT_EDGE && caps.duplexShort -> "two-sided-short-edge"
                else -> "one-sided"
            }
            r.str(0x44, "sides", sides)
        }
        if (attrs.colorMode == PrintAttributes.COLOR_MODE_MONOCHROME && caps.mono) {
            r.str(0x44, "print-color-mode", "monochrome")
        } else if (caps.color) {
            r.str(0x44, "print-color-mode", "color")
        }
        if (ranges != null && ranges.isNotEmpty() && ranges.none { it.start == 0 && it.end == Int.MAX_VALUE }) {
            ranges.forEachIndexed { i, pr ->
                val bb = ByteBuffer.allocate(8).putInt(pr.start + 1).putInt(pr.end + 1)
                r.attr(0x33, if (i == 0) "page-ranges" else "", bb.array())
            }
        }
        val resp = exchange(ctx, p.host, p.port, p.path, r.bytes(), pdf, onSocket, 8000, 120_000)
        if (resp.status >= 0x0100) throw IppException(resp.status)
    }
}
