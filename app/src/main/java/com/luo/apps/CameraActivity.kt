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
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.extensions.ExtensionMode
import androidx.camera.extensions.ExtensionSessionConfig
import androidx.camera.extensions.ExtensionsManager
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import java.util.concurrent.TimeUnit
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import java.io.File

private val CamBg get() = LuoPalette.background
private val CamText get() = LuoPalette.text
private val CamMuted get() = LuoPalette.muted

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
            MaterialTheme(colorScheme = darkColorScheme(background = CamBg, surface = LuoPalette.surface, primary = CamText)) {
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
    var timer by remember { mutableIntStateOf(0) }
    var countdown by remember { mutableIntStateOf(0) }
    var exposure by remember { mutableIntStateOf(0) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var selectedExtensionMode by remember { mutableStateOf<Int?>(null) }
    var activeExtensionMode by remember { mutableStateOf<Int?>(null) }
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
    var showQuickControls by remember { mutableStateOf(false) }
    var selectedEmulationId by remember { mutableStateOf<String?>(null) }
    var cameraCapabilities by remember { mutableStateOf<List<CameraCapabilitySnapshot>>(emptyList()) }
    val cameraScope = rememberCoroutineScope()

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

    LaunchedEffect(permitted, facing, preview, mode, selectedExtensionMode) {
        val generation = bindGeneration.incrementAndGet()
        hasFlashUnit = false
        activeExtensionMode = null
        val view = preview
        try {
            val provider = ProcessCameraProvider.awaitInstance(context)
            if (bindGeneration.get() != generation ||
                !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return@LaunchedEffect

            if (!permitted || view == null ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                provider.unbindAll()
                camera = null
                capture = null
                videoCapture = null
                torch = false
                status = "CAMERA ACCESS REQUIRED"
                return@LaunchedEffect
            }

            val usePreview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
            val useCapture = ImageCapture.Builder()
                .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                .setJpegQuality(100)
                .setFlashMode(flash)
                .build()
            val recorder = Recorder.Builder()
                .setQualitySelector(QualitySelector.fromOrderedList(listOf(Quality.FHD, Quality.HD, Quality.SD)))
                .build()
            val useVideo = VideoCapture.withOutput(recorder)
            val selector = CameraSelector.Builder().requireLensFacing(facing).build()
            val hasRequestedCamera = provider.hasCamera(selector)
            if (!hasRequestedCamera) {
                val fallbackFacing = if (facing == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
                val fallbackSelector = CameraSelector.Builder().requireLensFacing(fallbackFacing).build()
                val hasFallbackCamera = provider.hasCamera(fallbackSelector)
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
                return@LaunchedEffect
            }

            provider.unbindAll()
            // OEM processing is enabled only when the exact use-case combination is supported.
            val requestedExtension = selectedExtensionMode.takeIf { mode == "PHOTO" }
            val manager = if (requestedExtension != null) {
                try {
                    ExtensionsManager.getInstance(context, provider)
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            } else null
            val extensionConfig = try {
                if (requestedExtension != null && manager != null &&
                    manager.isExtensionAvailable(selector, requestedExtension)) {
                    ExtensionSessionConfig(requestedExtension, manager, usePreview, useCapture, useVideo)
                        .takeIf { config -> provider.getCameraInfo(selector, config).isSessionConfigSupported(config) }
                } else null
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            val boundCamera = if (extensionConfig != null) {
                try {
                    provider.bindToLifecycle(owner, selector, extensionConfig)
                } catch (_: Exception) {
                    provider.unbindAll()
                    provider.bindToLifecycle(owner, selector, usePreview, useCapture, useVideo)
                }
            } else {
                provider.bindToLifecycle(owner, selector, usePreview, useCapture, useVideo)
            }
            activeExtensionMode = if (extensionConfig != null) requestedExtension else null
            camera = boundCamera
            cameraCapabilities = emptyList()
            val selectedCameraId = runCatching {
                Camera2CameraInfo.from(boundCamera.cameraInfo).cameraId
            }.getOrNull()
            if (selectedCameraId != null) {
                cameraScope.launch {
                    val snapshot = withContext(Dispatchers.IO) {
                        CameraCapabilityInspector.inspectCamera(context, selectedCameraId)
                    }
                    if (bindGeneration.get() == generation &&
                        owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        cameraCapabilities = snapshot?.let(::listOf).orEmpty()
                    }
                }
            }
            capture = useCapture
            videoCapture = useVideo
            hasFlashUnit = boundCamera.cameraInfo.hasFlashUnit()
            boundCamera.cameraControl.enableTorch(mode == "VIDEO" && torch)
            boundCamera.cameraControl.setZoomRatio(zoom)
            val range = boundCamera.cameraInfo.exposureState.exposureCompensationRange
            if (range != null) boundCamera.cameraControl.setExposureCompensationIndex(exposure.coerceIn(range.lower, range.upper))
            status = if (requestedExtension != null && extensionConfig == null) "MODE UNAVAILABLE · STANDARD CAMERA ACTIVE" else "READY"
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            status = "CAMERA UNAVAILABLE"
        }
    }
    LaunchedEffect(permitted, facing) {
        cameraCapabilities = emptyList()
    }

    LaunchedEffect(flash) { capture?.flashMode = flash }
    val exposureRange = camera?.cameraInfo?.exposureState?.exposureCompensationRange ?: android.util.Range(0, 0)
    val exposureStepEv = camera?.cameraInfo?.exposureState?.exposureCompensationStep?.toFloat() ?: 0f
    val exposureSliderRange = if (exposureRange.lower < exposureRange.upper) {
        exposureRange.lower.toFloat()..exposureRange.upper.toFloat()
    } else {
        -1f..1f
    }
    val exposureEvLabel = cameraExposureEvLabel(exposure, exposureStepEv)
    LaunchedEffect(camera, exposureRange) {
        exposure = exposure.coerceIn(exposureRange.lower, exposureRange.upper)
    }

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
                            val selectedProfile = selectedEmulationId?.let(CameraEmulationCatalog::find)
                            if (selectedProfile != null) {
                                cameraScope.launch {
                                    val applied = runCatching { applyCameraEmulation(context, Uri.fromFile(privateFile), selectedProfile) }.getOrDefault(false)
                                    if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                                        val opened = runCatching { VaultIntents.openPrivateFile(context, privateFile) }.isSuccess
                                        status = if (opened && applied) selectedProfile.cameraName.uppercase(java.util.Locale.US) + " · VAULT"
                                            else if (opened) "PRIVATE PHOTO · ORIGINAL KEPT"
                                            else "PRIVATE PHOTO READY · TAP LOCK TO SECURE"
                                        if (!opened) pendingPrivatePhotoFile = privateFile
                                    } else {
                                        pendingPrivatePhotoFile = privateFile
                                        status = "PRIVATE PHOTO READY · TAP LOCK TO SECURE"
                                    }
                                    busy = false
                                }
                                return@execute
                            }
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
                    val selectedProfile = selectedEmulationId?.let(CameraEmulationCatalog::find)
                    if (savedUri != null && selectedProfile != null) {
                        cameraScope.launch {
                            val applied = runCatching { applyCameraEmulation(context, savedUri, selectedProfile) }.getOrDefault(false)
                            val published = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                                runCatching {
                                    context.contentResolver.update(savedUri, ContentValues().apply {
                                        put(MediaStore.Images.Media.IS_PENDING, 0)
                                    }, null, null) > 0
                                }.getOrDefault(false)
                            if (!published) {
                                runCatching { context.contentResolver.delete(savedUri, null, null) }
                                status = "PHOTO SAVE FAILED · TRY AGAIN"
                            } else {
                                lastPhotoUri = savedUri
                                status = if (applied) selectedProfile.cameraName.uppercase(java.util.Locale.US) + " · SAVED"
                                    else "ORIGINAL PHOTO SAVED · EMULATION SKIPPED"
                            }
                            busy = false
                        }
                        return
                    }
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
                    .luoMotionGestures(
                        onSwipe = { direction ->
                            when (direction) {
                                LuoMotionSwipe.UP -> showQuickControls = true
                                LuoMotionSwipe.DOWN -> showQuickControls = false
                                LuoMotionSwipe.LEFT -> {
                                    if (recording == null && facing != CameraSelector.LENS_FACING_FRONT) {
                                        facing = CameraSelector.LENS_FACING_FRONT
                                        zoom = 1f
                                        status = "SWITCHING TO FRONT CAMERA"
                                    }
                                }
                                LuoMotionSwipe.RIGHT -> {
                                    if (recording == null && facing != CameraSelector.LENS_FACING_BACK) {
                                        facing = CameraSelector.LENS_FACING_BACK
                                        zoom = 1f
                                        status = "SWITCHING TO REAR CAMERA"
                                    }
                                }
                            }
                        },
                        onLongPress = { if (recording == null) showQuickControls = true },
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
                        },
                        onDoubleTap = { zoom = 1f },
                        onPinch = { zoomChange ->
                            val activeCamera = camera
                            val limits = activeCamera?.cameraInfo?.zoomState?.value
                            if (activeCamera != null && limits != null) {
                                zoom = nextCameraZoom(zoom, zoomChange, limits.minZoomRatio, limits.maxZoomRatio)
                            }
                        },
                        onCircularGesture = { direction ->
                            val limits = camera?.cameraInfo?.zoomState?.value
                            if (limits != null) {
                                val factor = if (direction == LuoMotionCircle.CLOCKWISE) 1.2f else (1f / 1.2f)
                                zoom = nextCameraZoom(zoom, factor, limits.minZoomRatio, limits.maxZoomRatio)
                            }
                        }
                    )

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
            Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                CamControl(Icons.Rounded.Close, "Close camera", onClick = onClose)
                Spacer(Modifier.weight(1f))
                Surface(shape = RoundedCornerShape(30.dp), color = LuoThemeColor(Color(0x66080A0E)), border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0x33FFFFFF)))) {
                    Row(Modifier.padding(horizontal = 11.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(6.dp).background(if (recording != null) LuoThemeColor(Color(0xFFFF6268)) else LuoThemeColor(Color(0xFF8FE2C0)), CircleShape))
                        Spacer(Modifier.width(7.dp))
                        Text(if (recording != null) "REC" else "LIVE", color = CamText, fontSize = 9.sp, letterSpacing = 1.1.sp)
                    }
                }
                Spacer(Modifier.width(8.dp))
                CamControl(Icons.Rounded.Tune, "More camera controls", onClick = { showQuickControls = true })
            }
            Spacer(Modifier.weight(1f))
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Spacer(Modifier.height(14.dp))
                LuoGlassPanel(modifier = Modifier.fillMaxWidth(), radius = 28.dp, subtle = true) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                        val thumbnailUri = lastPhotoUri
                        Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(LuoThemeColor(Color(0x332A2F38))).clickable(enabled = thumbnailUri != null) { showPhotoReview = true }, contentAlignment = Alignment.Center) {
                            if (thumbnailUri != null) AsyncImage(model = thumbnailUri, contentDescription = "Review last photo", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            else Icon(Icons.Rounded.PhotoLibrary, null, tint = CamMuted, modifier = Modifier.size(22.dp))
                        }
                        Spacer(Modifier.weight(1f))
                        Box(Modifier.size(78.dp).border(3.dp, if (recording != null) LuoThemeColor(Color(0xFFFF5D62)) else CamText, CircleShape).padding(6.dp).clip(CircleShape)
                            .background(if (busy) CamMuted else if (recording != null) LuoThemeColor(Color(0xFFFF5D62)) else CamText)
                            .clickable(enabled = permitted && (!busy || mode == "VIDEO")) {
                                if (mode == "PHOTO") { if (timer == 0) takePhoto() else countdown = timer } else toggleVideoRecording()
                            }, contentAlignment = Alignment.Center) {
                            if (countdown > 0) Text(countdown.toString(), color = CamBg, fontSize = 24.sp)
                            else if (mode == "VIDEO") Text(if (recording == null) "●" else "■", color = if (recording == null) LuoThemeColor(Color(0xFFFF5D62)) else Color.White, fontSize = 25.sp)
                        }
                        Spacer(Modifier.weight(1f))
                        Spacer(Modifier.width(48.dp))
                    }
                    Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        listOf("PHOTO", "VIDEO").forEach { option ->
                            val selected = mode == option
                            Surface(onClick = { if (recording == null) { countdown = 0; mode = option } }, enabled = recording == null,
                                shape = RoundedCornerShape(24.dp), color = if (selected) LuoThemeColor(Color(0xFFE9EDF4)) else Color.Transparent) {
                                Text(option, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = if (selected) CamBg else CamText, fontSize = 10.sp, letterSpacing = 1.3.sp)
                            }
                        }
                    }
                }
                val activeModeLabel = when (activeExtensionMode) { ExtensionMode.AUTO -> "AUTO"; ExtensionMode.HDR -> "HDR"; ExtensionMode.NIGHT -> "NIGHT"; ExtensionMode.BOKEH -> "BOKEH"; else -> null }
                Text((activeModeLabel?.let { "$it · " } ?: "") + status + " · SWIPE UP OR HOLD FOR CONTROLS · PINCH TO ZOOM · CIRCLE TO FINE-TUNE", color = CamMuted, fontSize = 8.sp, letterSpacing = 0.8.sp, modifier = Modifier.padding(top = 9.dp))
            }
        }
        if (showQuickControls) {
            Dialog(onDismissRequest = { showQuickControls = false }) {
                Surface(shape = RoundedCornerShape(28.dp), color = LuoThemeColor(Color(0xFF151A21)), border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0x33FFFFFF)))) {
                    Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("CAMERA CONTROLS", color = CamText, fontSize = 12.sp, letterSpacing = 1.6.sp, modifier = Modifier.weight(1f))
                            CamControl(Icons.Rounded.Close, "Close controls", onClick = { showQuickControls = false })
                        }
                        val activeCapability = cameraCapabilities.firstOrNull()
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = LuoThemeColor(Color(0xFF202833)),
                            border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0x22FFFFFF)))
                        ) {
                            Column(Modifier.fillMaxWidth().padding(13.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(
                                    activeCapability?.qualityTier?.name?.replace("_", " ") ?: "CAMERA CAPABILITIES",
                                    color = LuoThemeColor(Color(0xFF9CCFEA)),
                                    fontSize = 10.sp,
                                    letterSpacing = 1.1.sp
                                )
                                Text(
                                    activeCapability?.let {
                                        val sensor = if (it.sensorMegapixels > 0f) "Sensor ${String.format(java.util.Locale.US, "%.1f", it.sensorMegapixels)} MP" else "Sensor data unavailable"
                                        val jpeg = it.maxJpegSize?.let { size -> "JPEG ${size.width}×${size.height}" } ?: "JPEG size unavailable"
                                        "$sensor · $jpeg · up to ${String.format(java.util.Locale.US, "%.1f", it.maxDigitalZoom)}×"
                                    } ?: "Hardware information unavailable",
                                    color = CamText,
                                    fontSize = 12.sp
                                )
                                val features = activeCapability?.let {
                                    buildList {
                                        if (it.supportsRaw) add("RAW-capable")
                                        if (it.supportsManualSensor) add("Manual sensor")
                                        if (it.supportsOpticalStabilization) add("OIS")
                                        if (it.supportsVideoStabilization) add("Video stabilization")
                                        if (it.hasFlash) add("Flash")
                                    }.joinToString(" · ")
                                }.orEmpty()
                                Text(
                                    features.ifBlank { "Standard processing · hardware features vary by device" },
                                    color = CamMuted,
                                    fontSize = 10.sp
                                )
                            }
                        }
                        Text("LENS CHARACTER", color = CamMuted, fontSize = 9.sp, letterSpacing = 1.2.sp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                            item(key = "camera-original") {
                                CameraProfileChip(null, "Original", selectedEmulationId == null) { selectedEmulationId = null }
                            }
                            items(CameraEmulationCatalog.profiles, key = { it.id }) { profile ->
                                CameraProfileChip(profile, profile.cameraName, selectedEmulationId == profile.id) {
                                    selectedEmulationId = profile.id
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            CamControl(
                                if (mode == "VIDEO") { if (torch) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff }
                                else when (flash) {
                                    ImageCapture.FLASH_MODE_ON -> Icons.Rounded.FlashOn
                                    ImageCapture.FLASH_MODE_OFF -> Icons.Rounded.FlashOff
                                    else -> Icons.Rounded.FlashAuto
                                },
                                "Flash"
                            ) {
                                if (mode == "VIDEO") torch = !torch
                                else flash = when (flash) {
                                    ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                                    ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_OFF
                                    else -> ImageCapture.FLASH_MODE_AUTO
                                }
                            }
                            Text(if (mode == "VIDEO") if (torch) "Torch on" else "Torch off" else when (flash) {
                                ImageCapture.FLASH_MODE_ON -> "Flash on"
                                ImageCapture.FLASH_MODE_OFF -> "Flash off"
                                else -> "Flash auto"
                            }, color = CamMuted, modifier = Modifier.weight(1f))
                            CamControl(
                                if (facing == CameraSelector.LENS_FACING_BACK) Icons.Rounded.CameraFront else Icons.Rounded.CameraRear,
                                "Switch camera",
                                enabled = recording == null
                            ) {
                                if (recording == null) {
                                    facing = if (facing == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK
                                    zoom = 1f
                                }
                            }
                            Text("Lens", color = CamMuted)
                        }
                        Text("ZOOM", color = CamMuted, fontSize = 9.sp, letterSpacing = 1.2.sp)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(zoomOptions, key = { it }) { factor ->
                                val selected = kotlin.math.abs(zoom - factor) < 0.08f
                                Surface(
                                    modifier = Modifier.size(44.dp).clickable {
                                        val limits = camera?.cameraInfo?.zoomState?.value
                                        zoom = if (limits != null) factor.coerceIn(limits.minZoomRatio, limits.maxZoomRatio) else factor
                                    },
                                    shape = CircleShape,
                                    color = if (selected) LuoThemeColor(Color(0xFFE9EDF4)) else LuoThemeColor(Color(0xFF202833)),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0x33FFFFFF)))
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(if (factor == 1f) "1×" else factor.toString() + "×", color = if (selected) CamBg else CamText, fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                        if (mode == "PHOTO") {
                            Text("PHOTO LOOKS", color = CamMuted, fontSize = 9.sp, letterSpacing = 1.2.sp)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                items(listOf("OFF" to null, "AUTO" to ExtensionMode.AUTO, "HDR" to ExtensionMode.HDR, "NIGHT" to ExtensionMode.NIGHT, "BOKEH" to ExtensionMode.BOKEH), key = { it.first }) { option ->
                                    val selected = selectedExtensionMode == option.second
                                    FilterChip(
                                        selected = selected,
                                        onClick = { if (recording == null) selectedExtensionMode = option.second },
                                        enabled = recording == null,
                                        label = { Text(option.first) }
                                    )
                                }
                            }
                        }
                        TextButton(
                            onClick = {
                                showQuickControls = false
                                if (recording == null) context.startActivity(Intent(context, LuoScannerActivity::class.java))
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.DocumentScanner, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Open Luo Scanner · PDF & OCR")
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Timer", color = CamMuted, modifier = Modifier.weight(1f))
                            listOf(0, 3, 10).forEach { seconds ->
                                FilterChip(selected = timer == seconds, onClick = { timer = seconds }, label = { Text(if (seconds == 0) "Off" else "${seconds}s") })
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Private capture", color = CamMuted, modifier = Modifier.weight(1f))
                            Switch(checked = if (mode == "PHOTO") privatePhotoCapture else privateVideoCapture, onCheckedChange = { if (mode == "PHOTO") privatePhotoCapture = it else privateVideoCapture = it })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Composition grid", color = CamMuted, modifier = Modifier.weight(1f))
                            Switch(checked = grid, onCheckedChange = { grid = it })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Exposure", color = CamMuted)
                            Slider(
                                value = exposure.coerceIn(exposureRange.lower, exposureRange.upper).toFloat(),
                                onValueChange = { exposure = it.toInt().coerceIn(exposureRange.lower, exposureRange.upper) },
                                valueRange = exposureSliderRange,
                                enabled = exposureRange.lower < exposureRange.upper && exposureStepEv > 0f,
                                modifier = Modifier.weight(1f)
                            )
                            Text(exposureEvLabel, color = CamText)
                        }
                        Text("Zoom also works with a two-finger pinch. Double-tap the view to reset it.", color = CamMuted, fontSize = 11.sp)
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
                        if (LuoShare.shareUris(context, listOf(reviewPhotoUri), "image/jpeg", "Share photo")) {
                            status = "SHARE READY"
                        } else status = "COULD NOT SHARE PHOTO"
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


internal fun cameraExposureEvLabel(index: Int, stepEv: Float): String {
    if (!stepEv.isFinite() || stepEv <= 0f) return "0.0 EV"
    val value = index * stepEv
    if (!value.isFinite()) return "0.0 EV"
    if (kotlin.math.abs(value) < 0.0001f) return "0.0 EV"
    return String.format(java.util.Locale.US, "%+.1f EV", value)
}

internal fun nextCameraZoom(currentZoom: Float, zoomChange: Float, minZoom: Float, maxZoom: Float): Float {
    val current = currentZoom.takeIf { it.isFinite() } ?: 1f
    if (!zoomChange.isFinite() || !minZoom.isFinite() || !maxZoom.isFinite() || minZoom > maxZoom) return current
    return (current * zoomChange).coerceIn(minZoom, maxZoom)
}

@Composable
private fun CameraProfileChip(
    profile: CameraEmulationProfile?,
    name: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val iconSize by animateDpAsState(
        targetValue = if (selected) 58.dp else 48.dp,
        animationSpec = spring(dampingRatio = 0.62f, stiffness = 420f),
        label = "camera-profile-selection"
    )
    Column(
        modifier = Modifier.width(72.dp).animateContentSize().clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Surface(
            modifier = Modifier.size(iconSize),
            shape = CircleShape,
            color = if (selected) LuoThemeColor(Color(0xFFE9EDF4)) else LuoThemeColor(Color(0x77080A0E)),
            border = androidx.compose.foundation.BorderStroke(
                if (selected) 2.dp else 1.dp,
                if (selected) LuoThemeColor(Color(0xFF8FD7FF)) else LuoThemeColor(Color(0x55FFFFFF))
            )
        ) {
            Box(contentAlignment = Alignment.Center) {
                CameraModelGlyph(profile, if (selected) CamBg else CamText)
            }
        }
        Text(name, color = if (selected) CamText else CamMuted, fontSize = 9.sp,
            maxLines = 2, lineHeight = 10.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

@Composable
private fun CameraModelGlyph(profile: CameraEmulationProfile?, color: Color) {
    Canvas(Modifier.size(34.dp)) {
        val w = size.width
        val h = size.height
        val stroke = 1.8.dp.toPx()
        val bodyTop = h * 0.34f
        val bodyBottom = h * 0.76f
        val bodyLeft = w * 0.12f
        val bodyRight = w * 0.88f
        val lensX = w * 0.55f
        val lensY = (bodyTop + bodyBottom) / 2f
        val radius = h * 0.17f
        val id = profile?.id.orEmpty()
        when {
            id.contains("rolleiflex") || id.contains("yashica") -> {
                drawRoundRect(color, Offset(w * .27f, h * .10f), androidx.compose.ui.geometry.Size(w * .46f, h * .78f), androidx.compose.ui.geometry.CornerRadius(w * .07f), style = Stroke(stroke))
                drawCircle(color, radius * .72f, Offset(w * .50f, h * .34f), style = Stroke(stroke))
                drawCircle(color, radius * .72f, Offset(w * .50f, h * .68f), style = Stroke(stroke))
            }
            id.contains("polaroid") -> {
                drawRoundRect(color, Offset(w * .10f, h * .27f), androidx.compose.ui.geometry.Size(w * .80f, h * .58f), androidx.compose.ui.geometry.CornerRadius(w * .06f), style = Stroke(stroke))
                drawRoundRect(color, Offset(w * .34f, h * .10f), androidx.compose.ui.geometry.Size(w * .32f, h * .18f), androidx.compose.ui.geometry.CornerRadius(w * .03f))
                drawCircle(color, radius * .82f, Offset(w * .54f, h * .55f), style = Stroke(stroke))
            }
            id.contains("brownie") || id.contains("instamatic") || id.contains("holga") -> {
                drawRoundRect(color, Offset(w * .18f, h * .12f), androidx.compose.ui.geometry.Size(w * .64f, h * .76f), androidx.compose.ui.geometry.CornerRadius(w * .10f), style = Stroke(stroke))
                drawCircle(color, radius * 1.12f, Offset(w * .50f, h * .52f), style = Stroke(stroke))
                drawCircle(color, stroke * .75f, Offset(w * .50f, h * .52f))
            }
            id.contains("leica") || id.contains("canonet") || id.contains("trip-35") || id.contains("contax") -> {
                drawRoundRect(color, Offset(bodyLeft, bodyTop), androidx.compose.ui.geometry.Size(bodyRight - bodyLeft, bodyBottom - bodyTop), androidx.compose.ui.geometry.CornerRadius(w * .08f), style = Stroke(stroke))
                drawRoundRect(color, Offset(w * .23f, h * .20f), androidx.compose.ui.geometry.Size(w * .30f, h * .12f), androidx.compose.ui.geometry.CornerRadius(w * .025f), style = Stroke(stroke))
                drawCircle(color, radius, Offset(lensX, lensY), style = Stroke(stroke))
                drawCircle(color, stroke * .65f, Offset(w * .25f, lensY))
            }
            else -> {
                drawRoundRect(color, Offset(bodyLeft, bodyTop), androidx.compose.ui.geometry.Size(bodyRight - bodyLeft, bodyBottom - bodyTop), androidx.compose.ui.geometry.CornerRadius(w * .06f), style = Stroke(stroke))
                drawRoundRect(color, Offset(w * .34f, h * .14f), androidx.compose.ui.geometry.Size(w * .34f, h * .20f), androidx.compose.ui.geometry.CornerRadius(w * .04f), style = Stroke(stroke))
                drawCircle(color, radius * 1.08f, Offset(lensX, lensY), style = Stroke(stroke))
                drawCircle(color, radius * .56f, Offset(lensX, lensY), style = Stroke(stroke))
            }
        }
        if (profile == null) drawCircle(color, w * .12f, Offset(w * .5f, h * .5f), style = Stroke(stroke))
    }
}

@Composable
private fun CamControl(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(modifier = Modifier.size(42.dp).clickable(enabled = enabled, onClick = onClick), shape = CircleShape, color = LuoThemeColor(Color(0x77080A0E)),
        border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0x55FFFFFF)))) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = description, tint = if (enabled) CamText else CamMuted.copy(alpha = 0.45f), modifier = Modifier.size(19.dp)) }
    }
}
