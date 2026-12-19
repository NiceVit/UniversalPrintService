package dev.universalprint.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrinterCapabilitiesInfo
import android.print.PrinterId
import android.print.PrinterInfo
import android.printservice.PrinterDiscoverySession
import dev.universalprint.service.ui.AddPrinterActivity
import java.net.Inet4Address
import java.util.LinkedList
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min

/** Finds printers via mDNS (Bonjour) and merges them with printers the user added manually. */
class DiscoverySession(private val service: GutenprintPrintService) : PrinterDiscoverySession() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val store = PrinterStore(service)
    private val names = ConcurrentHashMap<String, String>() // localId -> display name
    private val nsd = service.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val listeners = ArrayList<NsdManager.DiscoveryListener>()
    private val queue = LinkedList<NsdServiceInfo>()
    private var resolving = false
    private var multicast: WifiManager.MulticastLock? = null

    // ---- PrinterDiscoverySession ----

    override fun onStartPrinterDiscovery(priorityList: MutableList<PrinterId>) {
        val saved = store.all()
        if (saved.isNotEmpty()) {
            addPrinters(saved.map { sp ->
                val ep = Endpoint(sp.host, sp.port)
                names[ep.localId] = displayName(sp)
                basicInfo(ep, displayName(sp), sp.driver)
            })
        }
        try {
            val wifi = service.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            multicast = wifi.createMulticastLock("universalprint").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) { }
        scanUsb()
        for (type in arrayOf("_pdl-datastream._tcp.", "_printer._tcp.", "_ipp._tcp.")) startNsd(type)
    }

    override fun onStopPrinterDiscovery() = stopNsd()

    override fun onValidatePrinters(printerIds: MutableList<PrinterId>) {
        printerIds.forEach { publishWithCaps(it) }
    }

    override fun onStartPrinterStateTracking(printerId: PrinterId) = publishWithCaps(printerId)

    override fun onStopPrinterStateTracking(printerId: PrinterId) {}

    override fun onDestroy() {
        stopNsd()
        worker.shutdownNow()
    }

    // ---- mDNS ----

    private fun startNsd(type: String) {
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onServiceFound(info: NsdServiceInfo) { main.post { enqueue(info) } }
            override fun onServiceLost(info: NsdServiceInfo) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
        }
        try {
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l)
            listeners += l
        } catch (e: Exception) { }
    }

    private fun stopNsd() {
        listeners.forEach { try { nsd.stopServiceDiscovery(it) } catch (e: Exception) { } }
        listeners.clear()
        queue.clear()
        try { multicast?.release() } catch (e: Exception) { }
        multicast = null
    }

    private fun enqueue(info: NsdServiceInfo) {
        queue.add(info)
        resolveNext()
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (resolving) return
        val info = queue.poll() ?: return
        resolving = true
        try {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    main.post { resolving = false; resolveNext() }
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    main.post { resolving = false; onResolved(serviceInfo); resolveNext() }
                }
            })
        } catch (e: Exception) {
            resolving = false
        }
    }

    private fun txt(info: NsdServiceInfo, key: String): String? =
        try { info.attributes[key]?.toString(Charsets.UTF_8)?.trim()?.takeIf { it.isNotEmpty() } } catch (e: Exception) { null }

    private fun onResolved(info: NsdServiceInfo) {
        if (isDestroyed) return
        val addr = info.host as? Inet4Address ?: return
        val host = addr.hostAddress ?: return
        if (info.serviceType.contains("_ipp._tcp")) {
            store.setIpp(host, info.port, txt(info, "rp") ?: "ipp/print")
        }
        val port = if (info.serviceType.contains("pdl-datastream")) info.port else 9100
        val ep = Endpoint(host, port)
        if (store.find(host, port) != null) return // user's own entry wins

        val hints = listOfNotNull(
            txt(info, "ty"),
            listOfNotNull(txt(info, "usb_MFG"), txt(info, "usb_MDL")).joinToString(" ").ifEmpty { null },
            txt(info, "product")?.trim('(', ')'),
            info.serviceName,
        )
        matchAndPublish(ep, hints, hints.firstOrNull() ?: host)
    }

    /** Model matching loads the native catalogue (slow on first use), so it runs off the main thread. */
    private fun matchAndPublish(ep: Endpoint, hints: List<String>, name: String) {
        worker.execute {
            var driver: String? = null
            try {
                for (h in hints) {
                    driver = Gutenprint.match(service, h)?.driver
                    if (driver != null) break
                }
            } catch (e: Throwable) { }
            if (driver != null) store.setAuto(ep.host, ep.port, driver)
            val ipp = !ep.isUsb && try { Ipp.lookup(service, ep.host) != null } catch (e: Throwable) { false }
            main.post {
                if (!isDestroyed) {
                    names[ep.localId] = name
                    addPrinters(listOf(basicInfo(ep, name, driver, ipp)))
                }
            }
        }
    }

    private fun scanUsb() {
        try {
            for (d in UsbAccess.list(service)) {
                val ep = Endpoint(UsbAccess.key(d), 0)
                if (store.find(ep.host, ep.port) != null) continue
                val hints = listOfNotNull(
                    listOfNotNull(d.manufacturerName, d.productName).joinToString(" ").ifBlank { null },
                    d.productName,
                )
                matchAndPublish(ep, hints, d.productName ?: "USB printer")
            }
        } catch (e: Exception) { }
    }

    // ---- PrinterInfo construction ----

    private fun displayName(sp: SavedPrinter) = sp.name.ifBlank { sp.host }

    private fun basicInfo(ep: Endpoint, name: String, driver: String?, ipp: Boolean = false): PrinterInfo =
        buildInfo(service.generatePrinterId(ep.localId), ep, name, driver, true, null, ipp)

    private fun publishWithCaps(id: PrinterId) {
        val ep = Endpoint.parse(id.localId) ?: return
        worker.execute {
            try {
                val driver = store.driverFor(ep.host, ep.port)
                val name = names[id.localId] ?: store.find(ep.host, ep.port)?.let { displayName(it) } ?: ep.host
                // IPP first: its capabilities (paper, duplex, colour) come straight from the printer.
                val ipp = if (ep.isUsb) null else try { Ipp.lookup(service, ep.host)?.takeIf { it.pdf } } catch (e: Throwable) { null }
                val reachable = when {
                    ipp != null -> true
                    ep.isUsb -> UsbAccess.find(service, ep.host) != null
                    else -> Net.isReachable(service, ep.host, ep.port, 2500)
                }
                val caps = ipp?.caps?.takeIf { it.papers.isNotEmpty() }
                    ?: driver?.let { try { Gutenprint.caps(service, it) } catch (e: Throwable) { null } }
                main.post {
                    if (!isDestroyed) addPrinters(listOf(buildInfo(id, ep, name, driver, reachable, caps, ipp != null)))
                }
            } catch (e: Exception) { }
        }
    }

    private fun buildInfo(
        id: PrinterId, ep: Endpoint, name: String, driver: String?, reachable: Boolean, caps: Caps?,
        ipp: Boolean = false,
    ): PrinterInfo {
        val usable = driver != null || ipp
        val status = if (!usable || !reachable) PrinterInfo.STATUS_UNAVAILABLE else PrinterInfo.STATUS_IDLE
        val b = PrinterInfo.Builder(id, name, status)
        b.setDescription(
            when {
                !usable -> service.getString(R.string.desc_select_model)
                ep.isUsb -> "USB"
                ipp -> "IPP ${ep.host}"
                else -> "${ep.host}:${ep.port}"
            },
        )
        if (!usable) {
            val i = Intent(service, AddPrinterActivity::class.java)
                .putExtra(AddPrinterActivity.EXTRA_HOST, ep.host)
                .putExtra(AddPrinterActivity.EXTRA_PORT, ep.port)
                .putExtra(AddPrinterActivity.EXTRA_NAME, name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            b.setInfoIntent(
                PendingIntent.getActivity(
                    service, ep.localId.hashCode(), i,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }
        if (caps != null) buildCapabilities(id, caps)?.let { b.setCapabilities(it) }
        return b.build()
    }

    private fun mils(pt: Float) = (pt / 72f * 1000f).toInt()

    private fun buildCapabilities(id: PrinterId, c: Caps): PrinterCapabilitiesInfo? {
        if (c.papers.isEmpty() || c.resolutions.isEmpty()) return null
        val b = PrinterCapabilitiesInfo.Builder(id)
        var ml = 0; var mt = 0; var mr = 0; var mb = 0
        c.papers.forEachIndexed { i, p ->
            val w = mils(min(p.wPt, p.hPt))
            val h = mils(max(p.wPt, p.hPt))
            b.addMediaSize(PrintAttributes.MediaSize("gp_${p.name}", p.text, w, h), i == c.defaultPaperIdx)
            if (!p.borderless) {  // borderless sizes would only hide the real hardware margins
                ml = max(ml, mils(p.left))
                mt = max(mt, mils(p.top))
                mr = max(mr, mils(p.wPt - p.right))
                mb = max(mb, mils(p.hPt - p.bottom))
            }
        }
        c.resolutions.forEachIndexed { i, r ->
            b.addResolution(PrintAttributes.Resolution("gp_${r.name}", r.text, r.x, r.y), i == c.defaultResIdx)
        }
        var modes = 0
        if (c.color) modes = modes or PrintAttributes.COLOR_MODE_COLOR
        if (c.mono) modes = modes or PrintAttributes.COLOR_MODE_MONOCHROME
        if (modes == 0) modes = PrintAttributes.COLOR_MODE_COLOR
        b.setColorModes(modes, if (c.color) PrintAttributes.COLOR_MODE_COLOR else PrintAttributes.COLOR_MODE_MONOCHROME)
        var duplex = PrintAttributes.DUPLEX_MODE_NONE
        if (c.duplexLong) duplex = duplex or PrintAttributes.DUPLEX_MODE_LONG_EDGE
        if (c.duplexShort) duplex = duplex or PrintAttributes.DUPLEX_MODE_SHORT_EDGE
        if (duplex != PrintAttributes.DUPLEX_MODE_NONE) {
            b.setDuplexModes(duplex or PrintAttributes.DUPLEX_MODE_NONE, PrintAttributes.DUPLEX_MODE_NONE)
        }
        b.setMinMargins(PrintAttributes.Margins(ml, mt, mr, mb))
        return b.build()
    }
}
