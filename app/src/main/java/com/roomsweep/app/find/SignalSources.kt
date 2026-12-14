package com.roomsweep.app.find

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import com.roomsweep.app.net.NetworkEnv
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket

/** One look at a Wi-Fi network's signal. */
data class WifiReading(
    /** null = the network was not in the latest results. */
    val rssi: Int?,
    /** Android's own timestamp of this result (µs since boot); changes only when freshly measured. */
    val measuredAtUs: Long?,
    /** How old the measurement is, in ms. */
    val ageMs: Long?,
    /** Android refused to start a new scan (Wi-Fi scan throttling is on). */
    val throttled: Boolean,
)

/**
 * Repeatedly scans for one Wi-Fi network (by BSSID) and reports its signal strength.
 *
 * Android limits apps to 4 scans per 2 minutes unless "Wi-Fi scan throttling" is turned off in
 * Developer options. We simply keep asking: if a scan is refused we report [WifiReading.throttled]
 * and keep showing the newest result the system has.
 */
class WifiRssiSource(context: Context) {
    private val app = context.applicationContext
    private val wm: WifiManager? = app.getSystemService(WifiManager::class.java)

    @SuppressLint("MissingPermission")
    fun readings(bssid: String): Flow<WifiReading> = callbackFlow {
        val wm = wm
        if (wm == null) {
            close(IllegalStateException("This phone has no Wi-Fi."))
            return@callbackFlow
        }
        var throttled = false

        fun publish() {
            val r = try {
                wm.scanResults.orEmpty().firstOrNull { it.BSSID.equals(bssid, ignoreCase = true) }
            } catch (e: SecurityException) {
                null
            }
            val nowUs = SystemClock.elapsedRealtime() * 1000
            trySend(
                WifiReading(
                    rssi = r?.level,
                    measuredAtUs = r?.timestamp,
                    ageMs = r?.let { (nowUs - it.timestamp) / 1000 },
                    throttled = throttled,
                )
            )
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) = publish()
        }
        val filter = IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            app.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            app.registerReceiver(receiver, filter)
        }

        val loop = launch {
            publish() // show the cached result immediately
            while (isActive) {
                @Suppress("DEPRECATION")
                val started = try { wm.startScan() } catch (e: Exception) { false }
                throttled = !started
                if (!started) publish()
                delay(if (started) 2_500 else 5_000)
            }
        }

        awaitClose {
            loop.cancel()
            runCatching { app.unregisterReceiver(receiver) }
        }
    }
}

/** Streams the signal strength of one Bluetooth LE device, several times a second. */
class BleRssiSource(context: Context) {
    private val app = context.applicationContext

    @SuppressLint("MissingPermission")
    fun readings(address: String): Flow<Int> = callbackFlow {
        val scanner = app.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
        if (scanner == null) {
            close(IllegalStateException("Bluetooth is switched off."))
            return@callbackFlow
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                if (result.device.address.equals(address, ignoreCase = true)) trySend(result.rssi)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, it) }
            }

            override fun onScanFailed(errorCode: Int) {
                close(IllegalStateException("Bluetooth scan failed (code $errorCode). Toggle Bluetooth off and on, then try again."))
            }
        }
        // Filtering by address lets the radio do the work; fall back to an unfiltered scan if the
        // address is not in the format Android expects.
        val filters = try {
            listOf(ScanFilter.Builder().setDeviceAddress(address.uppercase()).build())
        } catch (e: IllegalArgumentException) {
            null
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            scanner.startScan(filters, settings, callback)
        } catch (e: Exception) {
            close(e)
            return@callbackFlow
        }
        awaitClose { runCatching { scanner.stopScan(callback) } }
    }
}

/**
 * Checks, about every 1.5 s, whether a device on the local network still answers.
 * A TCP connection that is accepted OR actively refused proves the device is there.
 */
class LanProbe(context: Context) {
    private val env = NetworkEnv(context)

    fun reachability(ip: String, knownPorts: List<Int>): Flow<Boolean> = flow {
        val network = env.localLink()?.network
        val ports = (knownPorts + DEFAULT_PORTS).distinct().take(8)
        while (true) {
            emit(probe(network, ip, ports))
            delay(1_500)
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun probe(network: Network?, ip: String, ports: List<Int>): Boolean = coroutineScope {
        ports.map { p -> async { tcp(network, ip, p) } }.awaitAll().any { it }
    }

    private fun tcp(network: Network?, ip: String, port: Int): Boolean {
        val socket = try {
            network?.socketFactory?.createSocket() ?: Socket()
        } catch (e: Exception) {
            Socket()
        }
        return try {
            socket.connect(InetSocketAddress(ip, port), 800)
            true
        } catch (e: ConnectException) {
            val msg = e.message.orEmpty()
            msg.contains("ECONNREFUSED") || msg.contains("refused", ignoreCase = true)
        } catch (e: Exception) {
            false
        } finally {
            runCatching { socket.close() }
        }
    }

    companion object {
        private val DEFAULT_PORTS = listOf(554, 80, 8080, 8000, 34567, 37777, 8899, 443)
    }
}
