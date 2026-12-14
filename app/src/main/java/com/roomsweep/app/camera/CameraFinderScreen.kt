package com.roomsweep.app.camera

import android.Manifest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import androidx.camera.core.FocusMeteringAction
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.lifecycle.compose.LifecycleStartEffect
import com.roomsweep.app.core.DetectorStatus
import com.roomsweep.app.ui.SecondaryButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference
import androidx.camera.core.AspectRatio
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.roomsweep.app.core.GlintDetector
import com.roomsweep.app.core.LightPhase
import com.roomsweep.app.core.Spot
import com.roomsweep.app.core.SpotKind
import com.roomsweep.app.ui.Amber
import com.roomsweep.app.ui.Danger
import com.roomsweep.app.ui.InfoPanel
import com.roomsweep.app.ui.Ink
import com.roomsweep.app.ui.Muted
import com.roomsweep.app.ui.PanelHi
import com.roomsweep.app.ui.PermissionPrompt
import com.roomsweep.app.ui.Signal
import com.roomsweep.app.ui.ToolScaffold
import com.roomsweep.app.ui.rememberPermissionGate
import kotlinx.coroutines.delay
import java.util.concurrent.Executors

enum class FinderMode { LENS, INFRARED }

@Composable
fun CameraFinderScreen(mode: FinderMode, onBack: () -> Unit) {
    val title = if (mode == FinderMode.LENS) "Lens finder" else "Night-vision IR finder"
    val gate = rememberPermissionGate(arrayOf(Manifest.permission.CAMERA))
    ToolScaffold(title, onBack) { pad ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(pad)
        ) {
            if (!gate.granted) {
                PermissionPrompt(
                    "Camera access needed",
                    "The camera is used live on your phone to spot lens reflections and infrared light. Nothing is recorded or uploaded.",
                    gate,
                )
            } else {
                FinderContent(mode)
            }
        }
    }
}

@Composable
private fun FinderContent(mode: FinderMode) {
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val lens = mode == FinderMode.LENS
    var useFront by remember { mutableStateOf(!lens) }
    var torchOn by remember { mutableStateOf(lens) }
    var blink by remember { mutableStateOf(lens) }
    var sensitivity by remember { mutableFloatStateOf(0.5f) }
    var spots by remember { mutableStateOf<List<Spot>>(emptyList()) }
    var status by remember { mutableStateOf(DetectorStatus()) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var hasFlash by remember { mutableStateOf(true) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var maxZoom by remember { mutableFloatStateOf(1f) }
    var focusAt by remember { mutableStateOf<Offset?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    val detector = remember { GlintDetector() }
    val clock = remember { BlinkClock() }
    val motion = remember { MotionTracker(ctx) }
    val zoomRef = remember { AtomicReference(1f) }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val mainExecutor = remember { ContextCompat.getMainExecutor(ctx) }
    val previewView = remember {
        PreviewView(ctx).apply {
            // The 3:4 box below matches the 4:3 streams, so FIT_CENTER fills it exactly and
            // normalized analysis coordinates map 1:1 onto the preview.
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    // Read by the analysis thread.
    val blinking = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val tone = remember { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 70) }.getOrNull() }

    LaunchedEffect(sensitivity) { detector.sensitivity = sensitivity }

    // Declared before the camera effect so they are disposed after the camera is unbound.
    DisposableEffect(Unit) {
        onDispose {
            executor.shutdown()
            tone?.release()
        }
    }
    // Gyroscope only while the screen is visible.
    LifecycleStartEffect(Unit) {
        motion.start()
        onStopOrDispose { motion.stop() }
    }

    DisposableEffect(lifecycleOwner, useFront) {
        detector.reset()
        spots = emptyList()
        cameraError = null
        zoom = 1f
        zoomRef.set(1f)
        var disposed = false
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            if (disposed) return@addListener
            val provider = try { future.get() } catch (e: Exception) { cameraError = "Camera unavailable"; return@addListener }
            val selector = if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            @Suppress("DEPRECATION")
            val preview = Preview.Builder()
                .setTargetAspectRatio(AspectRatio.RATIO_4_3)
                .build()
                .also { it.setSurfaceProvider(previewView.surfaceProvider) }
            @Suppress("DEPRECATION")
            val analysis = ImageAnalysis.Builder()
                .setTargetAspectRatio(AspectRatio.RATIO_4_3)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            val mirror = useFront
            analysis.setAnalyzer(executor) { img ->
                val result = try {
                    val m = motion.nextFrame(zoomRef.get())
                    if (blinking.get()) {
                        val settling = clock.settling()
                        detector.analyze(img.toLumaFrame(), mirror, LightPhase(clock.phaseId, clock.on), settling, m)
                    } else {
                        detector.analyze(img.toLumaFrame(), mirror, motion = m)
                    }
                } catch (e: Exception) {
                    emptyList()
                } finally {
                    img.close()
                }
                val st = detector.status
                mainExecutor.execute {
                    if (!disposed) {
                        spots = result
                        status = st
                    }
                }
            }
            try {
                provider.unbindAll()
                if (!provider.hasCamera(selector)) {
                    cameraError = if (useFront) "This phone has no front camera." else "This phone has no back camera."
                    camera = null
                    return@addListener
                }
                val cam = provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
                hasFlash = cam.cameraInfo.hasFlashUnit()
                maxZoom = (cam.cameraInfo.zoomState.value?.maxZoomRatio ?: 1f).coerceIn(1f, 8f)
                // Darken the picture in lens mode: retro-reflections stay saturated, everything else dims.
                val exposure = cam.cameraInfo.exposureState
                if (lens && !useFront && exposure.isExposureCompensationSupported) {
                    val lower = exposure.exposureCompensationRange.lower
                    cam.cameraControl.setExposureCompensationIndex(lower / 2)
                }
                camera = cam
            } catch (e: Exception) {
                cameraError = "Couldn't start the camera: ${e.message ?: e.javaClass.simpleName}"
                camera = null
            }
        }, mainExecutor)
        onDispose {
            disposed = true
            if (future.isDone) runCatching { future.get().unbindAll() }
            camera = null
        }
    }

    // Flashlight: steady, or blinking so reflections can be told apart from lights.
    LaunchedEffect(camera, torchOn, blink, useFront) {
        val cam = camera ?: return@LaunchedEffect
        if (!cam.cameraInfo.hasFlashUnit() || useFront) {
            blinking.set(false)
            return@LaunchedEffect
        }
        if (!torchOn) {
            blinking.set(false)
            cam.cameraControl.enableTorch(false)
            return@LaunchedEffect
        }
        if (!blink) {
            blinking.set(false)
            cam.cameraControl.enableTorch(true)
            return@LaunchedEffect
        }
        detector.reset()
        blinking.set(true)
        try {
            while (true) {
                clock.set(true)
                cam.cameraControl.enableTorch(true)
                delay(BlinkClock.ON_MS)
                clock.set(false)
                cam.cameraControl.enableTorch(false)
                delay(BlinkClock.OFF_MS)
            }
        } finally {
            blinking.set(false)
        }
    }

    // Hide the focus ring after a moment, and messages after a while.
    LaunchedEffect(focusAt) { if (focusAt != null) { delay(1200); focusAt = null } }
    LaunchedEffect(message) { if (message != null) { delay(4000); message = null } }

    val reflections = spots.count { it.kind == SpotKind.REFLECTION || it.kind == SpotKind.POINT }
    val confirmed = spots.count { it.confirmed }
    val infrared = spots.count { it.infrared }
    val lights = spots.count { it.kind == SpotKind.LIGHT }

    // Vibrate and beep when something new worth inspecting appears.
    val alertLevel = if (lens) confirmed * 10 + reflections else infrared * 10 + reflections
    var lastAlert by remember { mutableIntStateOf(0) }
    LaunchedEffect(alertLevel) {
        if (alertLevel > lastAlert) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            tone?.startTone(if (alertLevel >= 10) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP, 120)
        }
        lastAlert = alertLevel
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .background(Ink)
        ) {
            AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            Canvas(
                Modifier
                    .fillMaxSize()
                    .pointerInput(camera) {
                        detectTapGestures { pos ->
                            val cam = camera ?: return@detectTapGestures
                            focusAt = pos
                            val point = previewView.meteringPointFactory.createPoint(pos.x, pos.y)
                            runCatching {
                                cam.cameraControl.startFocusAndMetering(
                                    FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF).build()
                                )
                            }
                        }
                    }
            ) {
                val r = 26.dp.toPx()
                val label = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    textSize = 13.sp.toPx()
                    isFakeBoldText = true
                }
                spots.forEach { sp ->
                    val c = Offset(sp.x * size.width, sp.y * size.height)
                    when {
                        sp.infrared -> {
                            drawCircle(Infrared.copy(alpha = 0.22f), radius = r * 0.8f, center = c)
                            drawCircle(Infrared, radius = r * 0.8f, center = c, style = Stroke(width = 2.5.dp.toPx()))
                            label.color = Infrared.toArgb()
                            drawContext.canvas.nativeCanvas.drawText("IR", c.x + r, c.y - r * 0.6f, label)
                        }
                        sp.kind == SpotKind.LIGHT -> {
                            drawCircle(Amber, radius = r * 0.7f, center = c, style = Stroke(width = 2.dp.toPx()), alpha = 0.8f)
                        }
                        sp.confirmed -> {
                            drawCircle(Danger.copy(alpha = 0.35f), radius = r, center = c)
                            drawCircle(Danger, radius = r, center = c, style = Stroke(width = 4.dp.toPx()))
                            drawCircle(Danger, radius = r * 1.7f, center = c, style = Stroke(width = 2.dp.toPx()))
                            label.color = Danger.toArgb()
                            drawContext.canvas.nativeCanvas.drawText("LENS?", c.x + r * 1.2f, c.y - r * 1.1f, label)
                        }
                        else -> {
                            drawCircle(Danger.copy(alpha = 0.25f * sp.confidence), radius = r, center = c)
                            drawCircle(Danger, radius = r, center = c, style = Stroke(width = 3.dp.toPx()))
                            drawCircle(Danger, radius = r * 1.6f, center = c, style = Stroke(width = 1.dp.toPx()), alpha = 0.6f)
                        }
                    }
                }
                focusAt?.let { drawCircle(Signal, radius = 34.dp.toPx(), center = it, style = Stroke(width = 1.5.dp.toPx())) }
            }
            val headline = when {
                cameraError != null -> cameraError ?: ""
                lens && confirmed > 0 -> "$confirmed likely lens${if (confirmed > 1) "es" else ""} — inspect now"
                lens && reflections > 0 -> "$reflections possible lens${if (reflections > 1) "es" else ""}"
                !lens && infrared > 0 -> "$infrared infrared-like point${if (infrared > 1) "s" else ""}"
                reflections > 0 -> "$reflections bright point${if (reflections > 1) "s" else ""}"
                lights > 0 -> "$lights light source${if (lights > 1) "s" else ""} (amber)"
                else -> "Scanning…"
            }
            Text(
                headline,
                color = if (reflections > 0 || infrared > 0 || cameraError != null) Danger else Signal,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Ink.copy(alpha = 0.7f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
            // Live tips about scanning conditions.
            val hint = when {
                status.moving -> "Hold steady — moving too fast"
                lens && status.tooBright -> "Too bright — turn the room lights off"
                lens && reflections > 0 && confirmed == 0 && motion.available -> "Step sideways a little to confirm"
                message != null -> message
                else -> null
            }
            if (hint != null) {
                Text(
                    hint,
                    color = Amber,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(12.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Ink.copy(alpha = 0.75f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }

        Column(
            Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !useFront,
                    onClick = { useFront = false },
                    label = { Text("Back camera") },
                    colors = chipColors(),
                )
                FilterChip(
                    selected = useFront,
                    onClick = { useFront = true },
                    label = { Text("Front camera") },
                    colors = chipColors(),
                )
            }
            if (!useFront && hasFlash) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = torchOn,
                        onClick = { torchOn = !torchOn },
                        label = { Text("Flashlight") },
                        colors = chipColors(),
                    )
                    if (torchOn) {
                        FilterChip(
                            selected = blink,
                            onClick = { blink = !blink },
                            label = { Text("Blink (recommended)") },
                            colors = chipColors(),
                        )
                    }
                }
            }
            if (lens && (useFront || !hasFlash)) {
                Text(
                    "The lens finder needs the back camera's flashlight. Without it, only light sources can be seen.",
                    color = Amber, fontSize = 13.sp,
                )
            }

            if (maxZoom > 1.05f) {
                Column {
                    Text("Zoom  ${"%.1f".format(zoom)}×", fontWeight = FontWeight.SemiBold)
                    Slider(
                        value = zoom,
                        onValueChange = { z ->
                            zoom = z
                            zoomRef.set(z)
                            camera?.cameraControl?.setZoomRatio(z)
                        },
                        valueRange = 1f..maxZoom,
                        colors = SliderDefaults.colors(thumbColor = Signal, activeTrackColor = Signal, inactiveTrackColor = PanelHi),
                    )
                    Text("Zoom in 2–3× on a suspicious object from across the room. Tap the picture to focus.", color = Muted, fontSize = 13.sp)
                }
            }

            Column {
                Text("Sensitivity", fontWeight = FontWeight.SemiBold)
                Slider(
                    value = sensitivity,
                    onValueChange = { sensitivity = it },
                    colors = SliderDefaults.colors(thumbColor = Signal, activeTrackColor = Signal, inactiveTrackColor = PanelHi),
                )
                Text("Raise it in a dark room; lower it if you see false alarms.", color = Muted, fontSize = 13.sp)
            }

            SecondaryButton("Save photo of this view (evidence)", {
                val frame = previewView.bitmap
                if (frame == null) {
                    message = "Couldn't capture the picture — try again"
                } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    message = "Saving needs Android 10+ — take a screenshot instead"
                } else {
                    val snapshot = spots
                    scope.launch {
                        val uri = withContext(Dispatchers.IO) { Evidence.save(ctx, frame, snapshot) }
                        message = if (uri != null) "Saved to Pictures/RoomSweep" else "Couldn't save the photo"
                    }
                }
            })

            if (lens) {
                InfoPanel(accent = Signal) {
                    Text("How to sweep", fontWeight = FontWeight.SemiBold)
                    Text(
                        "1. Turn the room lights off and close the curtains.\n" +
                            "2. Hold the phone at eye level; keep Blink on. The flash and camera sit side by side, which is exactly the angle a lens reflects back to.\n" +
                            "3. Pan slowly, pausing 2–3 seconds on each smoke detector, clock, charger, TV, vent, frame and mirror, from 1–3 metres away.\n" +
                            "4. When a red circle appears, keep it in view and take a small step to the side. A real lens keeps reflecting from a new angle and turns into a solid \"LENS?\" marker; a shiny screw or glossy surface stops glinting.\n" +
                            "5. Walk up to every LENS? marker and look with your own eyes: a lens looks like a tiny dark pupil that glints.",
                        color = Muted, fontSize = 14.sp, lineHeight = 21.sp,
                    )
                    Text(
                        "Red = blinks with the flash (lens-like). Amber = a light that stays on. The app vibrates when something new appears.",
                        color = Muted, fontSize = 13.sp,
                    )
                }
            } else {
                InfoPanel(accent = Amber) {
                    Text("Test your phone first", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Point a TV remote at the camera and press a button. If you see a flashing light on screen, " +
                            "this camera can see infrared. Most modern phones filter infrared on the back camera, and many on " +
                            "the front one too — if neither shows the remote, this check won't work on your phone.",
                        color = Muted, fontSize = 14.sp, lineHeight = 21.sp,
                    )
                }
                InfoPanel(accent = Signal) {
                    Text("How to sweep", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Make the room as dark as possible, then slowly pan around. Night-vision cameras show up as small " +
                            "purple or white dots that your eyes can't see — often several in a ring around the lens. " +
                            "Purple \"IR\" markers mean a purple tint or a ring of dots. Standby LEDs of TVs and chargers also show up — check what each one is.",
                        color = Muted, fontSize = 14.sp, lineHeight = 21.sp,
                    )
                }
            }
        }
    }
}

/** Colour used for infrared-like points. */
private val Infrared = androidx.compose.ui.graphics.Color(0xFFC77DFF)

@Composable
private fun chipColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = Signal,
    selectedLabelColor = Ink,
)
