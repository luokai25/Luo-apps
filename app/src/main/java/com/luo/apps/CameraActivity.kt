package com.luo.apps

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import java.util.concurrent.TimeUnit
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import java.util.concurrent.Executors

private val CamBg = Color(0xFF080A0E)
private val CamText = Color(0xFFF0F3F8)
private val CamMuted = Color(0xFFADB6C3)

class CameraActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.BLACK
        window.navigationBarColor = android.graphics.Color.BLACK
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = CamBg, surface = Color(0xFF171B22), primary = CamText)) {
                LuoCameraScreen(onClose = { finish() })
            }
        }
    }
}

@Composable
private fun LuoCameraScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val activity = context as ComponentActivity
    val executor = remember { Executors.newSingleThreadExecutor() }
    var permitted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permitted = it }
    var facing by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    var flash by remember { mutableIntStateOf(ImageCapture.FLASH_MODE_AUTO) }
    var grid by remember { mutableStateOf(true) }
    var timer by remember { mutableIntStateOf(0) }
    var countdown by remember { mutableIntStateOf(0) }
    var exposure by remember { mutableIntStateOf(0) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var preview by remember { mutableStateOf<PreviewView?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("READY") }

    DisposableEffect(Unit) { onDispose { executor.shutdown() } }

    LaunchedEffect(permitted, facing, preview) {
        val view = preview
        if (permitted && view != null) {
            val future = ProcessCameraProvider.getInstance(context)
            future.addListener({
                runCatching {
                    val provider = future.get()
                    val usePreview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                    val useCapture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setFlashMode(flash).build()
                    val selector = CameraSelector.Builder().requireLensFacing(facing).build()
                    provider.unbindAll()
                    camera = provider.bindToLifecycle(owner, selector, usePreview, useCapture)
                    capture = useCapture
                    camera?.cameraControl?.setZoomRatio(zoom)
                    val range = camera?.cameraInfo?.exposureState?.exposureCompensationRange
                    if (range != null) camera?.cameraControl?.setExposureCompensationIndex(exposure.coerceIn(range.lower, range.upper))
                    status = "READY"
                }.onFailure { status = "CAMERA UNAVAILABLE" }
            }, ContextCompat.getMainExecutor(context))
        }
    }
    LaunchedEffect(flash) { capture?.flashMode = flash }
    LaunchedEffect(zoom) { camera?.cameraControl?.setZoomRatio(zoom) }
    LaunchedEffect(exposure) {
        val range = camera?.cameraInfo?.exposureState?.exposureCompensationRange
        if (range != null) camera?.cameraControl?.setExposureCompensationIndex(exposure.coerceIn(range.lower, range.upper))
    }

    fun takePhoto() {
        val useCapture = capture ?: return
        if (busy) return
        busy = true
        status = "CAPTURING"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Luo-" + System.currentTimeMillis() + ".jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Luo Apps")
        }
        val output = ImageCapture.OutputFileOptions.Builder(context.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values).build()
        useCapture.takePicture(output, executor, object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                activity.runOnUiThread { busy = false; status = "PHOTO SAVED" }
            }
            override fun onError(exception: ImageCaptureException) {
                activity.runOnUiThread { busy = false; status = "CAPTURE FAILED" }
            }
        })
    }

    Box(Modifier.fillMaxSize().background(CamBg)) {
        if (permitted) {
            AndroidView(
                factory = { ctx -> PreviewView(ctx).also { it.scaleType = PreviewView.ScaleType.FILL_CENTER; preview = it } },
                modifier = Modifier.fillMaxSize().pointerInput(camera) {
                    detectTapGestures { point ->
                        val view = preview
                        val activeCamera = camera
                        if (view != null && activeCamera != null) {
                            val meteringPoint = view.meteringPointFactory.createPoint(point.x, point.y)
                            val action = FocusMeteringAction.Builder(meteringPoint)
                                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                .build()
                            activeCamera.cameraControl.startFocusAndMetering(action)
                            status = "FOCUSING"
                        }
                    }
                }
            )
            if (grid) Canvas(Modifier.fillMaxSize()) {
                val w = size.width / 3f
                val h = size.height / 3f
                for (i in 1..2) {
                    drawLine(Color.White.copy(alpha = .28f), Offset(w * i, 0f), Offset(w * i, size.height), 1.dp.toPx())
                    drawLine(Color.White.copy(alpha = .28f), Offset(0f, h * i), Offset(size.width, h * i), 1.dp.toPx())
                }
            }
        } else {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Luo Camera", color = CamText, fontSize = 25.sp)
                Text("Camera access is needed to take photos.", color = CamMuted, modifier = Modifier.padding(16.dp))
                Button(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text("Allow camera") }
            }
        }
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                CamControl(Icons.Rounded.ArrowBack, "Close") { onClose() }
                Spacer(Modifier.weight(1f))
                Text("LUO CAMERA", color = CamText, fontSize = 12.sp, letterSpacing = 3.sp)
                Spacer(Modifier.weight(1f))
                CamControl(Icons.Rounded.GridOn, "Composition grid") { grid = !grid }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                CamControl(when (flash) { ImageCapture.FLASH_MODE_ON -> Icons.Rounded.FlashOn; ImageCapture.FLASH_MODE_OFF -> Icons.Rounded.FlashOff; else -> Icons.Rounded.FlashAuto }, "Flash mode") {
                    flash = when (flash) { ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON; ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_OFF; else -> ImageCapture.FLASH_MODE_AUTO }
                }
                CamControl(Icons.Rounded.Timer, "Capture timer") { timer = when (timer) { 0 -> 3; 3 -> 10; else -> 0 } }
                Text(if (timer == 0) "TIMER OFF" else timer.toString() + "s TIMER", color = CamText, fontSize = 10.sp, letterSpacing = 1.sp)
                CamControl(if (facing == CameraSelector.LENS_FACING_BACK) Icons.Rounded.CameraFront else Icons.Rounded.CameraRear, "Switch lens") {
                    facing = if (facing == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
                    zoom = 1f
                }
            }
            Spacer(Modifier.weight(1f))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)).background(Color(0xE8090B0F)).padding(horizontal = 22.dp, vertical = 16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    listOf(.6f, 1f, 2f, 4f).forEach { factor ->
                        Surface(
                            modifier = Modifier.size(43.dp).clickable { zoom = factor },
                            shape = CircleShape,
                            color = if (zoom == factor) CamText else Color(0x22FFFFFF)
                        ) { Box(contentAlignment = Alignment.Center) { Text(if (factor == 1f) "1×" else factor.toString() + "×", color = if (zoom == factor) CamBg else CamText, fontSize = 12.sp) } }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("EV", color = CamMuted, fontSize = 10.sp)
                    Slider(value = exposure.toFloat(), onValueChange = { exposure = it.toInt() }, valueRange = -3f..3f, modifier = Modifier.weight(1f))
                    Text(if (exposure > 0) "+" + exposure else exposure.toString(), color = CamText, fontSize = 11.sp)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(status + " · TAP TO FOCUS", color = CamMuted, fontSize = 8.sp, letterSpacing = 1.sp, modifier = Modifier.weight(1f))
                    Box(Modifier.size(76.dp).border(3.dp, CamText, CircleShape).padding(6.dp).clip(CircleShape)
                        .background(if (busy) CamMuted else CamText).clickable(enabled = permitted && !busy) {
                            if (timer == 0) takePhoto() else countdown = timer
                        }, contentAlignment = Alignment.Center) {
                        if (countdown > 0) Text(countdown.toString(), color = CamBg, fontSize = 24.sp)
                    }
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
    LaunchedEffect(countdown) {
        if (countdown > 0) {
            delay(1000)
            countdown -= 1
            if (countdown == 0) takePhoto()
        }
    }
}

@Composable
private fun CamControl(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    Surface(modifier = Modifier.size(42.dp).clickable(onClick = onClick), shape = CircleShape, color = Color(0x77080A0E),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x55FFFFFF))) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = description, tint = CamText, modifier = Modifier.size(19.dp)) }
    }
}
