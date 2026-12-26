package com.luo.apps

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush as UiBrush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val StudioBg get() = LuoPalette.background
private val StudioPanel get() = LuoPalette.surface
private val StudioSilver get() = LuoPalette.text
private val StudioMuted get() = LuoPalette.muted

class LuoPaintStudioActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = StudioBg, surface = StudioPanel, primary = StudioSilver)) {
                val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) openEditor(uri, false)
                }
                val projectPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) openEditor(uri, true)
                }
                LuoGlassBackdrop { PaintStudioHome(
                    onNewCanvas = { openEditor(null, false) },
                    onPhoto = { photoPicker.launch(arrayOf("image/*")) },
                    onProject = { projectPicker.launch(arrayOf("application/vnd.luo.paint+json", "application/json", "application/octet-stream")) }
                ) }
            }
        }
    }

    private fun openEditor(uri: Uri?, isProject: Boolean) {
        val intent = Intent(this, LuoPaintActivity::class.java)
        if (uri != null) {
            if (isProject) intent.putExtra(LuoPaintActivity.EXTRA_PROJECT_URI, uri.toString()) else intent.data = uri
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
        startActivity(intent)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PaintStudioHome(onNewCanvas: () -> Unit, onPhoto: () -> Unit, onProject: () -> Unit) {
    Scaffold(containerColor = Color.Transparent, topBar = {
        TopAppBar(title = { Column { Text("Luo Paint", color = StudioSilver); Text("Creative studio", color = StudioMuted, fontSize = 11.sp) } }, colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent))
    }) { padding ->
        Column(
            Modifier.fillMaxSize().background(Color.Transparent)
                .padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Surface(Modifier.fillMaxWidth().shadow(22.dp, RoundedCornerShape(28.dp)), shape = RoundedCornerShape(28.dp),
                color = LuoThemeColor(Color(0xB8222429)), border = BorderStroke(1.dp, LuoThemeColor(Color(0x33E8EDF5)))) {
                Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("YOUR CREATIVE SPACE", color = LuoThemeColor(Color(0xFFC4C7CD)), fontSize = 10.sp, letterSpacing = 2.sp)
                    Text("Turn ideas into art.", color = StudioSilver, fontSize = 29.sp)
                    Text("Draw from a blank canvas, transform a photo into a painting, or continue a saved Luo Paint project.", color = StudioMuted, fontSize = 13.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.AutoFixHigh, null, tint = StudioSilver)
                        Text("Local photo-to-painting tools", color = StudioSilver, fontSize = 12.sp)
                    }
                }
            }
            Text("START CREATING", color = StudioMuted, fontSize = 10.sp, letterSpacing = 2.sp)
            StudioActionCard(Icons.Rounded.Brush, "New canvas", "Open the full drawing workspace with layers, brushes and color tools.", onNewCanvas)
            StudioActionCard(Icons.Rounded.Image, "Photo to painting", "Explore eight finishes: Oil, Watercolor, Sketch, Illustration, Anime, Pastel, Charcoal and Pixel Art.", onPhoto)
            StudioActionCard(Icons.Rounded.FolderOpen, "Open a project", "Continue an editable .luopaint project, including its embedded artwork layer.", onProject)
            Text("Your source photo is preserved. Conversion runs on this device; exported artwork stays under your control.", color = StudioMuted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun StudioActionCard(icon: ImageVector, title: String, description: String, onClick: () -> Unit) {
    Surface(
        Modifier.fillMaxWidth().shadow(14.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp)).clickable(onClick = onClick),
        color = LuoThemeColor(Color(0xB81A1B1F)), shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, LuoThemeColor(Color(0x22E8EDF5)))
    ) {
        Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(UiBrush.linearGradient(listOf(LuoThemeColor(Color(0xFF55585F)), LuoThemeColor(Color(0xFF202124))))), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = StudioSilver, modifier = Modifier.size(25.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = StudioSilver, fontSize = 16.sp)
                Text(description, color = StudioMuted, fontSize = 12.sp)
            }
            Text("›", color = StudioSilver, fontSize = 26.sp)
        }
    }
}
