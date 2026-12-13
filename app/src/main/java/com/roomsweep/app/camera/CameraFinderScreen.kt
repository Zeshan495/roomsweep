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
import java.util.concurrent.Executors

enum class FinderMode { LENS, INFRARED }

@Composable
fun CameraFinderScreen(mode: FinderMode, onBack: () -> Unit) {
    val title = if (mode == FinderMode.LENS) "Lens glint finder" else "Night-vision IR finder"
    val (granted, request) = rememberPermissionGate(arrayOf(Manifest.permission.CAMERA))
    ToolScaffold(title, onBack) { pad ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(pad)
        ) {
            if (!granted) {
                PermissionPrompt(
                    "Camera access needed",
                    "The camera is used live on your phone to spot lens reflections and infrared light. Nothing is recorded or uploaded.",
                    request,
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
    var useFront by remember { mutableStateOf(mode == FinderMode.INFRARED) }
    var torchOn by remember { mutableStateOf(mode == FinderMode.LENS) }
    var sensitivity by remember { mutableFloatStateOf(0.5f) }
    var spots by remember { mutableStateOf<List<Spot>>(emptyList()) }
    var camera by remember { mutableStateOf<Camera?>(null) }

    val detector = remember { GlintDetector() }
    val executor = remember { Executors.newSingleThreadExecutor() }
    val mainExecutor = remember { ContextCompat.getMainExecutor(ctx) }
    val previewView = remember {
        PreviewView(ctx).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    LaunchedEffect(sensitivity) { detector.sensitivity = sensitivity }

    // Declared before the camera effect so it is disposed after the camera is unbound.
    DisposableEffect(Unit) {
        onDispose { executor.shutdown() }
    }

    DisposableEffect(lifecycleOwner, useFront) {
        detector.reset()
        spots = emptyList()
        val future = ProcessCameraProvider.getInstance(ctx)
        future.addListener({
            val provider = future.get()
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
                    detector.analyze(img, mirror)
                } catch (e: Exception) {
                    emptyList()
                } finally {
                    img.close()
                }
                mainExecutor.execute { spots = result }
            }
            try {
                provider.unbindAll()
                camera = provider.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
            } catch (e: Exception) {
                camera = null
            }
        }, mainExecutor)
        onDispose {
            if (future.isDone) future.get().unbindAll()
            camera = null
        }
    }

    LaunchedEffect(camera, torchOn, useFront) {
        val cam = camera ?: return@LaunchedEffect
        if (cam.cameraInfo.hasFlashUnit()) cam.cameraControl.enableTorch(torchOn && !useFront)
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
            Canvas(Modifier.fillMaxSize()) {
                val r = 26.dp.toPx()
                spots.forEach { sp ->
                    val c = Offset(sp.x * size.width, sp.y * size.height)
                    drawCircle(Danger.copy(alpha = 0.25f * sp.confidence), radius = r, center = c)
                    drawCircle(Danger, radius = r, center = c, style = Stroke(width = 3.dp.toPx()))
                    drawCircle(Danger, radius = r * 1.6f, center = c, style = Stroke(width = 1.dp.toPx()), alpha = 0.6f)
                }
            }
            Text(
                if (spots.isEmpty()) "Scanning…" else "${spots.size} suspicious point${if (spots.size > 1) "s" else ""}",
                color = if (spots.isEmpty()) Signal else Danger,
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
                if (!useFront) {
                    FilterChip(
                        selected = torchOn,
                        onClick = { torchOn = !torchOn },
                        label = { Text("Flashlight") },
                        colors = chipColors(),
                    )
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

            if (mode == FinderMode.LENS) {
                InfoPanel(accent = Signal) {
                    Text("How to sweep", fontWeight = FontWeight.SemiBold)
                    Text(
                        "1. Turn the room lights off and close the curtains.\n" +
                            "2. Hold the phone at eye level with the flashlight on.\n" +
                            "3. Pan slowly across smoke detectors, clocks, chargers, TV, vents, frames, mirrors.\n" +
                            "4. A lens shows as a tiny sharp glint that stays put when you move a little. Circled points are worth a close look.",
                        color = Muted, fontSize = 14.sp, lineHeight = 21.sp,
                    )
                }
            } else {
                InfoPanel(accent = Amber) {
                    Text("Test your phone first", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Point a TV remote at the camera and press a button. If you see a flashing light on screen, " +
                            "this camera can see infrared. If not, try the other camera — many phones block IR on the back camera only.",
                        color = Muted, fontSize = 14.sp, lineHeight = 21.sp,
                    )
                }
                InfoPanel(accent = Signal) {
                    Text("How to sweep", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Make the room as dark as possible, then slowly pan around. Night-vision cameras glow as small purple or white dots that your eyes can't see.",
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
