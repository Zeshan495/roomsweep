package com.roomsweep.app.diag

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorManager
import android.location.LocationManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.roomsweep.app.core.DeviceFacts
import com.roomsweep.app.core.Signatures
import com.roomsweep.app.scan.BaselineStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Suppress("DEPRECATION")
private fun legacyLocationOn(ctx: Context): Boolean =
    Settings.Secure.getInt(ctx.contentResolver, Settings.Secure.LOCATION_MODE, Settings.Secure.LOCATION_MODE_OFF) !=
        Settings.Secure.LOCATION_MODE_OFF

internal fun fmt(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ms))

/** Everything about this phone that decides which checks work — to fix problems and report them. */
fun gatherFacts(ctx: Context): DeviceFacts {
    val pm = ctx.packageManager
    val sm = ctx.getSystemService(SensorManager::class.java)
    val wifi = ctx.applicationContext.getSystemService(WifiManager::class.java)
    val lm = ctx.getSystemService(LocationManager::class.java)
    fun granted(p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    val locationOn = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) lm?.isLocationEnabled == true
        else legacyLocationOn(ctx)
    } catch (e: Exception) {
        false
    }
    // Android 9+ throttles app Wi-Fi scans unless turned off in Developer options (default: on).
    val throttled: Boolean? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        try {
            Settings.Global.getInt(ctx.contentResolver, "wifi_scan_throttle_enabled", 1) != 0
        } catch (e: Exception) {
            null
        }
    } else {
        null
    }
    val perms = linkedMapOf(
        "Camera" to granted(Manifest.permission.CAMERA),
        "Location" to granted(Manifest.permission.ACCESS_FINE_LOCATION),
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) perms["Nearby devices (Bluetooth)"] = granted(Manifest.permission.BLUETOOTH_SCAN)
    return DeviceFacts(
        appVersion = CrashLog.appVersion(ctx),
        device = CrashLog.deviceName(),
        android = Build.VERSION.RELEASE ?: "?",
        sdk = Build.VERSION.SDK_INT,
        hasBackCamera = pm.hasSystemFeature(PackageManager.FEATURE_CAMERA),
        hasFrontCamera = pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT),
        hasFlash = pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH),
        hasGyroscope = sm?.getDefaultSensor(Sensor.TYPE_GYROSCOPE) != null,
        hasMagnetometer = sm?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) != null,
        hasBle = pm.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE),
        hasWifi = pm.hasSystemFeature(PackageManager.FEATURE_WIFI),
        wifiOn = wifi?.isWifiEnabled == true,
        locationOn = locationOn,
        wifiScanThrottled = throttled,
        permissions = perms,
        signaturesVersion = Signatures.current.version,
        signatureRules = Signatures.current.size,
        baselineTakenAt = BaselineStore(ctx).load()?.takenAt,
    )
}

internal fun share(ctx: Context, subject: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    runCatching { ctx.startActivity(Intent.createChooser(send, subject)) }
}

internal fun openUrl(ctx: Context, url: String) {
    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

