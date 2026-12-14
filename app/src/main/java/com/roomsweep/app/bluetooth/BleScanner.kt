package com.roomsweep.app.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import com.roomsweep.app.core.BleObservation
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

enum class BleProblem(val message: String) {
    NO_BLUETOOTH("This phone has no Bluetooth LE."),
    PERMISSION("Bluetooth permission is needed to list nearby devices."),
    OFF("Bluetooth is switched off."),
    LOCATION_OFF("Location is switched off. Android 11 and older only report Bluetooth devices while it is on."),
}

/** Bluetooth LE sweep (Android glue). Analysis lives in [com.roomsweep.app.core.BleAnalyzer]. */
class BleScanner(context: Context) {
    private val app = context.applicationContext
    private val adapter: BluetoothAdapter? = app.getSystemService(BluetoothManager::class.java)?.adapter

    companion object {
        /** Runtime permissions the BLE scan needs on this Android version. */
        val PERMISSIONS: Array<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

        private fun uuid16(u: ParcelUuid): Int? {
            val s = u.uuid.toString().lowercase()
            return if (s.startsWith("0000") && s.endsWith("-0000-1000-8000-00805f9b34fb")) s.substring(4, 8).toIntOrNull(16) else null
        }
    }

    val isEnabled: Boolean get() = adapter?.isEnabled == true

    fun problem(): BleProblem? {
        if (adapter == null || !app.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) return BleProblem.NO_BLUETOOTH
        if (PERMISSIONS.any { app.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) return BleProblem.PERMISSION
        if (!adapter.isEnabled) return BleProblem.OFF
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            val lm = app.getSystemService(LocationManager::class.java)
            val on = when {
                lm == null -> true
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P -> lm.isLocationEnabled
                else -> lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            }
            if (!on) return BleProblem.LOCATION_OFF
        }
        return null
    }

    @SuppressLint("MissingPermission")
    private fun observation(r: ScanResult): BleObservation {
        val rec = r.scanRecord
        val name = rec?.deviceName?.takeIf { it.isNotBlank() }
            ?: runCatching { r.device.name }.getOrNull()?.takeIf { it.isNotBlank() }
        val mfr = mutableSetOf<Int>()
        rec?.manufacturerSpecificData?.let { sa -> for (i in 0 until sa.size()) mfr += sa.keyAt(i) }
        val services = mutableSetOf<Int>()
        rec?.serviceUuids?.forEach { u -> uuid16(u)?.let { services += it } }
        rec?.serviceData?.keys?.forEach { u -> uuid16(u)?.let { services += it } }
        return BleObservation(r.device.address, name, r.rssi, mfr, services)
    }

    /**
     * Scans for [durationMs], calling [onUpdate] about twice a second with everything heard so far.
     * Always stops the scan, also when cancelled.
     */
    @SuppressLint("MissingPermission")
    suspend fun scan(durationMs: Long, onUpdate: (List<BleObservation>) -> Unit = {}): List<BleObservation> {
        problem()?.let { throw IllegalStateException(it.message) }
        val scanner = adapter?.bluetoothLeScanner ?: throw IllegalStateException(BleProblem.OFF.message)
        val found = ConcurrentHashMap<String, BleObservation>()
        val failure = AtomicReference<Int?>(null)
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val o = observation(result)
                // Keep the strongest reading: it tells you how close you got.
                found.merge(o.address, o) { old, new -> if (new.rssi >= old.rssi) new else new.copy(rssi = old.rssi, name = new.name ?: old.name) }
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, it) }
            }

            override fun onScanFailed(errorCode: Int) {
                failure.set(errorCode)
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, callback)
        try {
            val end = SystemClock.elapsedRealtime() + durationMs
            while (SystemClock.elapsedRealtime() < end) {
                failure.get()?.let { throw IllegalStateException("Bluetooth scan failed (code $it). Toggle Bluetooth off and on, then retry.") }
                onUpdate(found.values.toList())
                delay(500)
            }
        } finally {
            runCatching { scanner.stopScan(callback) }
        }
        return found.values.toList().also(onUpdate)
    }
}
