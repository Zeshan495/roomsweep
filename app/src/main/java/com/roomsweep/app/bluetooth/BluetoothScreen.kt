package com.roomsweep.app.bluetooth

import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.roomsweep.app.core.BleAssessment
import com.roomsweep.app.core.Level
import com.roomsweep.app.core.proximity
import com.roomsweep.app.ui.Chip
import com.roomsweep.app.ui.InfoPanel
import com.roomsweep.app.ui.Muted
import com.roomsweep.app.ui.OnResume
import com.roomsweep.app.ui.Panel
import com.roomsweep.app.ui.PanelHi
import com.roomsweep.app.ui.PermissionPrompt
import com.roomsweep.app.ui.PrimaryButton
import com.roomsweep.app.ui.SecondaryButton
import com.roomsweep.app.ui.SectionLabel
import com.roomsweep.app.ui.Signal
import com.roomsweep.app.ui.ToolScaffold
import com.roomsweep.app.ui.levelColor
import com.roomsweep.app.ui.levelLabel
import com.roomsweep.app.ui.openSystemSettings
import com.roomsweep.app.ui.rememberPermissionGate

@Composable
fun BluetoothScreen(onBack: () -> Unit, onOpen: (String) -> Unit = {}, vm: BluetoothViewModel = viewModel()) {
    val gate = rememberPermissionGate(BleScanner.PERMISSIONS)
    ToolScaffold("Bluetooth sweep", onBack) { pad ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(pad)
        ) {
            if (!gate.granted) {
                PermissionPrompt(
                    "Bluetooth access needed",
                    "Used only to list nearby Bluetooth devices so suspicious ones can be flagged. Nothing is stored or uploaded.",
                    gate,
                )
            } else {
                BluetoothContent(vm, onOpen)
            }
        }
    }
}

@Composable
private fun BluetoothContent(vm: BluetoothViewModel, onOpen: (String) -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    OnResume { vm.refreshProblem() }
    val flagged = s.list.count { it.level != Level.LOW }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val problem = s.problem
        if (problem != null && !s.scanning) {
            item {
                InfoPanel(accent = levelColor(Level.MEDIUM)) {
                    Text(problem.message, fontWeight = FontWeight.SemiBold)
                    when (problem) {
                        BleProblem.OFF -> SecondaryButton("Open Bluetooth settings", { ctx.openSystemSettings(Settings.ACTION_BLUETOOTH_SETTINGS) })
                        BleProblem.LOCATION_OFF -> SecondaryButton("Open location settings", { ctx.openSystemSettings(Settings.ACTION_LOCATION_SOURCE_SETTINGS) })
                        else -> Unit
                    }
                }
            }
        }
        item {
            if (s.scanning) SecondaryButton("Stop", vm::stop)
            else PrimaryButton(if (s.scanned) "Sweep again" else "Start Bluetooth sweep", vm::start, enabled = problem == null)
        }
        if (s.scanning) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator(
                        progress = { s.progress },
                        modifier = Modifier.fillMaxWidth(),
                        color = Signal,
                        trackColor = PanelHi,
                    )
                    Text("Walk slowly around the room while it listens…", color = Muted, fontSize = 13.sp)
                }
            }
        }
        s.error?.let { e -> item { InfoPanel(accent = levelColor(Level.HIGH)) { Text(e) } } }

        if (s.list.isNotEmpty()) {
            item { SectionLabel("${s.list.size} devices · $flagged flagged") }
            items(s.list, key = { it.obs.address }) { d ->
                DeviceRow(d) {
                    onOpen(com.roomsweep.app.Routes.find(com.roomsweep.app.core.FindTarget(com.roomsweep.app.core.TargetKind.BLE, d.obs.address, d.obs.name ?: d.kind ?: "Unnamed device")))
                }
            }
        } else if (s.scanned && s.error == null) {
            item { Text("No Bluetooth devices heard.", color = Muted) }
        }

        item {
            InfoPanel(Modifier.padding(top = 8.dp, bottom = 24.dp)) {
                Text("Good to know", fontWeight = FontWeight.SemiBold)
                Text(
                    "Most hidden cameras stream over Wi-Fi, so this is a supporting check. Some cheap cameras use a " +
                        "Bluetooth chip for setup (Tuya, Espressif, Xiaomi/Imilab) or advertise a camera-app name. " +
                        "The strongest signal seen is kept — walk toward a flagged device and sweep again to find it.",
                    color = Muted, fontSize = 13.sp, lineHeight = 19.sp,
                )
            }
        }
    }
}

@Composable
private fun DeviceRow(d: BleAssessment, onFind: () -> Unit) {
    val color = levelColor(d.level)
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
                d.obs.name ?: d.kind ?: "Unnamed device",
                fontWeight = FontWeight.SemiBold,
                color = if (d.obs.name == null) Muted else androidx.compose.ui.graphics.Color.Unspecified,
                modifier = Modifier.weight(1f),
            )
            Chip(if (d.level == Level.LOW) "${d.obs.rssi} dBm" else levelLabel(d.level), color)
        }
        Text("${d.obs.address} · ${proximity(d.obs.rssi)}", color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        d.reasons.forEach { Text("• $it", color = color, fontSize = 13.sp, lineHeight = 18.sp) }
        if (d.level != Level.LOW) com.roomsweep.app.find.FindItButton(onFind)
    }
}
