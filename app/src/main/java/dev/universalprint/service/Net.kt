package dev.universalprint.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.InetSocketAddress
import java.net.Socket

object Net {
    /** Binds the socket to Wi-Fi/Ethernet so LAN printers work even if mobile data is the default network. */
    fun bindToLan(context: Context, socket: Socket) {
        try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            for (n in cm.allNetworks) {
                val c = cm.getNetworkCapabilities(n) ?: continue
                if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                ) {
                    n.bindSocket(socket)
                    return
                }
            }
        } catch (e: Exception) {
            // fall back to the default route
        }
    }

    fun isReachable(context: Context, host: String, port: Int, timeoutMs: Int): Boolean {
        val s = Socket()
        return try {
            bindToLan(context, s)
            s.connect(InetSocketAddress(host, port), timeoutMs)
            true
        } catch (e: Exception) {
            false
        } finally {
            try { s.close() } catch (e: Exception) { }
        }
    }
}
