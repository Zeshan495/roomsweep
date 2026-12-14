package com.roomsweep.app.wifi

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import com.roomsweep.app.core.ApObservation
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

enum class WifiProblem(val message: String) {
    NO_WIFI("This phone has no Wi-Fi."),
    PERMISSION("Location permission is needed: Android only shows nearby Wi-Fi networks to apps that have it."),
    LOCATION_OFF("Location is switched off. Android hides nearby Wi-Fi networks from apps while it is off."),
    WIFI_OFF("Wi-Fi is switched off. Turn it on (you don't need to connect) to see nearby networks."),
}

data class WifiScan(val aps: List<ApObservation>, val fresh: Boolean, val note: String?)

/**
 * Lists nearby Wi-Fi access points. Android allows a foreground app 4 scans per 2 minutes;
 * when throttled we fall back to the most recent results the system has (still useful).
 */
class WifiApScanner(context: Context) {
    private val app = context.applicationContext
    private val wm: WifiManager? = app.getSystemService(WifiManager::class.java)

    fun problem(): WifiProblem? {
        if (wm == null) return WifiProblem.NO_WIFI
        if (app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return WifiProblem.PERMISSION
        }
        if (!locationEnabled()) return WifiProblem.LOCATION_OFF
        if (!wm.isWifiEnabled) return WifiProblem.WIFI_OFF
        return null
    }

    private fun locationEnabled(): Boolean {
        val lm = app.getSystemService(LocationManager::class.java) ?: return true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            lm.isLocationEnabled
        } else {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }

    /** Seconds until Android will allow another fresh scan (0 = now). */
    fun secondsUntilFreshScan(): Int = synchronized(recentScans) {
        val now = SystemClock.elapsedRealtime()
        recentScans.removeAll { now - it > WINDOW_MS }
        if (recentScans.size < MAX_SCANS) 0 else ((WINDOW_MS - (now - recentScans.first())) / 1000 + 1).toInt()
    }

    @SuppressLint("MissingPermission")
    suspend fun scan(timeoutMs: Long = 10_000): WifiScan {
        problem()?.let { throw IllegalStateException(it.message) }
        val wm = wm!!
        var fresh = false
        if (secondsUntilFreshScan() == 0) {
            fresh = withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine { cont ->
                    val receiver = object : BroadcastReceiver() {
                        override fun onReceive(c: Context?, i: Intent?) {
                            val updated = i?.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false) ?: false
                            runCatching { app.unregisterReceiver(this) }
                            if (cont.isActive) cont.resume(updated)
                        }
                    }
                    val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
                    } else {
                        app.registerReceiver(receiver, filter)
                    }
                    cont.invokeOnCancellation { runCatching { app.unregisterReceiver(receiver) } }
                    @Suppress("DEPRECATION")
                    val started = try { wm.startScan() } catch (e: Exception) { false }
                    if (started) {
                        synchronized(recentScans) { recentScans += SystemClock.elapsedRealtime() }
                    } else {
                        runCatching { app.unregisterReceiver(receiver) }
                        if (cont.isActive) cont.resume(false)
                    }
                }
            } ?: false
        }
        val results = try { wm.scanResults.orEmpty() } catch (e: SecurityException) { emptyList() }
        val nowUs = SystemClock.elapsedRealtime() * 1000
        val aps = results.map { r ->
            @Suppress("DEPRECATION")
            ApObservation(
                ssid = r.SSID.orEmpty(),
                bssid = r.BSSID.orEmpty(),
                rssi = r.level,
                frequencyMhz = r.frequency,
                capabilities = r.capabilities.orEmpty(),
            ) to (nowUs - r.timestamp)
        }.filter { (_, ageUs) -> ageUs < 5 * 60 * 1_000_000L } // drop networks not seen for 5 minutes
            .map { it.first }
        val note = when {
            fresh -> null
            aps.isEmpty() -> "Android didn't return any networks. Wait a moment and scan again."
            else -> "Android limits Wi-Fi scans to 4 every 2 minutes, so these are the phone's most recent results" +
                secondsUntilFreshScan().let { if (it > 0) " (fresh scan possible in ${it}s)." else "." }
        }
        return WifiScan(aps, fresh, note)
    }

    companion object {
        private const val MAX_SCANS = 4
        private const val WINDOW_MS = 120_000L
        private val recentScans = ArrayDeque<Long>()
    }
}
