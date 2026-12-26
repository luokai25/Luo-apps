package com.luo.apps

import android.content.Intent
import android.net.Uri
import android.media.MediaMetadataRetriever
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private val ProjectLibraryBg get() = LuoPalette.background
private val ProjectLibrarySurface get() = LuoPalette.surface
private val ProjectLibrarySilver get() = LuoPalette.text
private val ProjectLibraryMuted get() = LuoPalette.muted
private val ProjectLibraryBlue get() = LuoPalette.silverHighlight

private fun readProjectSourceDurationMs(context: android.content.Context, uri: Uri): Long {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
    } catch (_: Exception) {
        0L
    } finally {
        runCatching { retriever.release() }
    }
}

class GalleryVideoProjectLibraryActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = ProjectLibraryBg, surface = ProjectLibrarySurface, primary = ProjectLibraryBlue)) {
                LuoGlassBackdrop { GalleryVideoProjectLibraryScreen(onClose = { finish() }) }
            }
        }
    }
}

@Composable
private fun GalleryVideoProjectLibraryScreen(onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var projects by remember { mutableStateOf<List<GalleryVideoProjectDraft>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<GalleryVideoProjectDraft?>(null) }
    var renameText by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<GalleryVideoProjectDraft?>(null) }

    fun refresh() {
        scope.launch {
            loading = true
            val result = withContext(Dispatchers.IO) { runCatching { GalleryVideoProjectStore.listProjects(context.filesDir) } }
            projects = result.getOrDefault(emptyList())
            status = result.exceptionOrNull()?.let { "Couldn't read saved projects. Your project files were left untouched." }
            loading = false
        }
    }
    var relinkingProject by remember { mutableStateOf<GalleryVideoProjectDraft?>(null) }
    val sourceRelinkLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { replacement ->
        val target = relinkingProject
        relinkingProject = null
        if (replacement != null && target != null) {
            val retained = runCatching {
                context.contentResolver.takePersistableUriPermission(replacement, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                true
            }.getOrDefault(false)
            if (!retained) {
                status = "Android couldn't keep access to that file. Choose a provider that supports persistent access."
            } else {
                scope.launch {
                    val duration = withContext(Dispatchers.IO) { readProjectSourceDurationMs(context, replacement) }
                    val result = withContext(Dispatchers.IO) {
                        runCatching { GalleryVideoProjectStore.relinkSource(context.filesDir, target.projectId, replacement.toString(), duration) }
                    }
                    status = if (result.isSuccess) "Original source restored. Your edits were preserved." else "Choose a replacement video with the same duration as the original."
                    refresh()
                }
            }
        }
    }

    fun continueProject(project: GalleryVideoProjectDraft) {
        scope.launch {
            val duration = withContext(Dispatchers.IO) { readProjectSourceDurationMs(context, Uri.parse(project.sourceUri)) }
            if (duration <= 0L || duration != project.sourceDurationMs) {
                status = "The original video is unavailable. Select a replacement with the same duration."
                relinkingProject = project
                sourceRelinkLauncher.launch(arrayOf("video/*"))
            } else {
                context.startActivity(Intent(context, GalleryVideoEditorActivity::class.java).apply {
                    putExtra(GalleryVideoEditorActivity.EXTRA_SOURCE_URI, project.sourceUri)
                    putExtra(GalleryVideoEditorActivity.EXTRA_PROJECT_ID, project.projectId)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) refresh() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Column(
        Modifier.fillMaxSize().background(Color.Transparent).statusBarsPadding().navigationBarsPadding().padding(horizontal = 18.dp)
    ) {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Rounded.ArrowBack, "Back", tint = ProjectLibrarySilver) }
            Column(Modifier.weight(1f).padding(start = 6.dp)) {
                Text("VIDEO PROJECTS", color = ProjectLibrarySilver, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                Text("Your edits, ready to continue", color = ProjectLibraryMuted, fontSize = 11.sp)
            }
            Text("${projects.size}", color = ProjectLibraryBlue, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
        Text("PROJECT LIBRARY", color = ProjectLibraryMuted, fontSize = 10.sp, letterSpacing = 2.sp)
        Spacer(Modifier.height(10.dp))
        if (loading && projects.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = ProjectLibraryBlue) }
        } else if (projects.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Rounded.Movie, null, tint = ProjectLibraryBlue, modifier = Modifier.size(42.dp))
                    Spacer(Modifier.height(14.dp))
                    Text("No video projects yet", color = ProjectLibrarySilver, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text("Open a video in Luo Gallery and choose Edit video.\nYour work will appear here automatically.", color = ProjectLibraryMuted, fontSize = 12.sp, lineHeight = 18.sp)
                }
            }
        } else {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                items(projects, key = { it.projectId }) { project ->
                    Card(
                        colors = CardDefaults.cardColors(containerColor = ProjectLibrarySurface),
                        shape = RoundedCornerShape(20.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0x223F536A)))
                    ) {
                        Column(Modifier.fillMaxWidth().padding(15.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(44.dp).background(LuoThemeColor(Color(0x223C82B8)), RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Rounded.Movie, null, tint = ProjectLibraryBlue, modifier = Modifier.size(22.dp))
                                }
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text(project.projectName, color = ProjectLibrarySilver, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(project.updatedAtEpochMs)), color = ProjectLibraryMuted, fontSize = 10.sp)
                                }
                                Text("${project.clips.size + 1} clips", color = ProjectLibraryBlue, fontSize = 10.sp)
                            }
                            Text(
                                "Source · ${Uri.parse(project.sourceUri).lastPathSegment ?: "Video file"}",
                                color = ProjectLibraryMuted, fontSize = 10.sp, maxLines = 1,
                                modifier = Modifier.padding(top = 11.dp, bottom = 12.dp)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                                Button(
                                    onClick = { continueProject(project) },
                                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(13.dp),
                                    contentPadding = PaddingValues(vertical = 9.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = ProjectLibraryBlue, contentColor = LuoThemeColor(Color(0xFF081018)))
                                ) { Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(17.dp)); Spacer(Modifier.width(4.dp)); Text("Continue", fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                                OutlinedButton(onClick = { renaming = project; renameText = project.projectName }, shape = RoundedCornerShape(13.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp)) {
                                    Icon(Icons.Rounded.Edit, "Rename", modifier = Modifier.size(16.dp))
                                }
                                OutlinedButton(onClick = {
                                    scope.launch {
                                        val result = withContext(Dispatchers.IO) { runCatching { GalleryVideoProjectStore.duplicate(context.filesDir, project.projectId) } }
                                        status = if (result.isSuccess) "Project duplicated." else "Couldn't duplicate this project."
                                        refresh()
                                    }
                                }, shape = RoundedCornerShape(13.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp)) {
                                    Icon(Icons.Rounded.ContentCopy, "Duplicate", modifier = Modifier.size(16.dp))
                                }
                                OutlinedButton(onClick = { deleting = project }, shape = RoundedCornerShape(13.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 9.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = LuoThemeColor(Color(0xFFFFA2A2)))) {
                                    Icon(Icons.Rounded.DeleteOutline, "Delete", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        status?.let { Text(it, color = ProjectLibraryMuted, fontSize = 11.sp, modifier = Modifier.padding(bottom = 10.dp)) }
    }

    if (renaming != null) {
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename project") },
            text = { OutlinedTextField(value = renameText, onValueChange = { renameText = it.take(GalleryVideoProjectStore.MAX_PROJECT_NAME_LENGTH) }, singleLine = true, label = { Text("Project name") }) },
            confirmButton = {
                TextButton(onClick = {
                    val target = renaming ?: return@TextButton
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { runCatching { GalleryVideoProjectStore.rename(context.filesDir, target.projectId, renameText) } }
                        status = if (result.isSuccess) "Project renamed." else "Enter a valid project name."
                        renaming = null
                        refresh()
                    }
                }, enabled = renameText.isNotBlank()) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel") } }
        )
    }
    if (deleting != null) {
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete project?") },
            text = { Text("This removes the saved edit decisions and backup for ‘${deleting?.projectName}’. Original videos in your Gallery are not deleted.") },
            confirmButton = {
                TextButton(onClick = {
                    val target = deleting ?: return@TextButton
                    scope.launch {
                        val deleted = withContext(Dispatchers.IO) { runCatching { GalleryVideoProjectStore.delete(context.filesDir, target.projectId) }.getOrDefault(false) }
                        status = if (deleted) "Project deleted. Original media was kept." else "Couldn't delete the project files."
                        deleting = null
                        refresh()
                    }
                }) { Text("Delete", color = LuoThemeColor(Color(0xFFFF8C8C))) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }
        )
    }
}
