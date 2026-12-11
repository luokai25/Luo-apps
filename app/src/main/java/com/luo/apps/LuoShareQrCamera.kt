package com.luo.apps

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.net.InetAddress
import java.util.concurrent.Executors

private val QrText = androidx.compose.ui.graphics.Color(0xFFF2F6FC)
private val QrMuted = androidx.compose.ui.graphics.Color(0xFFA8B6C8)
private val QrBlue = androidx.compose.ui.graphics.Color(0xFF83B8FF)
private val QrInk = androidx.compose.ui.graphics.Color(0xFF080B12)
private val QrPanel = androidx.compose.ui.graphics.Color(0xFF151C28)

@Composable
internal fun LuoShareQrCamera(onClose: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var scanAttempt by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<String?>(null) }
    var isValid by remember { mutableStateOf(false) }
    val latestClose by rememberUpdatedState(onClose)
    val permissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
        if (!granted) result = "Camera permission was not granted. You can enable it in Android settings."
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        androidx.compose.foundation.layout.Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Scan a Luo invitation", color = QrText)
                Text("Only short-lived, private-network invitations are accepted.", color = QrMuted)
            }
            IconButton(onClick = latestClose) {
                Icon(Icons.Rounded.Close, contentDescription = "Close scanner", tint = QrMuted)
            }
        }

        if (!hasPermission) {
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                    .background(QrPanel).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Rounded.CameraAlt, contentDescription = null, tint = QrBlue)
                Text("Camera access is needed to scan a QR code.", color = QrText)
                Button(onClick = { permissionRequest.launch(Manifest.permission.CAMERA) }) {
                    Text("Allow camera")
                }
            }
        } else if (result == null) {
            val controller = remember(context) {
                LifecycleCameraController(context).apply {
                    cameraSelector = androidx.camera.core.CameraSelector.DEFAULT_BACK_CAMERA
                    setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
                }
            }
            val analyzer = remember(scanAttempt) {
                LuoShareQrAnalyzer { payload ->
                    Handler(Looper.getMainLooper()).post {
                        if (result == null) {
                            val validation = runCatching {
                                LuoShareInvitation.decode(
                                    payload,
                                    System.currentTimeMillis() / 1000L
                                ) { address -> isOnActiveWifiSubnet(context, address) }
                            }
                            val invitation = validation.getOrNull()
                            if (invitation != null) {
                                isValid = true
                                result = "Invitation structure and expiry verified. ${invitation.endpoints.size} local endpoint(s) found. Connection has not started."
                            } else {
                                isValid = false
                                result = validation.exceptionOrNull()?.message?.take(140)
                                    ?: "This QR code is not a valid Luo Share invitation."
                            }
                        }
                    }
                }
            }
            DisposableEffect(controller, lifecycleOwner, analyzer) {
                val executor = Executors.newSingleThreadExecutor()
                controller.setImageAnalysisAnalyzer(executor, analyzer)
                controller.bindToLifecycle(lifecycleOwner)
                onDispose {
                    controller.clearImageAnalysisAnalyzer()
                    controller.unbind()
                    executor.shutdown()
                }
            }
            Box(
                modifier = Modifier.fillMaxWidth().height(340.dp)
                    .clip(RoundedCornerShape(22.dp)).background(QrPanel)
            ) {
                AndroidView(
                    factory = { viewContext ->
                        PreviewView(viewContext).apply {
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                            this.controller = controller
                        }
                    },
                    modifier = Modifier.matchParentSize()
                )
                Surface(
                    modifier = Modifier.align(Alignment.Center).padding(36.dp),
                    color = androidx.compose.ui.graphics.Color.Transparent,
                    shape = RoundedCornerShape(18.dp),
                    border = androidx.compose.foundation.BorderStroke(2.dp, QrBlue.copy(alpha = 0.9f))
                ) {
                    Box(modifier = Modifier.padding(54.dp)) {
                        Icon(Icons.Rounded.QrCodeScanner, contentDescription = "QR scan area", tint = QrBlue)
                    }
                }
                Text(
                    "Align the QR inside the frame",
                    modifier = Modifier.align(Alignment.BottomCenter).padding(14.dp),
                    color = QrText
                )
            }
            Text("The invitation is checked locally. No file transfer begins from scanning alone.", color = QrMuted)
        } else {
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                    .background(QrPanel).padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(if (isValid) "Invitation checked" else "QR not accepted", color = if (isValid) QrBlue else QrText)
                Text(result.orEmpty(), color = QrMuted)
                Button(
                    onClick = { result = null; isValid = false; scanAttempt++ },
                    colors = ButtonDefaults.buttonColors(containerColor = QrBlue, contentColor = QrInk)
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null)
                    Text("Scan again", modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

private fun isOnActiveWifiSubnet(context: Context, address: InetAddress): Boolean {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
    val network = manager.activeNetwork ?: return false
    val capabilities = manager.getNetworkCapabilities(network) ?: return false
    if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
        !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
    ) return false
    val properties = manager.getLinkProperties(network) ?: return false
    val target = address.address
    return properties.linkAddresses.any { link ->
        val local = link.address.address
        if (local.size != target.size) return@any false
        val prefix = link.prefixLength
        if (prefix !in 0..(target.size * 8)) return@any false
        val fullBytes = prefix / 8
        val remainingBits = prefix % 8
        for (index in 0 until fullBytes) {
            if (local[index] != target[index]) return@any false
        }
        if (remainingBits > 0) {
            val mask = (0xFF shl (8 - remainingBits)) and 0xFF
            if ((local[fullBytes].toInt() and 0xFF and mask) !=
                (target[fullBytes].toInt() and 0xFF and mask)
            ) return@any false
        }
        true
    }
}
