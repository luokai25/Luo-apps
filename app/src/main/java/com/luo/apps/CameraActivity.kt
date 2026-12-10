package com.luo.apps

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicInteger
import java.io.File

private val CamBg = Color(0xFF080A0E)
private val CamText = Color(0xFFF0F3F8)
private val CamMuted = Color(0xFFADB6C3)

internal const val CAMERA_PRIVATE_PREFS = "camera_private_captures"
internal const val PENDING_PRIVATE_PHOTO = "pending_private_photo"
internal const val PENDING_PRIVATE_VIDEO = "pending_private_video"

private fun privateCaptureDirectory(context: Context): File {
    val directory = File(context.filesDir, "private-captures")
    check(directory.isDirectory || directory.mkdirs()) { "Private capture storage is unavailable." }
    return directory
}

private fun createPrivateCaptureFile(context: Context, prefix: String, suffix: String): File =
    File.createTempFile(prefix, suffix, privateCaptureDirectory(context))

private fun savePendingPrivateCapture(context: Context, key: String, file: File): Boolean {
    // A private capture path must survive process death, including while CameraX
    // is still writing the file. Commit this tiny marker before capture starts.
    return context.getSharedPreferences(CAMERA_PRIVATE_PREFS, Context.MODE_PRIVATE)
        .edit().putString(key, file.absolutePath).commit()
}

private fun clearPendingPrivateCapture(context: Context, key: String, file: File? = null) {
    val prefs = context.getSharedPreferences(CAMERA_PRIVATE_PREFS, Context.MODE_PRIVATE)
    val current = prefs.getString(key, null)
    if (file == null || current == file.absolutePath) {
        prefs.edit().remove(key).commit()
    }
}

private fun restorePendingPrivateCapture(context: Context, key: String): File? {
    val prefs = context.getSharedPreferences(CAMERA_PRIVATE_PREFS, Context.MODE_PRIVATE)
    val directory = runCatching { privateCaptureDirectory(context).canonicalFile }.getOrNull()
    val file = prefs.getString(key, null)?.let { runCatching { File(it).canonicalFile }.getOrNull() }
        ?.takeIf { it.isFile && directory != null && it.parentFile == directory }
    if (file == null) prefs.edit().remove(key).apply()
    return file
}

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
    val executor = remember(context) { ContextCompat.getMainExecutor(context) }
    // Ignore delayed CameraX provider callbacks from an older camera/permission request.
    val bindGeneration = remember { AtomicInteger(0) }
    var permitted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permitted = it }
    var facing by remember { mutableIntStateOf(CameraSelector.LENS_FACING_BACK) }
    var mode by remember { mutableStateOf("PHOTO") }
    var audioGranted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) }
    var audioPermissionAsked by remember { mutableStateOf(audioGranted) }
    var torch by remember { mutableStateOf(false) }
    var hasFlashUnit by remember { mutableStateOf(false) }
    var flash by remember { mutableIntStateOf(ImageCapture.FLASH_MODE_AUTO) }
    var grid by remember { mutableStateOf(true) }
    var proControls by remember { mutableStateOf(false) }
    var timer by remember { mutableIntStateOf(0) }
    var countdown by remember { mutableIntStateOf(0) }
    var exposure by remember { mutableIntStateOf(0) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var capture by remember { mutableStateOf<ImageCapture?>(null) }
    var videoCapture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var status by remember { mutableStateOf("READY") }
    val audioPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        audioGranted = it
        audioPermissionAsked = true
        status = if (it) "MIC READY · TAP RECORD" else "SILENT VIDEO · TAP RECORD"
    }
    var preview by remember { mutableStateOf<PreviewView?>(null) }
    var busy by remember { mutableStateOf(false) }
    var lastPhotoUri by remember { mutableStateOf<Uri?>(null) }
    var privatePhotoCapture by remember { mutableStateOf(false) }
    var privateVideoCapture by remember { mutableStateOf(false) }
    var pendingPrivatePhotoFile by remember(context) { mutableStateOf(restorePendingPrivateCapture(context, PENDING_PRIVATE_PHOTO)) }
    var pendingPrivateVideoFile by remember(context) { mutableStateOf(restorePendingPrivateCapture(context, PENDING_PRIVATE_VIDEO)) }
    var lastVideoUri by remember { mutableStateOf<Uri?>(null) }
    var showPhotoReview by remember { mutableStateOf(false) }
    var focusPoint by remember { mutableStateOf<Offset?>(null) }

    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    permitted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
                    audioGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                    audioPermissionAsked = audioGranted
                    pendingPrivatePhotoFile = restorePendingPrivateCapture(context, PENDING_PRIVATE_PHOTO)
                    pendingPrivateVideoFile = restorePendingPrivateCapture(context, PENDING_PRIVATE_VIDEO)
                }
                Lifecycle.Event.ON_STOP -> {
                    countdown = 0
                    if (recording != null) {
                        status = "SAVING VIDEO"
                        recording?.stop()
                    }
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            bindGeneration.incrementAndGet()
            recording?.stop()
        }
    }

    LaunchedEffect(permitted, facing, preview) {
        val generation = bindGeneration.incrementAndGet()
        hasFlashUnit = false
        val view = preview
        val future = ProcessCameraProvider.getInstance(context)
        if (permitted && view != null) {
            future.addListener({
                if (bindGeneration.get() != generation || !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@addListener
                runCatching {
                    val provider = future.get()
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                        provider.unbindAll()
                        camera = null
                        capture = null
                        videoCapture = null
                        return@runCatching
                    }
                    val usePreview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                    val useCapture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setFlashMode(flash).build()
                    val recorder = Recorder.Builder()
                        .setQualitySelector(QualitySelector.fromOrderedList(listOf(Quality.FHD, Quality.HD, Quality.SD)))
                        .build()
                    val useVideo = VideoCapture.withOutput(recorder)
                    val selector = CameraSelector.Builder().requireLensFacing(facing).build()
                    val hasRequestedCamera = runCatching { provider.hasCamera(selector) }.getOrDefault(false)
                    if (!hasRequestedCamera) {
                        val fallbackFacing = if (facing == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
                        val fallbackSelector = CameraSelector.Builder().requireLensFacing(fallbackFacing).build()
                        val hasFallbackCamera = runCatching { provider.hasCamera(fallbackSelector) }.getOrDefault(false)
                        provider.unbindAll()
                        camera = null
                        capture = null
                        videoCapture = null
                        hasFlashUnit = false
                        if (hasFallbackCamera) {
                            facing = fallbackFacing
                            status = "SWITCHING TO AVAILABLE CAMERA"
                        } else {
                            status = "NO COMPATIBLE CAMERA FOUND"
                        }
                        return@runCatching
                    }
                    provider.unbindAll()
                    camera = provider.bindToLifecycle(owner, selector, usePreview, useCapture, useVideo)
                    capture = useCapture
                    videoCapture = useVideo
                    hasFlashUnit = camera?.cameraInfo?.hasFlashUnit() == true
                    camera?.cameraControl?.enableTorch(mode == "VIDEO" && torch)
                    camera?.cameraControl?.setZoomRatio(zoom)
                    val range = camera?.cameraInfo?.exposureState?.exposureCompensationRange
                    if (range != null) camera?.cameraControl?.setExposureCompensationIndex(exposure.coerceIn(range.lower, range.upper))
                    status = "READY"
                }.onFailure { status = "CAMERA UNAVAILABLE" }
            }, ContextCompat.getMainExecutor(context))
        } else {
            future.addListener({
                if (bindGeneration.get() != generation || !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@addListener
                runCatching { future.get().unbindAll() }
                camera = null
                capture = null
                videoCapture = null
                torch = false
                status = "CAMERA ACCESS REQUIRED"
            }, ContextCompat.getMainExecutor(context))
        }
    }
    LaunchedEffect(flash) { capture?.flashMode = flash }
    val zoomState = camera?.cameraInfo?.zoomState?.value
    val zoomOptions = listOf(0.6f, 1f, 2f, 4f).filter { factor ->
        zoomState == null || factor in zoomState.minZoomRatio..zoomState.maxZoomRatio
    }
    LaunchedEffect(camera) {
        val limits = camera?.cameraInfo?.zoomState?.value
        if (limits != null) zoom = zoom.coerceIn(limits.minZoomRatio, limits.maxZoomRatio)
    }
    LaunchedEffect(zoom, camera) {
        val limits = camera?.cameraInfo?.zoomState?.value
        if (limits != null) camera?.cameraControl?.setZoomRatio(zoom.coerceIn(limits.minZoomRatio, limits.maxZoomRatio))
    }
    LaunchedEffect(mode, torch) {
        camera?.cameraControl?.enableTorch(mode == "VIDEO" && torch)
    }
    LaunchedEffect(exposure) {
        val range = camera?.cameraInfo?.exposureState?.exposureCompensationRange
        if (range != null) camera?.cameraControl?.setExposureCompensationIndex(exposure.coerceIn(range.lower, range.upper))
    }

    fun takePhoto() {
        val useCapture = capture ?: return
        if (busy) return
        busy = true
        status = if (privatePhotoCapture) "CAPTURING PRIVATELY" else "CAPTURING"
        if (privatePhotoCapture) {
            val privateFile = try {
                createPrivateCaptureFile(context, "luo-private-capture-", ".jpg")
            } catch (_: Exception) {
                busy = false
                status = "PRIVATE STORAGE UNAVAILABLE"
                return
            }
            if (!savePendingPrivateCapture(context, PENDING_PRIVATE_PHOTO, privateFile)) {
                privateFile.delete()
                busy = false
                status = "COULDN'T SAVE PRIVATE CAPTURE STATE"
                return
            }
            val privateOutput = ImageCapture.OutputFileOptions.Builder(privateFile).build()
            try {
                useCapture.takePicture(privateOutput, executor, object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                        ContextCompat.getMainExecutor(context).execute {
                            busy = false
                            if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                val opened = runCatching { VaultIntents.openPrivateFile(context, privateFile) }.isSuccess
                                if (opened) {
                                    status = "PRIVATE PHOTO · OPENED IN VAULT"
                                } else {
                                    pendingPrivatePhotoFile = privateFile
                                    status = "PRIVATE PHOTO READY · TAP LOCK TO SECURE"
                                }
                            } else {
                                // Don't launch Vault unexpectedly after the Camera screen has left.
                                pendingPrivatePhotoFile = privateFile
                                status = "PRIVATE PHOTO READY · TAP LOCK TO SECURE"
                            }
                        }
                    }
                    override fun onError(exception: ImageCaptureException) {
                        privateFile.delete()
                        clearPendingPrivateCapture(context, PENDING_PRIVATE_PHOTO, privateFile)
                        ContextCompat.getMainExecutor(context).execute { busy = false; status = "PRIVATE CAPTURE FAILED · TRY AGAIN" }
                    }
                })
            } catch (_: Exception) {
                privateFile.delete()
                clearPendingPrivateCapture(context, PENDING_PRIVATE_PHOTO, privateFile)
                busy = false
                status = "PRIVATE CAPTURE COULD NOT START · TRY AGAIN"
            }
            return
        }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "Luo-" + System.currentTimeMillis() + ".jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Luo Apps")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val output = ImageCapture.OutputFileOptions.Builder(context.contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values).build()
        try {
            useCapture.takePicture(output, executor, object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                    val savedUri = result.savedUri
                    val published = savedUri != null && (
                        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                            runCatching {
                                context.contentResolver.update(savedUri, ContentValues().apply {
                                    put(MediaStore.Images.Media.IS_PENDING, 0)
                                }, null, null) > 0
                            }.getOrDefault(false)
                        )
                    if (!published) {
                        savedUri?.let { uri -> runCatching { context.contentResolver.delete(uri, null, null) } }
                        ContextCompat.getMainExecutor(context).execute {
                            busy = false
                            status = "PHOTO SAVE FAILED · TRY AGAIN"
                        }
                        return
                    }
                    ContextCompat.getMainExecutor(context).execute {
                        lastPhotoUri = savedUri
                        busy = false
                        status = "PHOTO SAVED"
                    }
                }
                override fun onError(exception: ImageCaptureException) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        runCatching {
                            val cursor = context.contentResolver.query(
                                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                                arrayOf(MediaStore.Images.Media._ID),
                                MediaStore.Images.Media.DISPLAY_NAME + " = ? AND " + MediaStore.Images.Media.IS_PENDING + " = 1",
                                arrayOf(values.getAsString(MediaStore.Images.Media.DISPLAY_NAME)),
                                null
                            )
                            cursor?.use {
                                val idColumn = it.getColumnIndex(MediaStore.Images.Media._ID)
                                if (idColumn >= 0) while (it.moveToNext()) {
                                    val failedUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, it.getLong(idColumn))
                                    context.contentResolver.delete(failedUri, null, null)
                                }
                            }
                        }
                    }
                    ContextCompat.getMainExecutor(context).execute { busy = false; status = "CAPTURE FAILED · TRY AGAIN" }
                }
            })
        } catch (_: Exception) {
            busy = false
            status = "PHOTO COULD NOT START · TRY AGAIN"
        }
    }

    fun startVideoRecording() {
        val useVideo = videoCapture ?: return
        val privateFile = if (privateVideoCapture) {
            try {
                createPrivateCaptureFile(context, "luo-private-capture-video-", ".mp4")
            } catch (_: Exception) {
                status = "PRIVATE STORAGE UNAVAILABLE"
                return
            }
        } else null
        if (privateFile != null && !savePendingPrivateCapture(context, PENDING_PRIVATE_VIDEO, privateFile)) {
            privateFile.delete()
            status = "COULDN'T SAVE PRIVATE CAPTURE STATE"
            return
        }
        try {
            val pending = if (privateFile != null) {
                useVideo.output.prepareRecording(context, FileOutputOptions.Builder(privateFile).build())
            } else {
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, "Luo-Video-" + System.currentTimeMillis() + ".mp4")
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Luo Apps")
                        put(MediaStore.Video.Media.IS_PENDING, 1)
                    }
                }
                val output = MediaStoreOutputOptions.Builder(context.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
                    .setContentValues(values)
                    .build()
                useVideo.output.prepareRecording(context, output)
            }
            var recordingRequest = pending
            if (audioGranted) recordingRequest = recordingRequest.withAudioEnabled()
            recording = recordingRequest.start(ContextCompat.getMainExecutor(context)) { event ->
                when (event) {
                    is VideoRecordEvent.Start -> status = if (audioGranted) "RECORDING · MIC ON" else "RECORDING · SILENT"
                    is VideoRecordEvent.Finalize -> {
                        recording = null
                        val savedUri = event.outputResults.outputUri
                        if (privateFile != null) {
                            if (event.hasError()) {
                                privateFile.delete()
                                clearPendingPrivateCapture(context, PENDING_PRIVATE_VIDEO, privateFile)
                                status = "PRIVATE VIDEO FAILED · TRY AGAIN"
                            } else {
                                if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                    status = "PRIVATE VIDEO · OPENING VAULT"
                                    runCatching { VaultIntents.openPrivateFile(context, privateFile) }
                                        .onFailure {
                                            pendingPrivateVideoFile = privateFile
                                            status = "PRIVATE VIDEO READY · TAP LOCK TO SECURE"
                                        }
                                } else {
                                    pendingPrivateVideoFile = privateFile
                                    status = "PRIVATE VIDEO READY · TAP LOCK TO SECURE"
                                }
                            }
                        } else {
                            var savedSuccessfully = !event.hasError() && savedUri != Uri.EMPTY
                            if (savedSuccessfully && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                savedSuccessfully = runCatching {
                                    context.contentResolver.update(savedUri, ContentValues().apply {
                                        put(MediaStore.Video.Media.IS_PENDING, 0)
                                    }, null, null) > 0
                                }.getOrDefault(false)
                            }
                            if (!savedSuccessfully && savedUri != Uri.EMPTY) {
                                runCatching { context.contentResolver.delete(savedUri, null, null) }
                            }
                            if (savedSuccessfully) lastVideoUri = savedUri
                            status = if (!savedSuccessfully) "VIDEO SAVE FAILED · TRY AGAIN"
                                else if (audioGranted) "VIDEO SAVED" else "VIDEO SAVED · SILENT"
                        }
                    }
                }
            }
        } catch (_: Exception) {
            recording = null
            if (privateFile != null) {
                runCatching { privateFile.delete() }
                clearPendingPrivateCapture(context, PENDING_PRIVATE_VIDEO, privateFile)
            }
            status = if (privateFile != null) "PRIVATE VIDEO COULD NOT START · TRY AGAIN"
                else "VIDEO COULD NOT START · TRY AGAIN"
        }
    }

    fun toggleVideoRecording() {
        val active = recording
        if (active != null) {
            status = "SAVING VIDEO"
            active.stop()
        } else if (!audioPermissionAsked) {
            audioPermission.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            startVideoRecording()
        }
    }

    LuoGlassBackdrop {
        if (permitted) {
            AndroidView(
                factory = { ctx -> PreviewView(ctx).also { it.scaleType = PreviewView.ScaleType.FILL_CENTER; preview = it } },
                modifier = Modifier.fillMaxSize()
                    .pointerInput(camera) {
                        detectTransformGestures { _, _, zoomChange, _ ->
                            val activeCamera = camera
                            val limits = activeCamera?.cameraInfo?.zoomState?.value
                            if (activeCamera != null && limits != null && zoomChange != 1f) {
                                zoom = (limits.zoomRatio * zoomChange).coerceIn(limits.minZoomRatio, limits.maxZoomRatio)
                            }
                        }
                    }
                    .pointerInput(camera) {
                        detectTapGestures(
                            onDoubleTap = { zoom = 1f },
                            onTap = { point ->
                                val view = preview
                                val activeCamera = camera
                                if (view != null && activeCamera != null) {
                                    focusPoint = point
                                    val meteringPoint = view.meteringPointFactory.createPoint(point.x, point.y)
                                    val action = FocusMeteringAction.Builder(meteringPoint)
                                        .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                        .build()
                                    activeCamera.cameraControl.startFocusAndMetering(action)
                                    status = "FOCUSING"
                                }
                            }
                        )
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
            focusPoint?.let { point ->
                Canvas(Modifier.fillMaxSize()) {
                    val radius = 27.dp.toPx()
                    drawCircle(Color.White.copy(alpha = 0.92f), radius, point, style = Stroke(2.dp.toPx()))
                    drawLine(Color.White.copy(alpha = 0.92f), Offset(point.x - radius - 7.dp.toPx(), point.y), Offset(point.x - radius + 7.dp.toPx(), point.y), 2.dp.toPx())
                    drawLine(Color.White.copy(alpha = 0.92f), Offset(point.x + radius - 7.dp.toPx(), point.y), Offset(point.x + radius + 7.dp.toPx(), point.y), 2.dp.toPx())
                    drawLine(Color.White.copy(alpha = 0.92f), Offset(point.x, point.y - radius - 7.dp.toPx()), Offset(point.x, point.y - radius + 7.dp.toPx()), 2.dp.toPx())
                    drawLine(Color.White.copy(alpha = 0.92f), Offset(point.x, point.y + radius - 7.dp.toPx()), Offset(point.x, point.y + radius + 7.dp.toPx()), 2.dp.toPx())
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
            LuoGlassPanel(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                radius = 24.dp,
                subtle = true
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CamControl(Icons.Rounded.ArrowBack, "Close") { onClose() }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("LUO CAMERA", color = CamText, fontSize = 12.sp, letterSpacing = 2.8.sp)
                        Text("CAPTURE THE MOMENT", color = CamMuted, fontSize = 8.sp, letterSpacing = 1.5.sp)
                    }
                    Surface(
                        shape = RoundedCornerShape(30.dp),
                        color = Color(0x22FFFFFF),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x44FFFFFF))
                    ) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(6.dp).background(if (recording != null) Color(0xFFFF6268) else Color(0xFF8FE2C0), CircleShape))
                            Spacer(Modifier.width(6.dp))
                            Text(if (recording != null) "REC" else "LIVE", color = CamText, fontSize = 9.sp, letterSpacing = 1.sp)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    CamControl(Icons.Rounded.GridOn, "Composition grid") { grid = !grid }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 22.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                CamControl(
                    if (mode == "VIDEO") { if (torch) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff }
                    else when (flash) { ImageCapture.FLASH_MODE_ON -> Icons.Rounded.FlashOn; ImageCapture.FLASH_MODE_OFF -> Icons.Rounded.FlashOff; else -> Icons.Rounded.FlashAuto },
                    if (mode == "VIDEO") "Video light" else "Flash mode",
                    onClick = {
                        if (mode == "VIDEO") torch = !torch
                        else flash = when (flash) { ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON; ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_OFF; else -> ImageCapture.FLASH_MODE_AUTO }
                    },
                    enabled = hasFlashUnit
                )
                if (mode == "PHOTO") {
                    CamControl(Icons.Rounded.Timer, "Capture timer") { timer = when (timer) { 0 -> 3; 3 -> 10; else -> 0 } }
                    Text(if (timer == 0) "TIMER OFF" else timer.toString() + "s TIMER", color = CamText, fontSize = 10.sp, letterSpacing = 1.sp)
                } else {
                    Text(if (recording == null) "VIDEO READY" else "● REC", color = if (recording == null) CamText else Color(0xFFFF5D62), fontSize = 10.sp, letterSpacing = 1.sp)
                }
                CamControl(if (facing == CameraSelector.LENS_FACING_BACK) Icons.Rounded.CameraFront else Icons.Rounded.CameraRear, "Switch lens") {
                    if (recording == null) {
                        facing = if (facing == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
                        zoom = 1f
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.Center) {
                Surface(
                    shape = RoundedCornerShape(30.dp),
                    color = Color(0x77080A0E),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x44FFFFFF))
                ) {
                    Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        listOf("PHOTO", "VIDEO").forEach { option ->
                            val selected = mode == option
                            Surface(
                                onClick = {
                                    if (recording == null) {
                                        countdown = 0
                                        mode = option
                                    }
                                },
                                enabled = recording == null,
                                shape = RoundedCornerShape(24.dp),
                                color = if (selected) Color(0xFFEAF2FF) else Color.Transparent
                            ) {
                                Row(
                                    Modifier.padding(horizontal = 19.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (option == "VIDEO") {
                                        Icon(Icons.Rounded.Videocam, null, tint = if (selected) CamBg else CamMuted, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(6.dp))
                                    } else {
                                        Icon(Icons.Rounded.PhotoCamera, null, tint = if (selected) CamBg else CamMuted, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(6.dp))
                                    }
                                    Text(option, color = if (selected) CamBg else CamText, fontSize = 10.sp, letterSpacing = 1.2.sp)
                                }
                            }
                        }
                    }
                }
            }
            if (mode == "PHOTO") {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.Center) {
                    FilterChip(
                        selected = privatePhotoCapture,
                        onClick = { privatePhotoCapture = !privatePhotoCapture },
                        label = { Text(if (privatePhotoCapture) "PRIVATE PHOTO · VAULT ONLY" else "PRIVATE PHOTO MODE") },
                        leadingIcon = { Icon(Icons.Rounded.Lock, null) }
                    )
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.Center) {
                    FilterChip(
                        selected = privateVideoCapture,
                        onClick = { privateVideoCapture = !privateVideoCapture },
                        label = { Text(if (privateVideoCapture) "PRIVATE VIDEO · VAULT ONLY" else "PRIVATE VIDEO MODE") },
                        leadingIcon = { Icon(Icons.Rounded.Lock, null) }
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            LuoGlassPanel(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp),
                radius = 30.dp
            ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    zoomOptions.forEach { factor ->
                        Surface(
                            modifier = Modifier.size(43.dp).clickable { zoom = factor },
                            shape = CircleShape,
                            color = if (zoom == factor) CamText else Color(0x35FFFFFF)
                        ) { Box(contentAlignment = Alignment.Center) { Text(if (factor == 1f) "1×" else factor.toString() + "×", color = if (zoom == factor) CamBg else CamText, fontSize = 12.sp) } }
                    }
                }
                val zoomMinimum = zoomState?.minZoomRatio ?: 1f
                val zoomMaximum = zoomState?.maxZoomRatio?.coerceAtLeast(zoomMinimum + 0.01f) ?: 2f
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("ZOOM", color = CamMuted, fontSize = 10.sp)
                    Slider(
                        value = zoom.coerceIn(zoomMinimum, zoomMaximum),
                        onValueChange = { zoom = it },
                        valueRange = zoomMinimum..zoomMaximum,
                        enabled = zoomState != null,
                        modifier = Modifier.weight(1f)
                    )
                    Text("%.1f×".format(zoom), color = CamText, fontSize = 11.sp)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("PRO CONTROLS", color = CamMuted, fontSize = 9.sp, letterSpacing = 1.5.sp)
                    Spacer(Modifier.weight(1f))
                    Text(if (proControls) "LESS" else "EXPOSURE & MORE", color = CamText, fontSize = 9.sp)
                    Spacer(Modifier.width(8.dp))
                    CamControl(
                        if (proControls) Icons.Rounded.ExpandLess else Icons.Rounded.Tune,
                        "Toggle advanced camera controls"
                    ) { proControls = !proControls }
                }
                if (proControls) {
                    val exposureState = camera?.cameraInfo?.exposureState
                    val supportedExposure = exposureState?.exposureCompensationRange
                    val evMinimum = supportedExposure?.lower?.toFloat() ?: 0f
                    val evMaximum = supportedExposure?.upper?.toFloat() ?: 0f
                    val sliderRange = if (evMinimum < evMaximum) evMinimum..evMaximum else -1f..1f
                    val exposureStep = exposureState?.exposureCompensationStep
                    val exposureEv = exposureStep?.let { cameraExposureIndexToEv(exposure, it.numerator, it.denominator) } ?: 0f
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("EV", color = CamMuted, fontSize = 10.sp)
                        Slider(
                            value = exposure.toFloat().coerceIn(sliderRange.start, sliderRange.endInclusive),
                            onValueChange = { exposure = it.toInt() },
                            valueRange = sliderRange,
                            enabled = supportedExposure != null && evMinimum < evMaximum,
                            modifier = Modifier.weight(1f)
                        )
                        Text("%+.1f EV".format(exposureEv), color = CamText, fontSize = 11.sp)
                    }
                }
                Text(status + " · TAP TO FOCUS", color = CamMuted, fontSize = 8.sp, letterSpacing = 1.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val thumbnailUri = lastPhotoUri
                    Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x332A2F38)).clickable(enabled = thumbnailUri != null) {
                        showPhotoReview = true
                    }, contentAlignment = Alignment.Center) {
                        if (thumbnailUri != null) {
                            AsyncImage(model = thumbnailUri, contentDescription = "Review last photo", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)))
                        } else {
                            Icon(Icons.Rounded.Photo, null, tint = CamMuted, modifier = Modifier.size(19.dp))
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Box(Modifier.size(76.dp).border(3.dp, if (recording != null) Color(0xFFFF5D62) else CamText, CircleShape).padding(6.dp).clip(CircleShape)
                        .background(if (busy) CamMuted else if (recording != null) Color(0xFFFF5D62) else CamText)
                        .clickable(enabled = permitted && (!busy || mode == "VIDEO")) {
                            if (mode == "PHOTO") {
                                if (timer == 0) takePhoto() else countdown = timer
                            } else {
                                toggleVideoRecording()
                            }
                        }, contentAlignment = Alignment.Center) {
                        if (countdown > 0) Text(countdown.toString(), color = CamBg, fontSize = 24.sp)
                        else if (mode == "VIDEO") Text(if (recording == null) "●" else "■", color = if (recording == null) Color(0xFFFF5D62) else Color.White, fontSize = 26.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    val privatePhoto = pendingPrivatePhotoFile
                    val privateVideo = pendingPrivateVideoFile
                    val savedVideo = lastVideoUri
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (privatePhoto != null) {
                            CamControl(Icons.Rounded.Lock, "Encrypt private photo in Luo Vault") {
                                runCatching { VaultIntents.openPrivateFile(context, privatePhoto) }
                                    .onSuccess {
                                        pendingPrivatePhotoFile = null
                                        status = "PRIVATE PHOTO SENT TO VAULT"
                                    }
                                    .onFailure { status = "COULD NOT OPEN VAULT · PHOTO KEPT SAFE" }
                            }
                        }
                        if (privateVideo != null) {
                            CamControl(Icons.Rounded.Lock, "Encrypt private video in Luo Vault") {
                                runCatching { VaultIntents.openPrivateFile(context, privateVideo) }
                                    .onSuccess {
                                        pendingPrivateVideoFile = null
                                        status = "PRIVATE VIDEO SENT TO VAULT"
                                    }
                                    .onFailure { status = "COULD NOT OPEN VAULT · VIDEO KEPT SAFE" }
                            }
                        } else if (savedVideo != null && privatePhoto == null) {
                            CamControl(Icons.Rounded.Lock, "Encrypt last video in Luo Vault") {
                                runCatching { VaultIntents.openUris(context, listOf(savedVideo)) }
                                    .onSuccess {
                                        status = "VIDEO SENT TO VAULT"
                                        lastVideoUri = null
                                    }
                                    .onFailure { status = "COULD NOT OPEN VAULT" }
                            }
                        }
                        if (privatePhoto == null && privateVideo == null && savedVideo == null) Spacer(Modifier.size(44.dp))
                    }
                }
            }
            }
        }
    }
    val reviewPhotoUri = lastPhotoUri
    if (showPhotoReview && reviewPhotoUri != null) {
        Dialog(onDismissRequest = { showPhotoReview = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                AsyncImage(model = reviewPhotoUri, contentDescription = "Captured photo", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                Row(
                    Modifier.align(Alignment.TopEnd).padding(20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CamControl(Icons.Rounded.Lock, "Encrypt photo in Luo Vault") {
                        VaultIntents.openUris(context, listOf(reviewPhotoUri))
                        status = "PHOTO SENT TO VAULT"
                        showPhotoReview = false
                    }
                    CamControl(Icons.Rounded.Share, "Share captured photo") {
                        runCatching {
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "image/jpeg"
                                putExtra(Intent.EXTRA_STREAM, reviewPhotoUri)
                                clipData = android.content.ClipData.newUri(context.contentResolver, "Luo photo", reviewPhotoUri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "Share photo"))
                        }.onFailure { status = "COULD NOT SHARE PHOTO" }
                    }
                    CamControl(Icons.Rounded.Close, "Close photo review") { showPhotoReview = false }
                }
            }
        }
    }

    LaunchedEffect(focusPoint) {
        if (focusPoint != null) {
            delay(1800)
            focusPoint = null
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
private fun CamControl(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(modifier = Modifier.size(42.dp).clickable(enabled = enabled, onClick = onClick), shape = CircleShape, color = Color(0x77080A0E),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x55FFFFFF))) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = description, tint = if (enabled) CamText else CamMuted.copy(alpha = 0.45f), modifier = Modifier.size(19.dp)) }
    }
}
