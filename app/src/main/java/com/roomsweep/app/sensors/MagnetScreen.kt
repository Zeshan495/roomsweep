package com.roomsweep.app.sensors

import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioManager
import android.media.ToneGenerator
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.roomsweep.app.ui.Amber
import com.roomsweep.app.ui.Danger
import com.roomsweep.app.ui.InfoPanel
import com.roomsweep.app.ui.Ink
import com.roomsweep.app.ui.Muted
import com.roomsweep.app.ui.Panel
import com.roomsweep.app.ui.PanelHi
import com.roomsweep.app.ui.Signal
import com.roomsweep.app.ui.ToolScaffold
import com.roomsweep.app.ui.rememberIsResumed
import com.roomsweep.app.core.MagnetMeter
import kotlinx.coroutines.delay
import kotlin.math.abs

private const val GAUGE_MAX = 100f

@Composable
fun MagnetScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val sm = remember { ctx.getSystemService(SensorManager::class.java) }
    val sensor = remember { sm?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD) }

    val meter = remember { MagnetMeter() }
    var field by remember { mutableFloatStateOf(0f) }
    var baseline by remember { mutableStateOf<Float?>(null) }
    var soundOn by remember { mutableStateOf(true) }
    var unreliable by remember { mutableStateOf(false) }
    val history = remember { mutableStateListOf<Float>() }
    val resumed = rememberIsResumed()

    // Only listen (and beep) while the screen is visible.
    DisposableEffect(sensor, resumed) {
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                if (e.values.size < 3) return
                meter.onSample(e.values[0], e.values[1], e.values[2])
                field = meter.strength
                baseline = meter.baseline
                history.add(meter.strength)
                if (history.size > 150) history.removeAt(0)
            }

            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {
                unreliable = accuracy == SensorManager.SENSOR_STATUS_UNRELIABLE
            }
        }
        if (sensor != null && resumed) sm?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm?.unregisterListener(listener) }
    }

    val base = baseline
    val delta = if (base == null) 0f else abs(field - base)
    val level = when {
        base == null -> "Calibrating — hold still…"
        delta >= MagnetMeter.STRONG -> "Strong — magnet or electronics very close"
        delta >= MagnetMeter.ELEVATED -> "Elevated"
        else -> "Normal"
    }
    val color = when {
        delta >= MagnetMeter.STRONG -> Danger
        delta >= MagnetMeter.ELEVATED -> Amber
        else -> Signal
    }

    // Geiger-counter style beeps: faster as the field rises.
    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 70) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { tone?.release() } }
    LaunchedEffect(soundOn, resumed) {
        while (soundOn && resumed) {
            val interval = MagnetMeter.beepInterval(meter.delta)
            if (interval != null) {
                tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 40)
                delay(interval)
            } else {
                delay(120)
            }
        }
    }

    ToolScaffold("Magnetic sweep", onBack) { pad ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(pad)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (sensor == null) {
                InfoPanel(accent = Danger) {
                    Text("This phone has no magnetometer", fontWeight = FontWeight.SemiBold)
                    Text("Use the other checks instead.", color = Muted)
                }
                return@Column
            }

            Box(Modifier.size(260.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize()) {
                    val stroke = 18.dp.toPx()
                    val inset = stroke / 2
                    val arcSize = Size(size.width - stroke, size.height - stroke)
                    drawArc(PanelHi, 135f, 270f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                    val sweep = 270f * (delta / GAUGE_MAX).coerceIn(0f, 1f)
                    if (sweep > 0.5f) {
                        drawArc(color, 135f, sweep, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "+%.0f".format(delta),
                        fontSize = 56.sp,
                        fontWeight = FontWeight.Bold,
                        color = color,
                        fontFamily = FontFamily.Monospace,
                    )
                    Text("µT above baseline", color = Muted, fontSize = 13.sp)
                    Text(level, color = color, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp))
                }
            }

            // Live trace
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(90.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Panel)
            ) {
                Canvas(
                    Modifier
                        .fillMaxSize()
                        .padding(10.dp)
                ) {
                    if (history.size < 2) return@Canvas
                    val lo = history.min()
                    val hi = maxOf(history.max(), lo + 20f)
                    val path = Path()
                    history.forEachIndexed { i, v ->
                        val x = i / 149f * size.width
                        val y = size.height - (v - lo) / (hi - lo) * size.height
                        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, color, style = Stroke(2.dp.toPx()))
                }
            }

            Text(
                "Raw field: %.1f µT   Baseline: %s".format(field, base?.let { "%.1f".format(it) } ?: "–"),
                color = Muted, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
            )

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(
                    onClick = { meter.recalibrate(); baseline = meter.baseline },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = Signal, contentColor = Ink),
                ) { Text("Recalibrate here", fontWeight = FontWeight.Bold) }
                Text("Beep", color = Muted)
                Switch(
                    checked = soundOn,
                    onCheckedChange = { soundOn = it },
                    colors = SwitchDefaults.colors(checkedTrackColor = Signal, checkedThumbColor = Ink),
                )
            }

            if (unreliable) {
                Text(
                    "Compass needs calibration: wave the phone in a figure-8 a few times, then tap Recalibrate.",
                    color = Amber, fontSize = 13.sp,
                )
            }

            InfoPanel(accent = Signal) {
                Text("How to sweep", fontWeight = FontWeight.SemiBold)
                Text(
                    "1. Hold the phone in the middle of the room, away from metal, and tap Recalibrate.\n" +
                        "2. Move the top of the phone slowly, 1–3 cm from each object.\n" +
                        "3. A spike in something that shouldn't contain electronics — a picture frame, plant, hook, book — deserves a closer look.",
                    color = Muted, fontSize = 14.sp, lineHeight = 21.sp,
                )
                Text(
                    "Expected spikes: speakers, chargers, TVs, metal furniture, wiring in walls. A tiny camera board " +
                        "barely registers unless it has a speaker, motor or transformer — so a quiet reading proves nothing. " +
                        "Use this to decide which objects deserve a closer look.",
                    color = Muted, fontSize = 13.sp,
                )
            }
        }
    }
}
