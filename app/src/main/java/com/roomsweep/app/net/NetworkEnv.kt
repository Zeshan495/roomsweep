package com.roomsweep.app.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import com.roomsweep.app.core.Subnet
import java.net.Inet4Address

/** The local network the phone is on, as needed by [com.roomsweep.app.core.LanScanner]. */
data class LocalLink(val network: Network, val subnet: Subnet, val onWifi: Boolean)

/**
 * Android glue for the network scan: finds the Wi-Fi network (even when Android prefers mobile
 * data because the hotel Wi-Fi has no internet yet), binds the scan to it and holds a multicast
 * lock so discovery replies are not filtered.
 */
class NetworkEnv(context: Context) {
    private val app = context.applicationContext
    private val cm: ConnectivityManager? = app.getSystemService(ConnectivityManager::class.java)
    private val wifi: WifiManager? = app.getSystemService(WifiManager::class.java)

    fun localLink(): LocalLink? {
        val cm = cm ?: return null
        @Suppress("DEPRECATION")
        val candidates = (listOfNotNull(cm.activeNetwork) + cm.allNetworks.toList()).distinct()
        var fallback: LocalLink? = null
        for (net in candidates) {
            val caps = cm.getNetworkCapabilities(net) ?: continue
            val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) continue
            val lp = cm.getLinkProperties(net) ?: continue
            val la = lp.linkAddresses.firstOrNull { it.address is Inet4Address && !it.address.isLoopbackAddress }
                ?: continue
            val gw = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
            val link = LocalLink(net, Subnet(la.address.hostAddress ?: continue, la.prefixLength, gw), isWifi)
            if (isWifi) return link
            if (fallback == null) fallback = link
        }
        return fallback
    }

    /** Runs [block] with all sockets routed over [link] and multicast reception enabled. */
    suspend fun <T> withLink(link: LocalLink, block: suspend () -> T): T {
        val lock = try {
            wifi?.createMulticastLock("RoomSweep")?.apply { setReferenceCounted(false); acquire() }
        } catch (e: Exception) {
            null
        }
        val cm = cm
        val previous = cm?.boundNetworkForProcess
        val bound = try { cm?.bindProcessToNetwork(link.network) == true } catch (e: Exception) { false }
        try {
            return block()
        } finally {
            if (bound) runCatching { cm?.bindProcessToNetwork(previous) }
            runCatching { if (lock?.isHeld == true) lock.release() }
        }
    }
}
