package com.roomsweep.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class CheckItem(val title: String, val hint: String)
private data class CheckSection(val name: String, val items: List<CheckItem>)

private val sections = listOf(
    CheckSection(
        "Bed & sleeping area", listOf(
            CheckItem("Smoke / CO detector", "Most common hiding spot. Look for a tiny black dot, a detector oddly aimed at the bed, or a second detector in one room."),
            CheckItem("Alarm clock / clock radio", "Check the display window and any small holes in the face."),
            CheckItem("USB chargers & power strips", "Spy chargers look normal. Unplug any you didn't bring and that aren't hotel-fixed."),
            CheckItem("TV and set-top box", "Look along the bezel and the IR window. Unplug if unsure."),
            CheckItem("Lamps & lampshades", "Inside the shade and around the base."),
            CheckItem("Picture frames & wall art", "Tiny holes in the art or frame, especially facing the bed."),
            CheckItem("Air purifier / humidifier / fan", "Grilles are ideal cover for a pinhole lens."),
            CheckItem("Air vents & ceiling", "Shine a light into grilles and look for a lens or LED."),
        )
    ),
    CheckSection(
        "Bathroom", listOf(
            CheckItem("Mirror fingernail test", "Touch your nail to the glass. A gap between nail and reflection = normal mirror. No gap = possibly two-way; turn off the lights and shine your flashlight into it."),
            CheckItem("Towel / robe hooks", "Hooks with a dark glossy dot are a known spy-cam product."),
            CheckItem("Shower area & ceiling vent", "Look for anything electronic that doesn't belong."),
            CheckItem("Tissue box, toiletries, decor", "Anything that seems out of place or oddly heavy."),
        )
    ),
    CheckSection(
        "Everywhere else", listOf(
            CheckItem("Plants, toys, decorative objects", "Look for wires or holes."),
            CheckItem("Wall sockets & switches", "An extra or slightly mismatched socket can hide a camera."),
            CheckItem("Tiny holes in walls / ceiling", "A pinhole lens needs only ~1 mm."),
            CheckItem("Unexplained cables or blinking lights", "Follow cables you can't account for."),
            CheckItem("Run the full room scan", "It checks nearby Wi-Fi hotspots (IPC-…, HDWiFiCam, MV…, Yoosee, V380 and camera-maker radios), the room's network and Bluetooth."),
            CheckItem("Lights off — look for red/blue LEDs", "Some cameras have a status light someone forgot to tape over."),
        )
    ),
)

@Composable
fun ChecklistScreen(onBack: () -> Unit) {
    val total = sections.sumOf { it.items.size }
    var done by rememberSaveable { mutableStateOf(listOf<String>()) }

    ToolScaffold("Physical checklist", onBack) { pad ->
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(pad),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${done.size} of $total checked", fontWeight = FontWeight.SemiBold)
                    LinearProgressIndicator(
                        progress = { done.size / total.toFloat() },
                        modifier = Modifier.fillMaxWidth(),
                        color = Signal,
                        trackColor = PanelHi,
                    )
                }
            }
            sections.forEach { section ->
                item(key = "h-${section.name}") {
                    Text(
                        section.name,
                        color = Muted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 14.dp),
                    )
                }
                section.items.forEach { ci ->
                    val key = "${section.name}/${ci.title}"
                    item(key = key) {
                        val checked = key in done
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Panel)
                                .clickable { done = if (checked) done - key else done + key }
                                .padding(start = 4.dp, end = 14.dp, top = 6.dp, bottom = 10.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { done = if (checked) done - key else done + key },
                                colors = CheckboxDefaults.colors(checkedColor = Signal, checkmarkColor = Ink),
                            )
                            Column(Modifier.padding(top = 12.dp)) {
                                Text(
                                    ci.title,
                                    fontWeight = FontWeight.SemiBold,
                                    textDecoration = if (checked) TextDecoration.LineThrough else null,
                                    color = if (checked) Muted else Paper,
                                )
                                Text(ci.hint, color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
                            }
                        }
                    }
                }
            }
            item {
                InfoPanel(Modifier.padding(top = 16.dp, bottom = 24.dp), accent = Danger) {
                    Text("If you find a camera", fontWeight = FontWeight.SemiBold)
                    Text(
                        "1. Don't touch or remove it — it's evidence.\n" +
                            "2. Photograph it and where it's pointing.\n" +
                            "3. Leave the room or cover it, and ask for a different room.\n" +
                            "4. Report it to hotel management and local police.",
                        color = Muted,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                    )
                }
            }
        }
    }
}
