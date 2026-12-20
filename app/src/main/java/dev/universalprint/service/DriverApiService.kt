package dev.universalprint.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import com.niceprint.gutenprintplugin.IGutenprintPlugin
import com.niceprint.gutenprintplugin.IPrintCallback
import com.niceprint.gutenprintplugin.PrintRequest
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Direct (bound-service) interface for host applications such as NicePrint: the host chooses the printer
 * model, paper, copies and options itself and receives the printer-ready byte stream through a descriptor.
 * No package-name or signature checks: any application may bind to it.
 *
 * Bind with an explicit intent: action "dev.universalprint.service.BIND", package "dev.universalprint.service".
 * The AIDL contract (package com.niceprint.gutenprintplugin) is unchanged from the earlier Gutenprint plugin.
 */
class DriverApiService : Service() {
    private val cancelled = ConcurrentHashMap<String, Boolean>()
    private val handles = ConcurrentHashMap<String, Long>()  // native job of every running job (for cancel)
    private val executor = Executors.newSingleThreadExecutor()

    override fun onBind(intent: Intent?): IBinder = binder

    // ---- keep the process running while a job is in flight (the host app may be minimised) ----
    private val lock = Any()
    private var active = 0
    private var wake: PowerManager.WakeLock? = null

    private fun jobBegin() {
        synchronized(lock) {
            active++
            if (active == 1) {
                try {
                    val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                    wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "universalprint:job").apply {
                        setReferenceCounted(false)
                        acquire(30 * 60 * 1000L)
                    }
                } catch (e: Exception) { }
                try {
                    val i = Intent(this, DriverApiService::class.java)
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(i) else startService(i)
                } catch (e: Exception) {
                    // the system may refuse to start a foreground service from the background: the job still runs
                }
            }
        }
    }

    private fun jobEnd() {
        synchronized(lock) {
            if (active > 0) active--
            if (active == 0) {
                try { if (wake?.isHeld == true) wake?.release() } catch (e: Exception) { }
                wake = null
                try { stopForeground(true) } catch (e: Exception) { }
                stopSelf()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        var ok = false
        synchronized(lock) {
            if (active > 0) {
                try {
                    val n = notification()
                    if (Build.VERSION.SDK_INT >= 29)
                        startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
                    else startForeground(NOTIFICATION_ID, n)
                    ok = true
                } catch (e: Exception) { }
            }
        }
        // a service started as foreground must either call startForeground or stop at once
        if (!ok) stopSelf()
        return START_NOT_STICKY
    }

    private fun notification(): Notification {
        val b = if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.service_label), NotificationManager.IMPORTANCE_LOW))
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        return b.setSmallIcon(R.drawable.ic_print)
            .setContentTitle(getString(R.string.service_label))
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }

    private val binder = object : IGutenprintPlugin.Stub() {
        override fun getApiVersion(): Int = 5

        override fun getGutenprintVersion(): String = "universalprint"

        override fun listPrinters(): Array<String> =
            Gutenprint.models(this@DriverApiService).map {
                val family = it.name.substringBefore(' ')
                "${it.driver}$US${it.name}$US$family"
            }.toTypedArray()

        override fun describeOptions(driver: String?, options: Bundle?): Array<String>? {
            if (driver == null) return null
            val caps = try { Gutenprint.caps(this@DriverApiService, driver) } catch (e: Throwable) { return null }
            if (caps.papers.isEmpty()) return null
            val out = ArrayList<String>()
            val plain = caps.papers.filter { !it.borderless }.ifEmpty { caps.papers }
            out += entry("PageSize", "Page size", "string", caps.papers[caps.defaultPaperIdx].name,
                plain.map { it.name to it.text })
            if (caps.resolutions.isNotEmpty())
                out += entry("Resolution", "Resolution", "string", caps.resolutions[caps.defaultResIdx].name,
                    caps.resolutions.map { it.name to it.text })
            if (caps.color && caps.mono)
                out += entry("PrintingMode", "Color", "string", "Color", listOf("Color" to "Color", "BW" to "Black and white"))
            if (caps.duplexLong || caps.duplexShort) {
                val v = ArrayList<Pair<String, String>>()
                v += "None" to "Off"
                if (caps.duplexLong) v += "DuplexNoTumble" to "Long edge"
                if (caps.duplexShort) v += "DuplexTumble" to "Short edge"
                out += entry("Duplex", "Two-sided", "string", "None", v)
            }
            if (caps.fullBleed || caps.papers.any { it.borderless })
                out += entry("FullBleed", "Borderless", "bool", "false", listOf("true" to "Yes", "false" to "No"))
            val titles = mapOf("MediaType" to "Media type", "InkType" to "Ink", "InputSlot" to "Paper source", "Quality" to "Quality")
            for ((name, title) in titles) {
                val o = caps.options[name] ?: continue
                if (o.values.isEmpty()) continue
                out += entry(name, title, "string", o.default ?: o.values[0].first, o.values)
            }
            return out.toTypedArray()
        }

        override fun getPageGeometry(driver: String?, options: Bundle?): DoubleArray? {
            if (driver == null) return null
            return try {
                val caps = Gutenprint.caps(this@DriverApiService, driver)
                val full = options?.getString("FullBleed") == "true"
                val p = choosePaper(caps, options?.getString("PageSize"), full && !caps.fullBleed)
                // borderless through the "FullBleed" parameter: Gutenprint makes the whole sheet printable
                if (full && caps.fullBleed)
                    return doubleArrayOf(p.wPt.toDouble(), p.hPt.toDouble(), 0.0, p.wPt.toDouble(), p.hPt.toDouble(), 0.0)
                doubleArrayOf(p.wPt.toDouble(), p.hPt.toDouble(), p.left.toDouble(), p.right.toDouble(),
                    p.bottom.toDouble(), p.top.toDouble())
            } catch (e: Throwable) { null }
        }

        override fun print(request: PrintRequest?, cb: IPrintCallback?): Boolean {
            if (request == null || cb == null || request.jobId == null || request.driver == null ||
                request.input == null || request.output == null) {
                try { request?.input?.close() } catch (e: IOException) { }
                try { request?.output?.close() } catch (e: IOException) { }
                return false
            }
            cancelled.remove(request.jobId)
            jobBegin()
            try {
                executor.execute {
                    try { Job(this@DriverApiService, request, cb, cancelled, handles).run() } finally { jobEnd() }
                }
            } catch (e: Exception) {
                jobEnd()
                try { request.input.close() } catch (x: IOException) { }
                try { request.output.close() } catch (x: IOException) { }
                return false
            }
            return true
        }

        override fun cancel(jobId: String?) {
            if (jobId == null) return
            cancelled[jobId] = true
            // the page that is printing right now is finished blank: the printer gets a proper end of page and ejects the sheet
            handles[jobId]?.let { NativeGutenprint.nativeCancel(it) }
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 7
        private const val CHANNEL = "print"
        private const val US = "\u001F"
        private const val RS = "\u001E"
        private const val MAX_PIXELS = 14_000_000L

        private fun entry(name: String, text: String, type: String, def: String, values: List<Pair<String, String>>): String =
            listOf(name, text, type, def, values.joinToString(RS) { "${it.first}=${it.second}" }).joinToString(US)

        fun choosePaper(caps: Caps, name: String?, full: Boolean): Paper {
            val def = caps.papers[caps.defaultPaperIdx]
            val plain = caps.papers.firstOrNull { !it.borderless && it.name == name }
                ?: caps.papers.firstOrNull { !it.borderless && it.name.equals(name, true) }
            if (!full) return plain ?: def
            val base = plain ?: def
            val borderless = caps.papers.filter { it.borderless }
            if (borderless.isEmpty()) return base
            borderless.filter { name != null && it.name.startsWith(name, true) }.minByOrNull { it.name.length }?.let { return it }
            return borderless.minByOrNull {
                Math.abs(min(it.wPt, it.hPt) - min(base.wPt, base.hPt)) + Math.abs(max(it.wPt, it.hPt) - max(base.wPt, base.hPt))
            } ?: base
        }
    }

    private class Cancelled : RuntimeException()

    private class Job(
        private val ctx: Context,
        private val r: PrintRequest,
        private val cb: IPrintCallback,
        private val cancelled: ConcurrentHashMap<String, Boolean>,
        private val handles: ConcurrentHashMap<String, Long>,
    ) {
        /** The last Gutenprint messages from this process's own log (readable without any permission). */
        private fun gutenprintLog(): String = try {
            val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "40", "GutenprintJNI:W", "*:S"))
            val lines = p.inputStream.bufferedReader().readLines().filter { it.contains("GutenprintJNI") }
                .map { it.substringAfter("GutenprintJNI:").trim() }.takeLast(4)
            if (lines.isEmpty()) "" else " (" + lines.joinToString("; ") + ")"
        } catch (e: Throwable) { "" }

        private fun check() { if (cancelled.containsKey(r.jobId)) throw Cancelled() }

        private fun report(f: () -> Unit) { try { f() } catch (e: Exception) { } }

        fun run() {
            val id = r.jobId
            val tag = UUID.randomUUID().toString()
            val srcFile = File(ctx.cacheDir, "api_$tag.src")
            val spool = File(ctx.cacheDir, "api_$tag.prn")
            var handle = 0L
            var pages = 0
            try {
                check()
                ParcelFileDescriptor.AutoCloseInputStream(r.input).use { input ->
                    srcFile.outputStream().use { input.copyTo(it) }
                }
                Gutenprint.ensureReady(ctx)
                val caps = Gutenprint.caps(ctx, r.driver)
                if (caps.papers.isEmpty() || caps.resolutions.isEmpty()) throw IOException("Driver reports no paper sizes or resolutions")
                val o = r.options ?: Bundle()
                val full = o.getString("FullBleed") == "true"
                // borderless is the "FullBleed" parameter when the driver has it, otherwise a borderless page size
                val viaParam = full && caps.fullBleed
                val paper = choosePaper(caps, o.getString("PageSize"), full && !viaParam)
                val wantedRes = caps.resolutions.firstOrNull { it.name == o.getString("Resolution") }
                val qualityText = o.getString("Quality")
                // "Resolution" wins; otherwise "Quality" picks a resolution (draft = lowest, high/photo = highest)
                val res = wantedRes ?: when (qualityLevel(qualityText)) {
                    0 -> caps.resolutions.first()
                    2, 3 -> caps.resolutions.last()
                    else -> caps.resolutions[caps.defaultResIdx]
                }
                // further Gutenprint options straight from the request; the driver itself ignores values it does not offer
                val extras = ArrayList<String>()
                for (name in listOf("MediaType", "InkType", "InputSlot")) {
                    val v = o.getString(name)
                    if (!v.isNullOrBlank()) { extras += name; extras += matchValue(caps.options[name], v) ?: v }
                }
                if (!qualityText.isNullOrBlank()) {
                    val opt = caps.options["Quality"]
                    if (opt != null) matchValue(opt, qualityText, true)?.let { extras += "Quality"; extras += it }
                }
                val color = o.getString("PrintingMode") != "BW" && caps.color
                val duplex = when (o.getString("Duplex")) {
                    "DuplexNoTumble" -> if (caps.duplexLong) "DuplexNoTumble" else ""
                    "DuplexTumble" -> if (caps.duplexShort) "DuplexTumble" else ""
                    else -> ""
                }
                // one copy: printer data goes straight into the host's pipe while the page is processed (cancel can end the page
                // blank and eject it); several copies need the whole job in a file first
                val stream = max(1, r.copies) == 1
                handle = NativeGutenprint.nativeBeginJob(r.driver, if (stream) "fd:${r.output.fd}" else spool.absolutePath, paper.name, res.name, duplex, color, viaParam, extras.toTypedArray())
                if (handle == 0L) throw IOException("Gutenprint could not start the job" + gutenprintLog())
                handles[id] = handle
                if (cancelled.containsKey(id)) NativeGutenprint.nativeCancel(handle)
                val pi = NativeGutenprint.nativePageInfo(handle)
                val pageW = pi[0]; val pageH = pi[1]

                // the render resolution is the one the host asked for in PrintRequest.inputDpi
                var dpi = r.inputDpi.coerceIn(72, 1200).toDouble()
                while ((pageW * dpi / 72).roundToInt().toLong() * (pageH * dpi / 72).roundToInt() > MAX_PIXELS) dpi *= 0.85
                val tw = (pageW * dpi / 72).roundToInt()
                val th = (pageH * dpi / 72).roundToInt()
                // target rectangle in points: whole page when borderless, imageable area otherwise
                val borderless = pi[2] <= 0.5f && pi[5] <= 0.5f && pi[3] >= pageW - 0.5f && pi[4] >= pageH - 0.5f
                val target = if (borderless || r.scaleMode == PrintRequest.SCALE_FILL && full)
                    RectF(0f, 0f, pageW, pageH) else RectF(pi[2], pi[5], pi[3], pi[4])

                val pdf = r.mimeType == "application/pdf"
                var renderer: PdfRenderer? = null
                var fd: ParcelFileDescriptor? = null
                try {
                    val list: List<Int>
                    if (pdf) {
                        fd = ParcelFileDescriptor.open(srcFile, ParcelFileDescriptor.MODE_READ_ONLY)
                        renderer = PdfRenderer(fd)
                        list = pageIndexes(r.pageRange, renderer.pageCount)
                    } else list = listOf(0)
                    for ((n, index) in list.withIndex()) {
                        check()
                        val sheet = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
                        try {
                            sheet.eraseColor(Color.WHITE)
                            if (pdf) drawPdf(renderer!!, index, sheet, target, dpi)
                            else drawImage(srcFile, sheet, target, dpi)
                            if (!NativeGutenprint.nativePrintPage(handle, sheet, false))
                                throw IOException("Gutenprint failed to render page ${n + 1}" + gutenprintLog())
                        } finally {
                            sheet.recycle()
                        }
                        pages++
                        val p = pages
                        report { cb.onProgress(id, p, list.size) }
                    }
                } finally {
                    renderer?.close()
                    fd?.close()
                }
                check()
                val ok = NativeGutenprint.nativeEndJob(handle)
                handle = 0L
                if (!ok) throw IOException("Gutenprint failed to finish the job")

                var bytes = 0L
                if (!stream) FileOutputStream(r.output.fileDescriptor).use { out ->
                    val buf = ByteArray(64 * 1024)
                    repeat(max(1, r.copies)) {
                        FileInputStream(spool).use { input ->
                            while (true) {
                                check()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                bytes += n
                            }
                        }
                    }
                    out.flush()
                }
                val b = bytes; val p = pages
                report { cb.onFinished(id, b, p) }
            } catch (e: Cancelled) {
                // finish the job properly (end of page / end of job commands) so the printer ejects the sheet
                if (handle != 0L) {
                    handles.remove(id)
                    val h = handle
                    handle = 0L
                    try { NativeGutenprint.nativeEndJob(h) } catch (x: Throwable) { }
                }
                report { cb.onError(id, 2, "Cancelled") }
            } catch (e: OutOfMemoryError) {
                report { cb.onError(id, 1, "Out of memory while rendering the page") }
            } catch (e: Throwable) {
                report { cb.onError(id, 1, e.message ?: e.javaClass.simpleName) }
            } finally {
                handles.remove(id)
                if (handle != 0L) NativeGutenprint.nativeAbortJob(handle)
                try { r.input.close() } catch (e: IOException) { }
                try { r.output.close() } catch (e: IOException) { }
                srcFile.delete()
                spool.delete()
                cancelled.remove(id)
            }
        }

        /** Where a source of size sw x sh lands on the sheet: centre and size in pixels, and whether it is turned 90 degrees. */
        private class Geo(val cx: Float, val cy: Float, val dw: Float, val dh: Float, val rotate: Boolean)

        private fun place(sw: Float, sh: Float, target: RectF, k: Float): Geo {
            val rw = target.width(); val rh = target.height()
            val rotate = r.scaleMode != PrintRequest.SCALE_STRETCH && r.autoRotate && ((sw > sh) != (rw > rh))
            val ew = if (rotate) sh else sw
            val eh = if (rotate) sw else sh
            val sx: Float; val sy: Float
            when (r.scaleMode) {
                PrintRequest.SCALE_STRETCH -> { sx = rw / ew; sy = rh / eh }
                PrintRequest.SCALE_FILL -> { val s = max(rw / ew, rh / eh); sx = s; sy = s }
                else -> { val s = min(rw / ew, rh / eh); sx = s; sy = s }
            }
            return Geo((target.left + rw / 2) * k, (target.top + rh / 2) * k, ew * sx * k, eh * sy * k, rotate)
        }

        private fun clipPx(c: Canvas, target: RectF, k: Float) =
            c.clipRect(target.left * k, target.top * k, target.right * k, target.bottom * k)

        private fun drawPdf(renderer: PdfRenderer, index: Int, sheet: Bitmap, target: RectF, dpi: Double) {
            val page = renderer.openPage(index)
            try {
                val k = (dpi / 72.0).toFloat()
                val g = place(page.width.toFloat(), page.height.toFloat(), target, k)
                // the page is rendered once, at its final pixel size, in its own orientation
                val bw = max(1, (if (g.rotate) g.dh else g.dw).roundToInt())
                val bh = max(1, (if (g.rotate) g.dw else g.dh).roundToInt())
                val src = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                try {
                    src.eraseColor(Color.WHITE)
                    page.render(src, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    val c = Canvas(sheet)
                    clipPx(c, target, k)
                    c.translate(g.cx, g.cy)
                    if (g.rotate) c.rotate(90f)
                    c.drawBitmap(src, -bw / 2f, -bh / 2f, null)
                } finally { src.recycle() }
            } finally { page.close() }
        }

        private fun drawImage(file: File, sheet: Bitmap, target: RectF, dpi: Double) {
            val opts = BitmapFactory.Options()
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888
            val src = BitmapFactory.decodeFile(file.absolutePath, opts) ?: throw IOException("Cannot decode the image")
            try {
                val k = (dpi / 72.0).toFloat()
                // the image is measured in points through its own resolution
                val inDpi = max(72, min(1200, r.inputDpi)).toFloat()
                val g = place(src.width * 72f / inDpi, src.height * 72f / inDpi, target, k)
                val sw = if (g.rotate) g.dh else g.dw
                val sh = if (g.rotate) g.dw else g.dh
                val c = Canvas(sheet)
                clipPx(c, target, k)
                c.translate(g.cx, g.cy)
                if (g.rotate) c.rotate(90f)
                c.scale(sw / src.width, sh / src.height)
                c.drawBitmap(src, -src.width / 2f, -src.height / 2f, Paint(Paint.FILTER_BITMAP_FLAG))
            } finally { src.recycle() }
        }

        /** 0 draft, 1 standard, 2 high, 3 photo; -1 unknown. */
        private fun qualityLevel(q: String?): Int {
            val t = q?.trim()?.lowercase() ?: return -1
            t.toIntOrNull()?.let { return it.coerceIn(0, 3) }
            return when {
                t.contains("draft") || t.contains("fast") || t.contains("econ") || t.contains("low") -> 0
                t.contains("photo") || t.contains("best") || t.contains("ultra") || t.contains("max") -> 3
                t.contains("high") || t.contains("fine") || t.contains("better") -> 2
                t.contains("standard") || t.contains("normal") || t.contains("medium") || t.contains("default") || t.contains("auto") -> 1
                else -> -1
            }
        }

        /** The driver's own name for a wanted value: exact (ignoring case) or, for Quality, the nearest by meaning. */
        private fun matchValue(opt: Opt?, wanted: String, byMeaning: Boolean = false): String? {
            if (opt == null) return null
            opt.values.firstOrNull { it.first.equals(wanted, true) || it.second.equals(wanted, true) }?.let { return it.first }
            if (!byMeaning) return null
            val level = qualityLevel(wanted)
            if (level < 0) return null
            return opt.values.firstOrNull { qualityLevel(it.first) == level }?.first
                ?: opt.values.firstOrNull { qualityLevel(it.second) == level }?.first
        }

        private fun pageIndexes(range: String?, count: Int): List<Int> {
            if (range.isNullOrBlank()) return (0 until count).toList()
            val set = sortedSetOf<Int>()
            for (part in range.split(',')) {
                val t = part.trim()
                if (t.isEmpty()) continue
                val ab = t.split('-')
                val a = ab[0].trim().toIntOrNull() ?: continue
                val b = if (ab.size > 1) ab[1].trim().toIntOrNull() ?: count else a
                for (p in max(1, a)..min(b, count)) set.add(p - 1)
            }
            return if (set.isEmpty()) (0 until count).toList() else set.toList()
        }
    }
}
