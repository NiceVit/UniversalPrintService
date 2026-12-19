package dev.universalprint.service

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class SavedPrinter(val host: String, val port: Int, val name: String, val driver: String)

data class Endpoint(val host: String, val port: Int) {
    val localId: String get() = "$host|$port"

    /** USB printers use host "usb:<vid>-<pid>" and port 0. */
    val isUsb: Boolean get() = host.startsWith("usb:")

    companion object {
        fun parse(localId: String): Endpoint? {
            val i = localId.lastIndexOf('|')
            if (i <= 0) return null
            val port = localId.substring(i + 1).toIntOrNull() ?: return null
            return Endpoint(localId.substring(0, i), port)
        }
    }
}

/** Printers added by the user plus driver auto-matches remembered from discovery. */
class PrinterStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("printers", Context.MODE_PRIVATE)

    fun all(): List<SavedPrinter> {
        val raw = prefs.getString("saved", null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map {
                val o = arr.getJSONObject(it)
                SavedPrinter(o.getString("host"), o.getInt("port"), o.optString("name"), o.getString("driver"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun find(host: String, port: Int): SavedPrinter? = all().firstOrNull { it.host == host && it.port == port }

    @Synchronized
    fun save(p: SavedPrinter) {
        val list = all().filterNot { it.host == p.host && it.port == p.port } + p
        write(list)
    }

    @Synchronized
    fun remove(host: String, port: Int) {
        write(all().filterNot { it.host == host && it.port == port })
    }

    private fun write(list: List<SavedPrinter>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("host", it.host).put("port", it.port).put("name", it.name).put("driver", it.driver))
        }
        prefs.edit().putString("saved", arr.toString()).apply()
    }

    fun setAuto(host: String, port: Int, driver: String) {
        prefs.edit().putString("auto_$host|$port", driver).apply()
    }

    fun getAuto(host: String, port: Int): String? = prefs.getString("auto_$host|$port", null)

    /** Driver chosen by the user, otherwise the one auto-matched during discovery. */
    fun driverFor(host: String, port: Int): String? =
        find(host, port)?.driver?.takeIf { it.isNotEmpty() } ?: getAuto(host, port)

    /** IPP endpoint seen in mDNS (_ipp._tcp): port and resource path ("rp"). */
    fun setIpp(host: String, port: Int, path: String) {
        prefs.edit().putString("ipp_$host", "$port|$path").apply()
    }

    fun getIpp(host: String): Pair<Int, String>? {
        val v = prefs.getString("ipp_$host", null) ?: return null
        val i = v.indexOf('|')
        val port = v.substring(0, i).toIntOrNull() ?: return null
        return port to v.substring(i + 1)
    }
}
