package com.roomsweep.app.camera

import android.Manifest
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
    val lens = mode == FinderMode.LENS
    var useFront by remember { mutableStateOf(!lens) }
    var torchOn by remember { mutableStateOf(lens) }
    var blink by remember { mutableStateOf(lens) }
    var sensitivity by remember { mutableFloatStateOf(0.5f) }
    var spots by remember { mutableStateOf<List<Spot>>(emptyList()) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var hasFlash by remember { mutableStateOf(true) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    val detector = remember { GlintDetector() }
    val clock = remember { BlinkClock() }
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

    LaunchedEffect(sensitivity) { detector.sensitivity = sensitivity }

    // Declared before the camera effect so it is disposed after the camera is unbound.
    DisposableEffect(Unit) {
        onDispose { executor.shutdown() }
    }

    DisposableEffect(lifecycleOwner, useFront) {
        detector.reset()
        spots = emptyList()
        cameraError = null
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
                    if (blinking.get()) {
                        val settling = clock.settling()
                        detector.analyze(img.toLumaFrame(), mirror, LightPhase(clock.phaseId, clock.on), settling)
                    } else {
                        detector.analyze(img.toLumaFrame(), mirror)
                    }
                } catch (e: Exception) {
                    emptyList()
                } finally {
                    img.close()
                }
                mainExecutor.execute { if (!disposed) spots = result }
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

    val reflections = spots.count { it.kind == SpotKind.REFLECTION || it.kind == SpotKind.POINT }
    val lights = spots.count { it.kind == SpotKind.LIGHT }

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
            Canvas(Modifier.fillMaxSize()) {
                val r = 26.dp.toPx()
                spots.forEach { sp ->
                    val c = Offset(sp.x * size.width, sp.y * size.height)
                    if (sp.kind == SpotKind.LIGHT) {
                        drawCircle(Amber, radius = r * 0.7f, center = c, style = Stroke(width = 2.dp.toPx()), alpha = 0.8f)
                    } else {
                        drawCircle(Danger.copy(alpha = 0.25f * sp.confidence), radius = r, center = c)
                        drawCircle(Danger, radius = r, center = c, style = Stroke(width = 3.dp.toPx()))
                        drawCircle(Danger, radius = r * 1.6f, center = c, style = Stroke(width = 1.dp.toPx()), alpha = 0.6f)
                    }
                }
            }
            val status = when {
                cameraError != null -> cameraError ?: ""
                reflections > 0 && lens -> "$reflections possible lens${if (reflections > 1) "es" else ""}"
                reflections > 0 -> "$reflections bright point${if (reflections > 1) "s" else ""}"
                lights > 0 -> "$lights light source${if (lights > 1) "s" else ""} (amber)"
                else -> "Scanning…"
            }
            Text(
                status,
                color = if (reflections > 0 || cameraError != null) Danger else Signal,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Ink.copy(alpha = 0.7f))
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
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

            Column {
                Text("Sensitivity", fontWeight = FontWeight.SemiBold)
                Slider(
                    value = sensitivity,
                    onValueChange = { sensitivity = it },
                    colors = SliderDefaults.colors(thumbColor = Signal, activeTrackColor = Signal, inactiveTrackColor = PanelHi),
                )
                Text("Raise it in a dark room; lower it if you see false alarms.", color = Muted, fontSize = 13.sp)
            }

            if (lens) {
                InfoPanel(accent = Signal) {
                    Text("How to sweep", fontWeight = FontWeight.SemiBold)
                    Text(
                        "1. Turn the room lights off and close the curtains.\n" +
                            "2. Hold the phone at eye level; keep Blink on. The flash and camera sit side by side, which is exactly the angle a lens reflects back to.\n" +
                            "3. Pan slowly, pausing 2–3 seconds on each smoke detector, clock, charger, TV, vent, frame and mirror, from 1–3 metres away.\n" +
                            "4. Red circles blink with the flash — like a lens. Amber circles are lights that stay on. Walk closer and look with your own eyes at every red one: a lens looks like a tiny dark pupil that glints.",
                        color = Muted, fontSize = 14.sp, lineHeight = 21.sp,
                    )
                    Text(
                        "Shiny screws, glass and plastic can also glint. A glint that stays on the same spot of an object as you move sideways is the one to inspect.",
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
                            "purple or white dots that your eyes can't see. Standby LEDs of TVs and chargers also show up — check what each one is.",
                        color = Muted, fontSize = 14.sp, lineHeight = 21.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun chipColors() = FilterChipDefaults.filterChipColors(
    selectedContainerColor = Signal,
    selectedLabelColor = Ink,
)
