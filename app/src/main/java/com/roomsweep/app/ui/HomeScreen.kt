package com.roomsweep.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.roomsweep.app.Routes

private data class Tool(
    val route: String,
    val icon: ImageVector,
    val title: String,
    val blurb: String,
    val time: String,
)

/** The guided sweep, in the order it should be done. */
private val steps = listOf(
    Tool(Routes.LENS, Icons.Filled.FlashlightOn, "Lens finder",
        "Lights off, flashlight blinking. A hidden lens bounces the flash straight back — the app circles glints that blink with it.", "3 min"),
    Tool(Routes.IR, Icons.Filled.DarkMode, "Night-vision IR finder",
        "In the dark, some phone cameras can see the infrared LEDs of night-vision cameras.", "2 min"),
    Tool(Routes.CHECKLIST, Icons.Filled.Checklist, "Physical checklist",
        "The places cameras are actually found: smoke detectors, chargers, clocks, the mirror test.", "3 min"),
)

private val tools = listOf(
    Tool(Routes.WIFI, Icons.Filled.Wifi, "Nearby Wi-Fi networks",
        "Camera hotspots and camera-maker radios around you. Works even on isolated hotel Wi-Fi.", ""),
    Tool(Routes.NETWORK, Icons.Filled.Router, "Devices on this Wi-Fi",
        "ONVIF, RTSP, UPnP, mDNS and DVR probes against everything on your network.", ""),
    Tool(Routes.BLUETOOTH, Icons.Filled.Bluetooth, "Bluetooth sweep",
        "Camera names and camera-module chips over Bluetooth, with signal strength.", ""),
    Tool(Routes.MAGNET, Icons.Filled.Explore, "Magnetic sweep",
        "Compass sensor as a close-range detector for powered gadgets hidden in objects.", ""),
)

@Composable
fun HomeScreen(onOpen: (String) -> Unit, footer: @Composable () -> Unit = {}) {
    Scaffold(containerColor = MaterialTheme.colorScheme.background) { pad ->
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(pad),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(Modifier.padding(top = 12.dp, bottom = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(Signal)
                        )
                        Text(
                            "  ROOMSWEEP",
                            color = Signal,
                            fontSize = 13.sp,
                            letterSpacing = 2.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        "Is anyone watching\nyour room?",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    Text(
                        "Start with the automatic scan, then do the three manual checks. About 10 minutes in total.",
                        color = Muted,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            item {
                InfoPanel(accent = Signal) {
                    Text("STEP 1 · 1 min", color = Muted, fontSize = 11.sp, letterSpacing = 1.sp)
                    Text("Full room scan", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    Text(
                        "Checks nearby Wi-Fi networks, devices on the hotel Wi-Fi and Bluetooth at once, and gives you one report.",
                        color = Muted, fontSize = 14.sp, lineHeight = 20.sp,
                    )
                    PrimaryButton("Start full scan", { onOpen(Routes.FULL_SCAN) }, Modifier.padding(top = 6.dp))
                }
            }
            item { SectionLabel("Guided manual sweep", Modifier.padding(top = 8.dp)) }
            items(steps.size) { i -> ToolCard("STEP ${i + 2} · ${steps[i].time}", steps[i], onOpen) }
            item { SectionLabel("Individual tools", Modifier.padding(top = 8.dp)) }
            items(tools, key = { it.route }) { t -> ToolCard(null, t, onOpen) }
            item {
                InfoPanel(Modifier.padding(top = 8.dp), accent = Amber) {
                    Text("No app can prove a room is clean", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Each check catches different cameras; together they catch most cheap ones. A camera that records " +
                            "to an SD card without Wi-Fi can only be found with the lens finder and your eyes. " +
                            "Everything runs on your phone — nothing is uploaded.",
                        color = Muted,
                        fontSize = 14.sp,
                    )
                }
            }
            item {
                androidx.compose.material3.TextButton(onClick = { onOpen(Routes.DIAGNOSTICS) }) {
                    Text("Phone check & report a problem", color = Signal, fontSize = 14.sp)
                }
            }
            // App version with "Check for updates" / "Update to x.y.z".
            item { footer() }
        }
    }
}

@Composable
private fun ToolCard(step: String?, tool: Tool, onOpen: (String) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Panel)
            .clickable { onOpen(tool.route) }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(PanelHi),
            contentAlignment = Alignment.Center,
        ) {
            Icon(tool.icon, contentDescription = null, tint = Signal)
        }
        Column(
            Modifier
                .weight(1f)
                .padding(horizontal = 14.dp)
        ) {
            if (step != null) Text(step, color = Muted, fontSize = 11.sp, letterSpacing = 1.sp)
            Text(tool.title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Text(tool.blurb, color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Muted)
    }
}
