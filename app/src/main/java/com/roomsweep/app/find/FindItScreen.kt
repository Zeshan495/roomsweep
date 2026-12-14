package com.roomsweep.app.find

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.SystemClock
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.roomsweep.app.Routes
import com.roomsweep.app.core.FindTarget
import com.roomsweep.app.core.Reach
import com.roomsweep.app.core.SignalTracker
import com.roomsweep.app.core.TargetKind
import com.roomsweep.app.core.Trend
import com.roomsweep.app.ui.Amber
import com.roomsweep.app.ui.Danger
import com.roomsweep.app.ui.InfoPanel
import com.roomsweep.app.ui.Muted
import com.roomsweep.app.ui.Panel
import com.roomsweep.app.ui.PanelHi
import com.roomsweep.app.ui.SecondaryButton
import com.roomsweep.app.ui.SectionLabel
import com.roomsweep.app.ui.Signal
import com.roomsweep.app.ui.ToolScaffold
import com.roomsweep.app.ui.openSystemSettings
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun FindItScreen(
    target: FindTarget,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    vm: FindViewModel = viewModel(),
) {
    // Track only while the screen is visible: stops the radio when you leave or lock the phone.
    LifecycleStartEffect(target) {
        vm.start(target)
        onStopOrDispose { vm.stop() }
    }
    val s by vm.ui.collectAsStateWithLifecycle()
    var soundOn by rememberSaveable { mutableStateOf(true) }
    val now by produceState(SystemClock.elapsedRealtime()) {
        while (true) {
            delay(1000)
            value = SystemClock.elapsedRealtime()
        }
    }

    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 80) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { tone?.release() } }

    if (target.kind == TargetKind.LAN) {
        // One sound per change: a rising "ack" when it drops off, a "nack" when it comes back.
        LaunchedEffect(s.events.size, soundOn) {
            val last = s.events.lastOrNull() ?: return@LaunchedEffect
            if (!soundOn || s.events.size < 2) return@LaunchedEffect
            tone?.startTone(if (last.state == Reach.OFFLINE) ToneGenerator.TONE_PROP_ACK else ToneGenerator.TONE_PROP_NACK, 300)
        }
    } else {
        // Geiger-counter beeps: faster as the signal gets stronger.
        LaunchedEffect(soundOn) {
            while (soundOn) {
                val st = vm.ui.value
                val fresh = st.lastFreshMs?.let { SystemClock.elapsedRealtime() - it < 12_000 } == true
                if (st.readings > 0 && fresh && !st.missing) {
                    tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 45)
                    delay((1400 - st.heat * 1300).toLong().coerceIn(90L, 1400L))
                } else {
                    delay(300)
                }
            }
        }
    }

    ToolScaffold("Find it", onBack) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            InfoPanel {
                Text(target.name, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Text(
                    when (target.kind) {
                        TargetKind.WIFI_AP -> "Wi-Fi network · ${target.id}"
                        TargetKind.BLE -> "Bluetooth device · ${target.id}"
                        TargetKind.LAN -> "Device on this Wi-Fi · ${target.id}"
                    },
                    color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                )
            }

            s.problem?.let { p ->
                InfoPanel(accent = Danger) {
                    Text("Tracking stopped", fontWeight = FontWeight.SemiBold)
                    Text(p, color = Muted, fontSize = 14.sp)
                    TextButton(onClick = { vm.start(target) }) { Text("Try again", color = Signal) }
                }
            }

            if (target.kind == TargetKind.LAN) {
                UnplugTest(s, now)
            } else {
                SignalMeter(s, now)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = vm::resetSignal) { Text("Reset strongest", color = Signal) }
                    Text("Beep", color = Muted, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
                    Switch(
                        checked = soundOn,
                        onCheckedChange = { soundOn = it },
                        colors = SwitchDefaults.colors(checkedTrackColor = Signal),
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                if (target.kind == TargetKind.WIFI_AP && s.throttled) ThrottleCard()
                SignalHowTo(target.kind)
            }

            SecondaryButton("Open the lens finder", { onOpen(Routes.LENS) })
            Box(Modifier.height(16.dp))
        }
    }
}

// ------------------------------------------------------------------ signal meter

@Composable
private fun SignalMeter(s: FindUi, now: Long) {
    val color = when {
        s.heat >= 0.75f -> Danger
        s.heat >= 0.45f -> Amber
        else -> Signal
    }
    val ageS = s.lastFreshMs?.let { ((now - it) / 1000).coerceAtLeast(0) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(250.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = 18.dp.toPx()
                val inset = stroke / 2
                val arc = Size(size.width - stroke, size.height - stroke)
                drawArc(PanelHi, 135f, 270f, false, Offset(inset, inset), arc, style = Stroke(stroke, cap = StrokeCap.Round))
                val sweep = 270f * s.heat
                if (sweep > 0.5f) {
                    drawArc(color, 135f, sweep, false, Offset(inset, inset), arc, style = Stroke(stroke, cap = StrokeCap.Round))
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    s.smoothed?.let { "%.0f".format(it) } ?: "--",
                    fontSize = 60.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                    color = if (s.smoothed == null) Muted else color,
                )
                Text("dBm", color = Muted, fontSize = 13.sp)
                val (label, tc) = when (s.trend) {
                    Trend.WARMER -> "▲ Getting closer" to Amber
                    Trend.COLDER -> "▼ Moving away" to Muted
                    Trend.STEADY -> "● Steady" to Muted
                    Trend.UNKNOWN -> "Listening…" to Muted
                }
                Text(label, color = tc, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
            }
        }
        Text(
            if (s.missing && s.readings == 0) "Not heard yet — keep the screen on and move around slowly."
            else if (s.missing) "Signal lost — you may have moved away, or it switched off."
            else SignalTracker.distanceHint(s.smoothed),
            fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
        )
        Text(
            buildString {
                s.best?.let { append("Strongest so far: $it dBm") }
                if (ageS != null) {
                    if (isNotEmpty()) append("   ·   ")
                    append(if (ageS <= 1) "updated just now" else "updated ${ageS}s ago")
                }
            },
            color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp),
        )
    }

    // Trace of the smoothed signal.
    Box(
        Modifier
            .fillMaxWidth()
            .height(90.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Panel)
    ) {
        val h = s.history
        Canvas(
            Modifier
                .fillMaxSize()
                .padding(10.dp)
        ) {
            if (h.size < 2) return@Canvas
            val lo = minOf(h.min(), -90.0)
            val hi = maxOf(h.max(), -35.0)
            val path = Path()
            h.forEachIndexed { i, v ->
                val x = i / (h.size - 1).toFloat() * size.width
                val y = (size.height - (v - lo) / (hi - lo) * size.height).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(path, color, style = Stroke(2.dp.toPx()))
        }
    }
}

@Composable
private fun ThrottleCard() {
    val ctx = LocalContext.current
    InfoPanel(accent = Amber) {
        Text("Android is slowing down Wi-Fi scans", fontWeight = FontWeight.SemiBold)
        Text(
            "Right now the reading only updates about every 30 seconds. For a live meter, turn off Wi-Fi scan " +
                "throttling:\n1. Settings → About phone → tap Build number 7 times.\n" +
                "2. Settings → System → Developer options → turn OFF \"Wi-Fi scan throttling\".\n" +
                "Turn it back on after your sweep to save battery.",
            color = Muted, fontSize = 13.sp, lineHeight = 19.sp,
        )
        TextButton(onClick = { ctx.openSystemSettings(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) }) {
            Text("Open Developer options", color = Signal)
        }
    }
}

@Composable
private fun SignalHowTo(kind: TargetKind) {
    InfoPanel(accent = Signal) {
        Text("How to home in", fontWeight = FontWeight.SemiBold)
        Text(
            "1. Stand in the middle of the room, hold the phone at chest height and turn slowly in a full circle. " +
                "Your body blocks the signal, so it's strongest when you face the device.\n" +
                "2. Walk that way slowly, pausing a few seconds at each step — the number climbs as you get closer.\n" +
                "3. Below about −45 dBm it's within arm's reach. Check every object there: clocks, chargers, smoke " +
                "detectors, frames, plants, vents. Then use the lens finder on that spot.",
            color = Muted, fontSize = 13.sp, lineHeight = 19.sp,
        )
        if (kind == TargetKind.BLE) {
            Text(
                "Some devices change their Bluetooth address every ~15 minutes for privacy. If the signal vanishes " +
                    "for good, run the Bluetooth sweep again and pick the device from the new list.",
                color = Muted, fontSize = 12.sp, lineHeight = 17.sp,
            )
        }
    }
}

// ------------------------------------------------------------------ unplug test

@Composable
private fun UnplugTest(s: FindUi, now: Long) {
    val (title, sub, color) = when (s.reach) {
        Reach.ONLINE -> Triple("ONLINE", "The device is answering", Danger)
        Reach.OFFLINE -> Triple("OFFLINE", "It stopped answering", Signal)
        Reach.UNKNOWN -> Triple("CHECKING", "Looking for the device…", Muted)
    }
    val wallNow = remember(now) { System.currentTimeMillis() } // refreshed every second via `now`
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .size(200.dp)
                .clip(CircleShape)
                .background(color.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(150.dp)
                    .clip(CircleShape)
                    .background(color.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(title, color = color, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text(sub, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 10.dp))
        s.lastSeenWallMs?.let {
            val ago = ((wallNow - it) / 1000).coerceAtLeast(0)
            Text(
                if (ago <= 2) "Answered just now" else "Last answered ${ago}s ago",
                color = Muted, fontSize = 13.sp,
            )
        }
        if (s.reach == Reach.OFFLINE && s.lastSeenWallMs == null && s.probes >= 3) {
            Text(
                "It hasn't answered at all. It may have changed address or block these checks — run the network scan again.",
                color = Amber, fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp),
            )
        }
    }

    InfoPanel(accent = Signal) {
        Text("The unplug test", fontWeight = FontWeight.SemiBold)
        Text(
            "Your phone can't measure the signal of a device on the hotel Wi-Fi, but it can tell when it goes " +
                "offline. Keep this screen open:\n" +
                "1. Unplug or switch off ONE item: clock radio, USB charger, TV box, lamp, air purifier, plug-in smoke detector.\n" +
                "2. Wait about 5 seconds.\n" +
                "3. If the status flips to OFFLINE, you've found it. If not, plug it back in and try the next item.",
            color = Muted, fontSize = 13.sp, lineHeight = 19.sp,
        )
        Text(
            "Battery-powered cameras won't go offline when unplugged — for those, use the lens finder.",
            color = Muted, fontSize = 12.sp, lineHeight = 17.sp,
        )
    }

    if (s.events.size > 1) {
        SectionLabel("What happened")
        val fmt = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            s.events.drop(1).reversed().forEach { e ->
                val off = e.state == Reach.OFFLINE
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Panel)
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(fmt.format(Date(e.atMs)), fontFamily = FontFamily.Monospace, color = Muted, fontSize = 13.sp)
                    Text(
                        if (off) "  Went offline — what did you just unplug?" else "  Back online",
                        color = if (off) Signal else Color.Unspecified,
                        fontSize = 14.sp, fontWeight = if (off) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}

/** Small "Find it" link shown on findings and device rows. */
@Composable
fun FindItButton(onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp, vertical = 0.dp)) {
        Text("◎  Find it — locate this device", color = Signal, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
}
