package com.roomsweep.app.bluetooth

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.roomsweep.app.ui.Amber
import com.roomsweep.app.ui.Chip
import com.roomsweep.app.ui.Danger
import com.roomsweep.app.ui.InfoPanel
import com.roomsweep.app.ui.Ink
import com.roomsweep.app.ui.Muted
import com.roomsweep.app.ui.Panel
import com.roomsweep.app.ui.PermissionPrompt
import com.roomsweep.app.ui.SectionLabel
import com.roomsweep.app.ui.Signal
import com.roomsweep.app.ui.ToolScaffold
import com.roomsweep.app.ui.rememberPermissionGate
import kotlinx.coroutines.delay

private const val SCAN_SECONDS = 25

private val SUSPICIOUS = listOf(
    "cam", "ipc", "spy", "dvr", "hidden", "v380", "lookcam", "ycc365", "hdwifi", "xmeye",
    "icsee", "camhi", "yoosee", "littlelf", "wificam", "minicam", "a9_", "sq11", "sq12",
)

data class BleDevice(
    val address: String,
    val name: String?,
    val rssi: Int,
    val flag: String?,
)

private fun flagFor(name: String?, rssi: Int): String? {
    val n = name?.lowercase()
    val hit = n?.let { nm -> SUSPICIOUS.firstOrNull { nm.contains(it) } }
    return when {
        hit != null -> "Name contains \"$hit\" — used by spy/IP cameras"
        n == null && rssi > -50 -> "Unnamed device very close to you"
        else -> null
    }
}

private fun distance(rssi: Int) = when {
    rssi > -50 -> "very close"
    rssi > -65 -> "in this room"
    rssi > -80 -> "nearby"
    else -> "far"
}

@Composable
fun BluetoothScreen(onBack: () -> Unit) {
    val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
    } else {
        arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    val (granted, request) = rememberPermissionGate(perms)

    ToolScaffold("Bluetooth sweep", onBack) { pad ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(pad)
        ) {
            if (!granted) {
                PermissionPrompt(
                    "Bluetooth access needed",
                    "Used only to list nearby Bluetooth devices so suspicious ones can be flagged.",
                    request,
                )
            } else {
                BluetoothContent()
            }
        }
    }
}

@SuppressLint("MissingPermission")
@Composable
private fun BluetoothContent() {
    val ctx = LocalContext.current
    val adapter = remember { ctx.getSystemService(BluetoothManager::class.java)?.adapter }
    var enabled by remember { mutableStateOf(adapter?.isEnabled == true) }
    var scanning by remember { mutableStateOf(false) }
    var elapsed by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val devices = remember { mutableStateMapOf<String, BleDevice>() }

    val enableLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { enabled = adapter?.isEnabled == true }

    if (adapter == null) {
        InfoPanel(Modifier.padding(20.dp), accent = Danger) {
            Text("This phone has no Bluetooth", fontWeight = FontWeight.SemiBold)
        }
        return
    }

    DisposableEffect(scanning) {
        val scanner = adapter.bluetoothLeScanner
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.scanRecord?.deviceName ?: runCatching { result.device.name }.getOrNull()
                val addr = result.device.address
                devices[addr] = BleDevice(addr, name?.takeIf { it.isNotBlank() }, result.rssi, flagFor(name, result.rssi))
            }

            override fun onScanFailed(errorCode: Int) {
                error = "Scan failed (code $errorCode). Try toggling Bluetooth off and on."
                scanning = false
            }
        }
        if (scanning && scanner != null) {
            try {
                val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
                scanner.startScan(null, settings, callback)
            } catch (e: Exception) {
                error = e.message
                scanning = false
            }
        }
        onDispose {
            if (scanning && scanner != null) runCatching { scanner.stopScan(callback) }
        }
    }

    LaunchedEffect(scanning) {
        if (!scanning) return@LaunchedEffect
        elapsed = 0
        while (elapsed < SCAN_SECONDS) {
            delay(1000)
            elapsed++
        }
        scanning = false
    }

    val sorted = devices.values.sortedWith(
        compareBy<BleDevice>({ if (it.flag != null) 0 else 1 }, { -it.rssi })
    )
    val flagged = sorted.count { it.flag != null }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            when {
                !enabled -> Button(
                    onClick = { enableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Signal, contentColor = Ink),
                ) { Text("Turn on Bluetooth", fontWeight = FontWeight.Bold) }

                scanning -> OutlinedButton(
                    onClick = { scanning = false },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text("Stop") }

                else -> Button(
                    onClick = { error = null; devices.clear(); scanning = true },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Signal, contentColor = Ink),
                ) { Text(if (devices.isEmpty()) "Start Bluetooth sweep" else "Sweep again", fontWeight = FontWeight.Bold) }
            }
        }
        if (scanning) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator(
                        progress = { elapsed / SCAN_SECONDS.toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                        color = Signal,
                    )
                    Text("Walk slowly around the room while it listens…", color = Muted, fontSize = 13.sp)
                }
            }
        }
        error?.let { e -> item { InfoPanel(accent = Danger) { Text(e) } } }

        if (devices.isNotEmpty()) {
            item {
                SectionLabel("${devices.size} devices · $flagged flagged")
            }
            items(sorted, key = { it.address }) { d -> DeviceRow(d) }
        }

        item {
            InfoPanel(Modifier.padding(top = 8.dp, bottom = 24.dp)) {
                Text("Good to know", fontWeight = FontWeight.SemiBold)
                Text(
                    "Most hidden cameras use Wi-Fi, not Bluetooth, so this is a supporting check. " +
                        "Some cheap spy cams do advertise over Bluetooth for setup. Signal strength rises as you get closer — " +
                        "walk toward a flagged device and sweep again to find it.",
                    color = Muted, fontSize = 13.sp, lineHeight = 19.sp,
                )
            }
        }
    }
}

@Composable
private fun DeviceRow(d: BleDevice) {
    val color = if (d.flag != null) (if (d.name != null) Danger else Amber) else Signal
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Panel)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                d.name ?: "Unnamed device",
                fontWeight = FontWeight.SemiBold,
                color = if (d.name == null) Muted else androidx.compose.ui.graphics.Color.Unspecified,
                modifier = Modifier.weight(1f),
            )
            Chip("${d.rssi} dBm · ${distance(d.rssi)}", color)
        }
        Text(d.address, color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        d.flag?.let { Text("⚠ $it", color = color, fontSize = 13.sp) }
    }
}
