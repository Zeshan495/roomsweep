package com.roomsweep.app.scan

import android.Manifest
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import com.roomsweep.app.Routes
import com.roomsweep.app.bluetooth.BleScanner
import com.roomsweep.app.core.Finding
import com.roomsweep.app.core.Level
import com.roomsweep.app.core.Source
import com.roomsweep.app.ui.Amber
import com.roomsweep.app.ui.Chip
import com.roomsweep.app.ui.Danger
import com.roomsweep.app.ui.InfoPanel
import com.roomsweep.app.ui.Muted
import com.roomsweep.app.ui.Panel
import com.roomsweep.app.ui.PanelHi
import com.roomsweep.app.ui.PrimaryButton
import com.roomsweep.app.ui.SecondaryButton
import com.roomsweep.app.ui.SectionLabel
import com.roomsweep.app.ui.Signal
import com.roomsweep.app.ui.ToolScaffold
import com.roomsweep.app.ui.levelColor
import com.roomsweep.app.ui.levelLabel
import com.roomsweep.app.ui.openAppSettings
import com.roomsweep.app.ui.openSystemSettings

/** Runtime permissions used by the automatic checks (each check runs with whatever is granted). */
private val SCAN_PERMISSIONS: Array<String> =
    (arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION) + BleScanner.PERMISSIONS)
        .distinct().toTypedArray()

@Composable
fun FullScanScreen(onBack: () -> Unit, onOpen: (String) -> Unit, vm: FullScanViewModel = viewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    // Ask for everything once, then run whatever was granted — never a dead end.
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.start() }
    val start: () -> Unit = { launcher.launch(SCAN_PERMISSIONS) }

    ToolScaffold("Full room scan", onBack) { pad ->
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(pad),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val report = s.report
            if (!s.running && report == null) {
                item {
                    InfoPanel(accent = Signal) {
                        Text("What this checks", fontWeight = FontWeight.SemiBold)
                        Text(
                            "• Nearby Wi-Fi networks — many spy cams broadcast their own hotspot, and every Wi-Fi radio reveals its maker.\n" +
                                "• Devices on the Wi-Fi you're connected to — cameras answer ONVIF, RTSP, UPnP and DVR searches.\n" +
                                "• Bluetooth — camera names and camera-module chips.\n\n" +
                                "Stand in the middle of the room. Takes 20–60 seconds. Nothing leaves your phone.",
                            color = Muted, fontSize = 14.sp, lineHeight = 20.sp,
                        )
                    }
                }
                item { PrimaryButton("Start scan", start) }
                item {
                    Text(
                        "Android will ask for Location (needed to list Wi-Fi networks) and Nearby devices (Bluetooth). " +
                            "Your location is never read or stored.",
                        color = Muted, fontSize = 12.sp, lineHeight = 17.sp,
                    )
                }
            }

            if (s.running || report != null) {
                item { StepRow("Wi-Fi networks nearby", s.wifi) }
                item { StepRow("Devices on this network", s.lan) }
                item { StepRow("Bluetooth devices", s.ble) }
            }
            if (s.running) {
                item { SecondaryButton("Cancel", vm::cancel) }
            }

            if (report != null) {
                item {
                    val color = levelColor(report.overall)
                    InfoPanel(Modifier.padding(top = 8.dp), accent = color) {
                        Text(report.headline, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = color)
                        Text(report.advice, color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
                    }
                }
                s.baselineAt?.let { at ->
                    item {
                        val time = java.text.SimpleDateFormat("EEE d MMM, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(at))
                        InfoPanel(accent = if (s.newSinceCheckIn > 0) Danger else Signal) {
                            when {
                                s.baselineJustSaved -> {
                                    Text("Saved as this room's check-in snapshot", fontWeight = FontWeight.SemiBold)
                                    Text(
                                        "Scan again later — tonight, or after housekeeping. Any network or device that wasn't here now " +
                                            "will be flagged as \"New since check-in\", even if it looks harmless.",
                                        color = Muted, fontSize = 13.sp, lineHeight = 18.sp,
                                    )
                                }
                                s.newSinceCheckIn > 0 -> {
                                    Text(
                                        "${s.newSinceCheckIn} new since check-in ($time)",
                                        fontWeight = FontWeight.SemiBold, color = Danger,
                                    )
                                    Text(
                                        "These weren't around at your first scan. A camera that was switched on after you arrived shows up here — check each one.",
                                        color = Muted, fontSize = 13.sp, lineHeight = 18.sp,
                                    )
                                }
                                else -> {
                                    Text("Nothing new since check-in ($time)", fontWeight = FontWeight.SemiBold)
                                    Text("Same networks and devices as at your first scan.", color = Muted, fontSize = 13.sp)
                                }
                            }
                            androidx.compose.material3.TextButton(onClick = vm::newRoom) {
                                Text("I'm in a different room now — start a new snapshot", color = Signal, fontSize = 13.sp)
                            }
                        }
                    }
                }
                if (s.fixes.isNotEmpty()) {
                    item {
                        InfoPanel(accent = Amber) {
                            Text("Some checks couldn't run", fontWeight = FontWeight.SemiBold)
                            report.checks.filter { !it.ran && it.note != null }.forEach {
                                Text("• ${it.source.label}: ${it.note}", color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
                            }
                            s.fixes.forEach { f ->
                                SecondaryButton(f.label, {
                                    if (f.action == APP_SETTINGS) ctx.openAppSettings() else ctx.openSystemSettings(f.action)
                                })
                            }
                        }
                    }
                }
                for (src in Source.entries) {
                    val list = report.findings.filter { it.source == src }
                    if (list.isEmpty()) continue
                    item(key = "h-${src.name}") { SectionLabel(src.label, Modifier.padding(top = 6.dp)) }
                    items(list) { f -> FindingCard(f, onFind = { t -> onOpen(Routes.find(t)) }) }
                }
                item { SectionLabel("Checks", Modifier.padding(top = 6.dp)) }
                items(report.checks) { c ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Panel)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(c.source.label, fontWeight = FontWeight.SemiBold)
                        Text(c.summary, color = if (c.ran) Muted else Amber, fontSize = 13.sp)
                        if (c.ran && c.note != null) Text(c.note, color = Muted, fontSize = 12.sp, lineHeight = 17.sp)
                    }
                }
                item {
                    SecondaryButton("Share this report", {
                        val stamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date())
                        val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_SUBJECT, "RoomSweep room scan $stamp")
                            putExtra(android.content.Intent.EXTRA_TEXT, report.toShareText(stamp))
                        }
                        runCatching { ctx.startActivity(android.content.Intent.createChooser(send, "Share report")) }
                    })
                }
                item { SectionLabel("Next: the manual sweep", Modifier.padding(top = 6.dp)) }
                item { PrimaryButton("Lens finder (step 2)", { onOpen(Routes.LENS) }) }
                item { SecondaryButton("Night-vision IR finder (step 3)", { onOpen(Routes.IR) }) }
                item { SecondaryButton("Physical checklist (step 4)", { onOpen(Routes.CHECKLIST) }) }
                item { SecondaryButton("Scan again", start, Modifier.padding(bottom = 24.dp)) }
            }
        }
    }
}

@Composable
private fun StepRow(title: String, step: StepUi) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Panel)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) {
            when (step.state) {
                StepState.RUNNING -> CircularProgressIndicator(Modifier.size(20.dp), color = Signal, strokeWidth = 2.dp)
                StepState.DONE -> Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = Signal)
                StepState.SKIPPED, StepState.FAILED -> Icon(Icons.Filled.Warning, contentDescription = null, tint = Amber)
                StepState.WAITING -> Icon(Icons.Filled.Info, contentDescription = null, tint = Muted)
            }
        }
        Column(
            Modifier
                .weight(1f)
                .padding(start = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(title, fontWeight = FontWeight.SemiBold)
            if (step.detail.isNotEmpty()) Text(step.detail, color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
            val p = step.progress
            if (step.state == StepState.RUNNING && p != null) {
                LinearProgressIndicator(
                    progress = { p },
                    modifier = Modifier.fillMaxWidth(),
                    color = Signal,
                    trackColor = PanelHi,
                )
            }
        }
    }
}

@Composable
fun FindingCard(f: Finding, onFind: ((com.roomsweep.app.core.FindTarget) -> Unit)? = null) {
    val color = levelColor(f.level)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Panel)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(f.title, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Chip(levelLabel(f.level), color)
        }
        Text(f.subtitle, color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace)
        f.reasons.forEach { Text("• $it", fontSize = 13.sp, lineHeight = 18.sp, color = if (f.level == Level.HIGH) Danger.copy(alpha = 0.95f) else androidx.compose.ui.graphics.Color.Unspecified) }
        val t = f.target
        if (t != null && onFind != null) com.roomsweep.app.find.FindItButton { onFind(t) }
    }
}
