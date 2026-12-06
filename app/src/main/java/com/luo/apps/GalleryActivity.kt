package com.luo.apps

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.widget.MediaController
import android.widget.VideoView
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val GalleryBg = Color(0xFF090B10)
private val GallerySilver = Color(0xFFE9EDF4)
private val GalleryMuted = Color(0xFFA3ADBA)

private data class GalleryEntry(val uri: Uri, val name: String, val video: Boolean, val date: Long)

class GalleryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = GalleryBg, surface = Color(0xFF171B22), primary = GallerySilver)) {
                LuoGalleryScreen(onClose = { finish() })
            }
        }
    }
}

@Composable
private fun LuoGalleryScreen(onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var entries by remember { mutableStateOf<List<GalleryEntry>>(emptyList()) }
    var selected by remember { mutableStateOf<GalleryEntry?>(null) }
    var filter by remember { mutableStateOf("ALL") }
    var permissionGranted by remember {
        mutableStateOf(hasGalleryPermission(context))
    }
    var loading by remember { mutableStateOf(false) }
    val permissionRequest = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionGranted = hasGalleryPermission(context)
    }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            selected = GalleryEntry(uri, uri.lastPathSegment?.substringAfterLast('/') ?: "Imported media", context.contentResolver.getType(uri)?.startsWith("video") == true, System.currentTimeMillis())
        }
    }

    LaunchedEffect(permissionGranted) {
        if (permissionGranted) {
            loading = true
            entries = withContext(Dispatchers.IO) { loadGalleryEntries(context.contentResolver) }
            loading = false
        }
    }

    val visible = entries.filter { when (filter) { "PHOTOS" -> !it.video; "VIDEOS" -> it.video; else -> true } }
    Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF242D3A), GalleryBg, Color(0xFF08090C))))) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 18.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(Modifier.size(42.dp).clip(RoundedCornerShape(15.dp)).clickable(onClick = onClose), color = Color(0x22FFFFFF)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Rounded.ArrowBack, "Back", tint = GallerySilver) }
                }
                Column(Modifier.weight(1f).padding(start = 13.dp)) {
                    Text("LUO GALLERY", color = GallerySilver, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.5.sp)
                    Text("Your visual world", color = GalleryMuted, fontSize = 11.sp)
                }
                IconButton(onClick = { importPicker.launch(arrayOf("image/*", "video/*")) }) {
                    Icon(Icons.Rounded.Add, "Import media", tint = GallerySilver)
                }
            }
            Text("MOMENTS", color = GalleryMuted, fontSize = 10.sp, letterSpacing = 2.5.sp)
            Text("Every frame, together.", color = GallerySilver, fontSize = 27.sp, fontWeight = FontWeight.Light, modifier = Modifier.padding(top = 5.dp))
            Row(Modifier.fillMaxWidth().padding(vertical = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("ALL", "PHOTOS", "VIDEOS").forEach { tab ->
                    FilterChip(selected = filter == tab, onClick = { filter = tab }, label = { Text(tab) })
                }
            }
            if (!permissionGranted) {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Rounded.PhotoLibrary, null, tint = GalleryMuted, modifier = Modifier.size(52.dp))
                    Text("Let Luo Gallery see your media", color = GallerySilver, fontSize = 17.sp, modifier = Modifier.padding(top = 14.dp))
                    Text("Your photos and videos stay on this device.", color = GalleryMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 7.dp))
                    Button(onClick = { permissionRequest.launch(galleryPermissions()) }, modifier = Modifier.padding(top = 18.dp)) { Text("Grant access") }
                }
            } else if (loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = GallerySilver) }
            } else if (visible.isEmpty()) {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Rounded.Collections, null, tint = GalleryMuted, modifier = Modifier.size(52.dp))
                    Text("Your gallery is waiting", color = GallerySilver, fontSize = 17.sp, modifier = Modifier.padding(top = 14.dp))
                    Text("Import a photo or video to start your collection.", color = GalleryMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 7.dp))
                    OutlinedButton(onClick = { importPicker.launch(arrayOf("image/*", "video/*")) }, modifier = Modifier.padding(top = 18.dp)) { Text("Import media") }
                }
            } else {
                LazyVerticalGrid(columns = GridCells.Fixed(3), contentPadding = PaddingValues(bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    items(visible, key = { it.uri.toString() }) { item ->
                        Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(13.dp)).background(Color(0xFF171B22)).clickable { selected = item }) {
                            AsyncImage(model = item.uri, contentDescription = item.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            if (item.video) Icon(Icons.Rounded.PlayCircle, null, tint = Color.White, modifier = Modifier.align(Alignment.BottomEnd).padding(7.dp).size(22.dp))
                        }
                    }
                }
            }
        }
        selected?.let { item ->
            androidx.compose.ui.window.Dialog(onDismissRequest = { selected = null }, properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
                Column(Modifier.fillMaxSize().background(Color(0xF5090B10)).statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { selected = null }) { Icon(Icons.Rounded.ArrowBack, "Back", tint = GallerySilver) }
                        Text(item.name, color = GallerySilver, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    }
                    Box(Modifier.fillMaxWidth().weight(1f).padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                        if (item.video) {
                            AndroidView(
                                factory = { ctx ->
                                    VideoView(ctx).apply {
                                        setVideoURI(item.uri)
                                        setMediaController(MediaController(ctx).also { controller -> controller.setAnchorView(this) })
                                        setOnPreparedListener { it.start() }
                                    }
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            AsyncImage(model = item.uri, contentDescription = item.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                        }
                    }
                    Button(
                        onClick = {
                            (context as? Activity)?.setResult(Activity.RESULT_OK, Intent().apply {
                                data = item.uri
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            })
                            (context as? Activity)?.finish()
                        },
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                        shape = RoundedCornerShape(18.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = GallerySilver, contentColor = GalleryBg)
                    ) {
                        Icon(Icons.Rounded.Check, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Use this in Luo Apps")
                    }
                }
            }
        }
    }
}

private fun hasGalleryPermission(context: android.content.Context): Boolean = when {
    Build.VERSION.SDK_INT >= 34 -> {
        val selected = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
        val images = selected || ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED
        val videos = selected || ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
        images || videos
    }
    Build.VERSION.SDK_INT >= 33 -> ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
    else -> ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
}

private fun galleryPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private fun loadGalleryEntries(resolver: android.content.ContentResolver): List<GalleryEntry> {
    val result = mutableListOf<GalleryEntry>()
    fun read(uri: Uri, video: Boolean) {
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_ADDED)
        runCatching { resolver.query(uri, projection, null, null, MediaStore.MediaColumns.DATE_ADDED + " DESC") }.getOrNull()?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val dateColumn = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            while (cursor.moveToNext()) {
                val id = cursor.getLong(idColumn)
                result.add(GalleryEntry(android.content.ContentUris.withAppendedId(uri, id), cursor.getString(nameColumn) ?: "Media", video, cursor.getLong(dateColumn)))
            }
        }
    }
    read(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false)
    read(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
    return result.sortedByDescending { it.date }
}
