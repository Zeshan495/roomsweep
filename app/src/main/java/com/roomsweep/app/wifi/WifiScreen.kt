package com.roomsweep.app.wifi

import android.Manifest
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
import androidx.compose.runtime.LaunchedEffect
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
import com.roomsweep.app.core.ApAssessment
import com.roomsweep.app.core.Level
import com.roomsweep.app.core.proximity
import com.roomsweep.app.ui.Chip
import com.roomsweep.app.ui.InfoPanel
import com.roomsweep.app.ui.Muted
import com.roomsweep.app.ui.OnResume
import com.roomsweep.app.ui.Panel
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
fun WifiScreen(onBack: () -> Unit, onOpen: (String) -> Unit = {}, vm: WifiViewModel = viewModel()) {
    val gate = rememberPermissionGate(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    ToolScaffold("Nearby Wi-Fi networks", onBack) { pad ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(pad)
        ) {
            if (!gate.granted) {
                PermissionPrompt(
                    "Location permission needed",
                    "Android only lets apps list nearby Wi-Fi networks with the precise Location permission. " +
                        "RoomSweep never reads or stores where you are.",
                    gate,
                )
            } else {
                WifiContent(vm, onOpen)
            }
        }
    }
}

@Composable
private fun WifiContent(vm: WifiViewModel, onOpen: (String) -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    OnResume { vm.refreshProblem() }
    LaunchedEffect(Unit) { if (!s.scanned) vm.scan() }

    val flagged = s.list.count { it.level != Level.LOW }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val problem = s.problem
        if (problem != null) {
            item {
                InfoPanel(accent = levelColor(Level.MEDIUM)) {
                    Text(problem.message, fontWeight = FontWeight.SemiBold)
                    when (problem) {
                        WifiProblem.LOCATION_OFF -> SecondaryButton("Open location settings", { ctx.openSystemSettings(Settings.ACTION_LOCATION_SOURCE_SETTINGS) })
                        WifiProblem.WIFI_OFF -> SecondaryButton("Open Wi-Fi settings", { ctx.openSystemSettings(Settings.ACTION_WIFI_SETTINGS) })
                        else -> Unit
                    }
                }
            }
        }
        item {
            PrimaryButton(if (s.scanning) "Scanning…" else if (s.scanned) "Scan again" else "Scan", vm::scan, enabled = !s.scanning)
        }
        if (s.scanning) {
            item { LinearProgressIndicator(Modifier.fillMaxWidth(), color = Signal) }
        }
        s.error?.let { e -> item { InfoPanel(accent = levelColor(Level.HIGH)) { Text(e) } } }
        s.note?.let { n -> item { Text(n, color = Muted, fontSize = 13.sp) } }

        if (s.scanned && s.error == null) {
            item {
                val (title, body, level) = when {
                    s.list.any { it.level == Level.HIGH } -> Triple(
                        "Camera-like network nearby",
                        "Walk around and scan again: the signal (dBm) gets stronger — closer to 0 — as you approach it. " +
                            "Around -40 dBm you are within a few metres.",
                        Level.HIGH,
                    )
                    flagged > 0 -> Triple("$flagged network(s) worth a look", "These come from IoT chips or setup hotspots. Often harmless gadgets — but find out what they are.", Level.MEDIUM)
                    else -> Triple(
                        "No camera hotspots nearby",
                        "Cameras that only join the hotel Wi-Fi don't show up here — the full scan also checks the network itself.",
                        Level.LOW,
                    )
                }
                InfoPanel(accent = levelColor(level)) {
                    Text(title, fontWeight = FontWeight.SemiBold, color = levelColor(level))
                    Text(body, color = Muted, fontSize = 14.sp)
                }
            }
            item { SectionLabel("${s.list.size} networks · $flagged flagged") }
            items(s.list, key = { it.ap.bssid }) { a ->
                ApRow(a) {
                    onOpen(com.roomsweep.app.Routes.find(com.roomsweep.app.core.FindTarget(com.roomsweep.app.core.TargetKind.WIFI_AP, a.ap.bssid, a.displayName)))
                }
            }
        }
        item {
            InfoPanel(Modifier.padding(top = 8.dp, bottom = 24.dp)) {
                Text("How this works", fontWeight = FontWeight.SemiBold)
                Text(
                    "Many cheap Wi-Fi cameras create their own hotspot so they can be watched directly from a phone, " +
                        "and every Wi-Fi radio broadcasts an address whose first half identifies its maker. RoomSweep " +
                        "checks names against camera-app patterns and makers against an offline list from the IEEE registry. " +
                        "A disguised name (e.g. \"TPLink-1234\") is still caught if the radio belongs to a camera maker or camera chip.",
                    color = Muted, fontSize = 13.sp, lineHeight = 19.sp,
                )
            }
        }
    }
}

@Composable
private fun ApRow(a: ApAssessment, onFind: () -> Unit) {
    val color = levelColor(a.level)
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
                a.displayName,
                fontWeight = FontWeight.SemiBold,
                color = if (a.ap.ssid.isBlank()) Muted else androidx.compose.ui.graphics.Color.Unspecified,
                modifier = Modifier.weight(1f),
            )
            Chip(if (a.level == Level.LOW) "${a.ap.rssi} dBm" else levelLabel(a.level), color)
        }
        Text(
            "${a.ap.bssid} · ${if (a.ap.frequencyMhz > 4000) "5/6 GHz" else "2.4 GHz"} · ${proximity(a.ap.rssi)}" +
                (a.vendor?.let { " · ${it.vendor}" } ?: ""),
            color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
        )
        a.reasons.forEach { Text("• $it", fontSize = 13.sp, color = color, lineHeight = 18.sp) }
        if (a.level != Level.LOW) com.roomsweep.app.find.FindItButton(onFind)
    }
}
