package com.roomsweep.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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

private val tools = listOf(
    Tool(Routes.NETWORK, Icons.Filled.Wifi, "Wi-Fi camera scan",
        "Probes the hotel network for devices that stream video (RTSP, ONVIF, DVR ports, camera web panels).", "1 min"),
    Tool(Routes.LENS, Icons.Filled.FlashlightOn, "Lens glint finder",
        "Flashlight + camera. Tiny camera lenses bounce light straight back — the app circles suspicious glints.", "3 min"),
    Tool(Routes.IR, Icons.Filled.DarkMode, "Night-vision IR finder",
        "Lights off. Many hidden cameras use infrared LEDs your eyes can't see but a phone camera can.", "2 min"),
    Tool(Routes.MAGNET, Icons.Filled.Explore, "Magnetic sweep",
        "Uses your compass sensor like a metal detector. Beeps faster near powered electronics.", "2 min"),
    Tool(Routes.BLUETOOTH, Icons.Filled.Bluetooth, "Bluetooth sweep",
        "Lists nearby Bluetooth devices and flags names used by cheap spy cams.", "1 min"),
    Tool(Routes.CHECKLIST, Icons.Filled.Checklist, "Physical checklist",
        "The hotspots where hidden cameras are actually found, incl. the two-way mirror test.", "3 min"),
)

@Composable
fun HomeScreen(onOpen: (String) -> Unit) {
    Scaffold(containerColor = MaterialTheme.colorScheme.background) { pad ->
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(pad),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(Modifier.padding(top = 12.dp, bottom = 8.dp)) {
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
                        "Is anyone watching\nyour hotel room?",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    Text(
                        "Run these six checks in order when you arrive. About 10 minutes in total.",
                        color = Muted,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            items(tools.size) { i -> ToolCard(i + 1, tools[i], onOpen) }
            item {
                InfoPanel(Modifier.padding(top = 8.dp), accent = Amber) {
                    Text("No app can guarantee a room is clean", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Each check catches different cameras. Use them together and trust your eyes. " +
                            "Everything runs on your phone — nothing is uploaded.",
                        color = Muted,
                        fontSize = 14.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolCard(n: Int, tool: Tool, onOpen: (String) -> Unit) {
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
            Text("STEP $n · ${tool.time}", color = Muted, fontSize = 11.sp, letterSpacing = 1.sp)
            Text(tool.title, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Text(tool.blurb, color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Muted)
    }
}
