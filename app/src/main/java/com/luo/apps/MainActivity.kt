package com.luo.apps

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val Ink = Color(0xFF08090C)
private val Silver = Color(0xFFE8EDF5)
private val Glass = Color(0x24FFFFFF)
private val Line = Color(0x38FFFFFF)

private enum class LuoApp(val title: String, val icon: ImageVector) {
    Gallery("Luo Gallery", Icons.Rounded.PhotoLibrary),
    Editor("Luo Editor", Icons.Rounded.AutoFixHigh),
    Camera("Luo Camera", Icons.Rounded.CameraAlt),
    Music("Luo Music", Icons.Rounded.GraphicEq),
    Settings("Luo Settings", Icons.Rounded.Tune)
}

class MainActivity : ComponentActivity() {
    private var selectedMedia by mutableStateOf<Uri?>(null)

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            selectedMedia = uri
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            editorLauncher.launch(Intent(this, EditorActivity::class.java).apply {
                data = uri
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        }
    }

    private val galleryLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.data?.let { chosen ->
            selectedMedia = chosen
            runCatching { contentResolver.takePersistableUriPermission(chosen, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }

    private val editorLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        result.data?.data?.let { edited -> selectedMedia = edited }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            LuoTheme {
                LuoHome(onOpen = ::openApp)
            }
        }
    }

    private fun openApp(app: LuoApp) {
        when (app) {
            LuoApp.Gallery -> galleryLauncher.launch(Intent(this, GalleryActivity::class.java))
            LuoApp.Editor -> {
                val media = selectedMedia
                if (media == null || contentResolver.getType(media)?.startsWith("image/") != true) {
                    picker.launch(arrayOf("image/*"))
                } else {
                    editorLauncher.launch(Intent(this, EditorActivity::class.java).apply {
                        data = media
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    })
                }
            }
            LuoApp.Camera -> startActivity(Intent(this, CameraActivity::class.java))
            LuoApp.Music -> startActivity(Intent(this, MusicActivity::class.java))
            LuoApp.Settings -> startActivity(Intent(this, SettingsActivity::class.java))
        }
    }
}

@Composable
private fun LuoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Ink,
            surface = Color(0xFF171A20),
            primary = Silver,
            onBackground = Silver,
            onSurface = Silver
        ),
        content = content
    )
}

@Composable
private fun LuoHome(onOpen: (LuoApp) -> Unit) {
    val intro = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        intro.animateTo(1f, tween(1100, easing = FastOutSlowInEasing))
    }

    Box(
        Modifier.fillMaxSize().background(
            Brush.linearGradient(listOf(Color(0xFF202630), Ink, Color(0xFF0B0D11)))
        ),
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier.size(300.dp).blur(90.dp)
                .background(Color(0x227F91A8), CircleShape)
        )
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(30.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                LuoApp.entries.take(3).forEach { app ->
                    Box(Modifier.scale(0.82f + intro.value * 0.18f)) {
                        AppOrb(app, 78.dp) { onOpen(app) }
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(0.70f),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                LuoApp.entries.drop(3).forEach { app ->
                    Box(Modifier.scale(0.82f + intro.value * 0.18f)) {
                        AppOrb(app, 78.dp) { onOpen(app) }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppOrb(app: LuoApp, size: Dp, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.size(size).clickable(onClick = onClick),
        shape = CircleShape,
        color = Color(0x2EFFFFFF),
        border = BorderStroke(1.dp, Color(0x66FFFFFF)),
        shadowElevation = 18.dp
    ) {
        Box(
            Modifier.background(Brush.linearGradient(listOf(Color(0x55FFFFFF), Color(0x08000000)))),
            contentAlignment = Alignment.Center
        ) {
            Icon(app.icon, contentDescription = app.title, tint = Silver, modifier = Modifier.size(size * 0.37f))
        }
    }
}
