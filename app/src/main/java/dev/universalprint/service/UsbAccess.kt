package dev.universalprint.service

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** USB printers (interface class 7) over the Android USB host API: discovery and bulk-OUT transfer. */
object UsbAccess {
    private const val ACTION = "dev.universalprint.service.USB_PERMISSION"

    private fun manager(ctx: Context) = ctx.getSystemService(Context.USB_SERVICE) as UsbManager

    fun key(d: UsbDevice): String = "usb:%04x-%04x".format(d.vendorId, d.productId)

    private fun bulkOut(itf: UsbInterface): UsbEndpoint? {
        for (i in 0 until itf.endpointCount) {
            val e = itf.getEndpoint(i)
            if (e.type == UsbConstants.USB_ENDPOINT_XFER_BULK && e.direction == UsbConstants.USB_DIR_OUT) return e
        }
        return null
    }

    /** Printer interface with a bulk-OUT endpoint; IPP-over-USB (protocol 4) is skipped. */
    private fun printerInterface(d: UsbDevice): UsbInterface? {
        for (i in 0 until d.interfaceCount) {
            val itf = d.getInterface(i)
            if (itf.interfaceClass == UsbConstants.USB_CLASS_PRINTER && itf.interfaceProtocol != 4 && bulkOut(itf) != null) {
                return itf
            }
        }
        return null
    }

    fun list(ctx: Context): List<UsbDevice> = manager(ctx).deviceList.values.filter { printerInterface(it) != null }

    fun find(ctx: Context, key: String): UsbDevice? = list(ctx).firstOrNull { key(it) == key }

    private fun ensurePermission(ctx: Context, um: UsbManager, dev: UsbDevice): Boolean {
        if (um.hasPermission(dev)) return true
        val app = ctx.applicationContext
        val latch = CountDownLatch(1)
        var granted = false
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                granted = i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                latch.countDown()
            }
        }
        val filter = IntentFilter(ACTION)
        if (Build.VERSION.SDK_INT >= 33) {
            app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            app.registerReceiver(receiver, filter)
        }
        try {
            // The system fills in extras, so the PendingIntent must be mutable (explicit intent required).
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(app, 0, Intent(ACTION).setPackage(app.packageName), flags)
            um.requestPermission(dev, pi)
            latch.await(60, TimeUnit.SECONDS)
        } finally {
            try { app.unregisterReceiver(receiver) } catch (e: IllegalArgumentException) { }
        }
        return granted || um.hasPermission(dev)
    }

    fun send(ctx: Context, key: String, file: File, copies: Int, checkCancelled: () -> Unit) {
        val um = manager(ctx)
        val dev = find(ctx, key) ?: throw IOException("USB printer is not connected")
        if (!ensurePermission(ctx, um, dev)) throw IOException("USB permission denied")
        val itf = printerInterface(dev) ?: throw IOException("No printer interface")
        val ep = bulkOut(itf) ?: throw IOException("No bulk OUT endpoint")
        val conn = um.openDevice(dev) ?: throw IOException("Cannot open USB device")
        try {
            if (!conn.claimInterface(itf, true)) throw IOException("Cannot claim USB interface")
            val buf = ByteArray(16 * 1024)
            repeat(copies) {
                file.inputStream().use { input ->
                    while (true) {
                        checkCancelled()
                        val n = input.read(buf)
                        if (n < 0) break
                        var off = 0
                        while (off < n) {
                            val r = conn.bulkTransfer(ep, buf, off, n - off, 15_000)
                            if (r <= 0) throw IOException("USB transfer failed")
                            off += r
                        }
                    }
                }
            }
            conn.releaseInterface(itf)
        } finally {
            conn.close()
        }
    }
}
