package dev.universalprint.service

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.printservice.PrintJob
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** PDF (from the framework) -> bitmaps -> Gutenprint -> printer-specific stream -> TCP raw port. */
class JobRunner(private val context: Context, private val job: PrintJob) {
    private class Cancelled : RuntimeException()

    @Volatile private var cancelled = false
    @Volatile private var socket: Socket? = null

    fun cancel() {
        cancelled = true
        try { socket?.close() } catch (e: IOException) { }
    }

    private fun checkCancelled() {
        if (cancelled) throw Cancelled()
    }

    fun run() {
        if (cancelled) return
        val id = job.id.toString().replace(Regex("[^A-Za-z0-9]"), "_")
        val pdfFile = File(context.cacheDir, "job_$id.pdf")
        val spoolFile = File(context.cacheDir, "job_$id.prn")
        var handle = 0L
        try {
            val info = job.info
            val ep = Endpoint.parse(info.printerId?.localId ?: "") ?: throw IOException("Invalid printer id")
            val attrs = info.attributes
            val pfd = job.document.data ?: throw IOException("No document data")
            ParcelFileDescriptor.AutoCloseInputStream(pfd).use { input ->
                pdfFile.outputStream().use { input.copyTo(it) }
            }
            checkCancelled()

            val driver = PrinterStore(context).driverFor(ep.host, ep.port)

            // 1) IPP first: a printer that accepts PDF gets the document as is.
            val ipp = if (ep.isUsb) null else Ipp.lookup(context, ep.host)
            if (ipp != null && ipp.pdf) {
                try {
                    val ippPaper = if (ipp.caps.papers.isNotEmpty()) pickPaper(ipp.caps, attrs.mediaSize) else null
                    Ipp.printPdf(
                        context, ipp, pdfFile, info.label ?: "", max(1, info.copies), attrs, ippPaper, info.pages,
                    ) { socket = it }
                    checkCancelled()
                    job.complete()
                    return
                } catch (e: Cancelled) {
                    throw e
                } catch (e: Exception) {
                    if (cancelled) throw Cancelled()
                    if (driver == null) throw e
                    // 2) otherwise fall back to Gutenprint below
                }
            }

            if (driver == null) throw IOException(context.getString(R.string.err_no_driver))
            Gutenprint.ensureReady(context)
            val caps = Gutenprint.caps(context, driver)
            if (caps.papers.isEmpty() || caps.resolutions.isEmpty()) throw IOException("Driver reports no paper sizes or resolutions")
            val paper = pickPaper(caps, attrs.mediaSize)
            val res = pickResolution(caps, attrs.resolution)
            val color = attrs.colorMode != PrintAttributes.COLOR_MODE_MONOCHROME && caps.color

            // Android "long edge" = Gutenprint DuplexNoTumble, "short edge" = DuplexTumble (paper printed upright).
            val duplex = when {
                attrs.duplexMode == PrintAttributes.DUPLEX_MODE_LONG_EDGE && caps.duplexLong -> "DuplexNoTumble"
                attrs.duplexMode == PrintAttributes.DUPLEX_MODE_SHORT_EDGE && caps.duplexShort -> "DuplexTumble"
                else -> ""
            }
            handle = NativeGutenprint.nativeBeginJob(driver, spoolFile.absolutePath, paper.name, res.name, duplex, color, false, emptyArray())
            if (handle == 0L) throw IOException("Gutenprint could not start the job")
            val pi = NativeGutenprint.nativePageInfo(handle)
            val pageW = pi[0]
            val pageH = pi[1]

            var dpi = min(res.x, res.y).coerceIn(150, 300).toDouble()
            while ((pageW * dpi / 72).roundToInt().toLong() * (pageH * dpi / 72).roundToInt() > MAX_PIXELS) dpi *= 0.85
            val tw = (pageW * dpi / 72).roundToInt()
            val th = (pageH * dpi / 72).roundToInt()

            val fd = ParcelFileDescriptor.open(pdfFile, ParcelFileDescriptor.MODE_READ_ONLY)
            val renderer = PdfRenderer(fd)
            try {
                for (index in pageIndexes(info.pages, renderer.pageCount)) {
                    checkCancelled()
                    val page = renderer.openPage(index)
                    try {
                        val rotate = (page.width > page.height) != (pageW > pageH)
                        val bw = if (rotate) th else tw
                        val bh = if (rotate) tw else th
                        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                        try {
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                            if (!NativeGutenprint.nativePrintPage(handle, bmp, rotate)) {
                                throw IOException("Gutenprint failed to render page ${index + 1}")
                            }
                        } finally {
                            bmp.recycle()
                        }
                    } finally {
                        page.close()
                    }
                }
            } finally {
                renderer.close()
                fd.close()
            }
            checkCancelled()
            val ok = NativeGutenprint.nativeEndJob(handle)
            handle = 0L
            if (!ok) throw IOException("Gutenprint failed to finish the job")

            if (ep.isUsb) {
                UsbAccess.send(context, ep.host, spoolFile, max(1, info.copies)) { checkCancelled() }
            } else {
                send(ep, spoolFile, max(1, info.copies))
            }
            checkCancelled()
            job.complete()
        } catch (e: Cancelled) {
            // the framework already knows
        } catch (e: OutOfMemoryError) {
            fail("Out of memory while rendering the page")
        } catch (e: Exception) {
            if (!cancelled) fail(e.message ?: e.javaClass.simpleName)
        } finally {
            if (handle != 0L) NativeGutenprint.nativeAbortJob(handle)
            pdfFile.delete()
            spoolFile.delete()
        }
    }

    private fun fail(message: String) {
        try { job.fail(message) } catch (e: IllegalStateException) { }
    }

    private fun send(ep: Endpoint, file: File, copies: Int) {
        val s = Socket()
        socket = s
        try {
            Net.bindToLan(context, s)
            s.connect(InetSocketAddress(ep.host, ep.port), 8000)
            val out = BufferedOutputStream(s.getOutputStream(), 64 * 1024)
            repeat(copies) {
                checkCancelled()
                file.inputStream().use { it.copyTo(out) }
            }
            out.flush()
            try { s.shutdownOutput() } catch (e: IOException) { }
        } finally {
            try { s.close() } catch (e: IOException) { }
            socket = null
        }
    }

    private fun pageIndexes(ranges: Array<PageRange>?, count: Int): List<Int> {
        if (ranges == null || ranges.isEmpty()) return (0 until count).toList()
        val set = sortedSetOf<Int>()
        for (r in ranges) {
            for (p in max(0, r.start)..min(r.end, count - 1)) set.add(p)
        }
        return if (set.isEmpty()) (0 until count).toList() else set.toList()
    }

    private fun mils(pt: Float) = pt / 72f * 1000f

    private fun pickPaper(caps: Caps, ms: PrintAttributes.MediaSize?): Paper {
        val def = caps.papers[caps.defaultPaperIdx]
        if (ms == null) return def
        // The id we advertised ("gp_<name>") tells plain and borderless sizes of equal dimensions apart.
        caps.papers.firstOrNull { "gp_${it.name}" == ms.id }?.let { return it }
        val w = min(ms.widthMils, ms.heightMils)
        val h = max(ms.widthMils, ms.heightMils)
        return caps.papers.filter { !it.borderless }.minByOrNull {
            abs(mils(min(it.wPt, it.hPt)) - w) + abs(mils(max(it.wPt, it.hPt)) - h)
        } ?: def
    }

    private fun pickResolution(caps: Caps, r: PrintAttributes.Resolution?): Res {
        val def = caps.resolutions[caps.defaultResIdx]
        if (r == null) return def
        return caps.resolutions.minByOrNull { abs(it.x - r.horizontalDpi) + abs(it.y - r.verticalDpi) } ?: def
    }

    private companion object {
        const val MAX_PIXELS = 14_000_000L
    }
}
