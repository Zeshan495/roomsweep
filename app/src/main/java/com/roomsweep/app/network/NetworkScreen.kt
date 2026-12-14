package com.roomsweep.app.network

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.roomsweep.app.core.LanDevice
import com.roomsweep.app.core.LanScanner
import com.roomsweep.app.core.Level
import com.roomsweep.app.ui.Amber
import com.roomsweep.app.ui.Chip
import com.roomsweep.app.ui.Danger
import com.roomsweep.app.ui.InfoPanel
import com.roomsweep.app.ui.Muted
import com.roomsweep.app.ui.OnResume
import com.roomsweep.app.ui.Panel
import com.roomsweep.app.ui.PanelHi
import com.roomsweep.app.ui.PrimaryButton
import com.roomsweep.app.ui.SecondaryButton
import com.roomsweep.app.ui.SectionLabel
import com.roomsweep.app.ui.Signal
import com.roomsweep.app.ui.ToolScaffold
import com.roomsweep.app.ui.levelColor
import com.roomsweep.app.ui.levelLabel

@Composable
fun NetworkScreen(onBack: () -> Unit, onOpen: (String) -> Unit = {}, vm: NetworkViewModel = viewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    OnResume { vm.refreshLink() }
    val high = s.devices.count { it.level == Level.HIGH }
    val medium = s.devices.count { it.level == Level.MEDIUM }

    ToolScaffold("Devices on this Wi-Fi", onBack) { pad ->
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(pad),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                val link = s.link
                InfoPanel(accent = if (link?.onWifi == true) Signal else Amber) {
                    if (link == null || !link.onWifi) {
                        Text("Not on Wi-Fi", fontWeight = FontWeight.SemiBold)
                        Text("Join the hotel / rental Wi-Fi first (no need to log in to its portal), then scan.", color = Muted, fontSize = 14.sp)
                    } else {
                        Text("Connected to Wi-Fi", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Your phone: ${link.subnet.selfIp}/${link.subnet.prefix}  ·  router: ${link.subnet.gateway ?: "unknown"}\n" +
                                "Checks up to ${LanScanner.hostsFor(link.subnet.selfIp, link.subnet.prefix).size} addresses.",
                            color = Muted, fontSize = 13.sp, fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }

            item {
                if (s.running) SecondaryButton("Stop scan", vm::stop)
                else PrimaryButton(if (s.finished) "Scan again" else "Start scan", vm::start)
            }

            if (s.running || s.finished) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        val frac = if (s.total == 0) 0f else s.done / s.total.toFloat()
                        LinearProgressIndicator(
                            progress = { if (s.finished) 1f else frac },
                            modifier = Modifier.fillMaxWidth(),
                            color = Signal,
                            trackColor = PanelHi,
                        )
                        Text(
                            if (s.running) "${s.phase}  ${s.done}/${s.total}" else "Scan complete",
                            color = Muted, fontSize = 13.sp,
                        )
                    }
                }
            }

            s.error?.let { err -> item { InfoPanel(accent = Danger) { Text(err) } } }

            if (s.finished && s.error == null) {
                item {
                    val (title, body, color) = when {
                        high > 0 -> Triple(
                            "$high device(s) look like cameras",
                            "Find them: unplug suspicious gadgets one at a time and scan again, or open the device's address in a browser. Report anything you can't explain.",
                            Danger,
                        )
                        medium > 0 -> Triple(
                            "$medium device(s) worth checking",
                            "Not proof of a camera, but these run services cameras often use.",
                            Amber,
                        )
                        else -> Triple(
                            "No camera-like devices found on this network",
                            "Good sign — but a camera can sit on a separate network, use mobile data or record to an SD card. Do the other checks too.",
                            Signal,
                        )
                    }
                    InfoPanel(accent = color) {
                        Text(title, fontWeight = FontWeight.SemiBold, color = color)
                        Text(body, color = Muted, fontSize = 14.sp)
                        s.notes.forEach { Text("• $it", color = Muted, fontSize = 13.sp, lineHeight = 18.sp) }
                    }
                }
            }

            if (s.devices.isNotEmpty()) {
                item { SectionLabel("${s.devices.size} devices found") }
                items(s.devices, key = { it.ip }) { d ->
                    DeviceCard(d) {
                        onOpen(com.roomsweep.app.Routes.find(com.roomsweep.app.core.FindTarget(com.roomsweep.app.core.TargetKind.LAN, d.ip, d.label, d.openPorts.map { it.first })))
                    }
                }
            }

            item {
                InfoPanel(Modifier.padding(top = 8.dp, bottom = 24.dp)) {
                    Text("How this works", fontWeight = FontWeight.SemiBold)
                    Text(
                        "• Asks the network who is a camera: ONVIF WS-Discovery, UPnP/SSDP, mDNS/Bonjour and the XMEye and Dahua search protocols used by most cheap cameras and DVRs.\n" +
                            "• Probes every address for video ports (RTSP 554, ONVIF 8899, Dahua 37777, XMEye 34567…), performs an RTSP handshake and reads web-panel banners.\n" +
                            "• Many hotels isolate guests on Wi-Fi; then only the router is visible and the Wi-Fi-networks check matters more.\n" +
                            "• Only scan networks you are a guest on. Nothing is sent outside the local network.",
                        color = Muted, fontSize = 13.sp, lineHeight = 19.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceCard(d: LanDevice, onFind: () -> Unit) {
    val color = levelColor(d.level)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Panel)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(d.ip, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Chip(levelLabel(d.level), color)
        }
        Text(d.label + (d.vendor?.let { " · $it" } ?: ""), color = color, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        if (d.openPorts.isNotEmpty()) {
            Text(
                d.openPorts.joinToString("\n") { (p, what) -> "port $p · $what" },
                color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
            )
        }
        d.evidence.forEach { Text("• $it", fontSize = 13.sp, lineHeight = 18.sp) }
        if (!d.isGateway && d.level != Level.LOW) com.roomsweep.app.find.FindItButton(onFind)
    }
}
