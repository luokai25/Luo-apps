package com.luo.apps

import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.TextSnippet
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import coil.compose.AsyncImage

private val MdBg = Color(0xFF080A0F)
private val MdPanel = Color(0xFF171D27)
private val MdText = Color(0xFFEAF0F8)
private val MdMuted = Color(0xFF8D9AAF)
private val MdBlue = Color(0xFF82B9FF)
private const val MD_SCANNER_MAX_PAGES = 300

class LuoMdScannerActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = AndroidColor.rgb(8, 10, 15)
        window.navigationBarColor = AndroidColor.rgb(8, 10, 15)
        setContent {
            MaterialTheme(colorScheme = androidx.compose.material3.darkColorScheme(
                background = MdBg,
                surface = MdPanel,
                primary = MdBlue,
                onBackground = MdText,
                onSurface = MdText
            )) {
                LuoMdScannerScreen(onClose = ::finish)
            }
        }
    }
}

@Composable
private fun LuoMdScannerScreen(onClose: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val pages = remember { mutableStateListOf<Uri>() }
    var markdown by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Capture pages or import up to 300 images.") }
    var isProcessing by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia()
    ) { selected ->
        val accepted = selected.distinct().take((MD_SCANNER_MAX_PAGES - pages.size).coerceAtLeast(0))
        pages.addAll(accepted)
        if (accepted.isNotEmpty()) markdown = ""
        status = if (selected.size > accepted.size) {
            "Added ${accepted.size} pages. The 300-page limit was reached."
        } else {
            "Added ${accepted.size} page(s)."
        }
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val uri = pendingCameraUri
        if (saved && uri != null && pages.size < MD_SCANNER_MAX_PAGES) {
            pages.add(uri)
            markdown = ""
            status = "Captured page ${pages.size}."
        } else {
            pendingCameraFile?.delete()
            status = if (saved) "The document reached its 300-page limit." else "Capture cancelled."
        }
        pendingCameraUri = null
        pendingCameraFile = null
    }

    val saveMarkdown = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/markdown")
    ) { destination ->
        if (destination != null) {
            val document = markdown
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(destination, "wt")?.bufferedWriter()?.use {
                            it.write(document)
                        } ?: throw IOException("Could not open the selected destination.")
                    }
                }
                status = if (saved.isSuccess) {
                    "Markdown file saved."
                } else {
                    "Save failed: ${saved.exceptionOrNull()?.message ?: "unknown error"}"
                }
            }
        }
    }

    fun capturePage() {
        if (pages.size >= MD_SCANNER_MAX_PAGES) {
            status = "This document already has 300 pages."
            return
        }
        runCatching {
            val directory = File(context.cacheDir, "md-scanner").apply { mkdirs() }
            val file = File.createTempFile("luo-md-page-", ".jpg", directory)
            pendingCameraFile = file
            FileProvider.getUriForFile(context, "${context.packageName}.provider", file)
        }.onSuccess { uri ->
            pendingCameraUri = uri
            camera.launch(uri)
        }.onFailure {
            pendingCameraFile?.delete()
            pendingCameraFile = null
            status = "Could not start the camera: ${it.message ?: "unknown error"}"
        }
    }

    fun recognizePages() {
        if (pages.isEmpty() || isProcessing) return
        isProcessing = true
        progress = 0
        markdown = ""
        status = "Preparing on-device text recognition…"
        val snapshot = pages.toList()
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                    try {
                        val pageTexts = mutableListOf<String?>()
                        val failedPageNumbers = mutableListOf<Int>()
                        snapshot.forEachIndexed { index, uri ->
                            val extracted = runCatching {
                                val image = InputImage.fromFilePath(context, uri)
                                Tasks.await(recognizer.process(image)).text.trim()
                            }.getOrElse {
                                failedPageNumbers += index + 1
                                null
                            }
                            pageTexts += extracted
                            withContext(Dispatchers.Main) {
                                progress = index + 1
                                status = "Reading page ${index + 1} of ${snapshot.size}…"
                            }
                        }
                        buildLuoMarkdown(pageTexts) to failedPageNumbers.toList()
                    } finally {
                        recognizer.close()
                    }
                }
            }
            result.onSuccess { (extracted, failedPageNumbers) ->
                markdown = extracted.trim()
                status = if (failedPageNumbers.isEmpty()) {
                    "Finished. Review and edit the extracted text before exporting."
                } else {
                    "Finished with OCR errors on page(s): ${failedPageNumbers.joinToString()}. Those pages are marked in the Markdown."
                }
            }.onFailure { error ->
                status = "Text extraction failed: ${error.message ?: "unknown error"}"
            }
            isProcessing = false
        }
    }

    Column(
        Modifier.fillMaxSize()
            .background(MdBg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(
                Modifier.size(42.dp).clickable(onClick = onClose),
                CircleShape,
                color = Color(0x22FFFFFF)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.ArrowBack, "Back", tint = MdText)
                }
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text("LUO MD SCANNER", color = MdText, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.8.sp)
                Text("Turn pages into editable Markdown", color = MdMuted, fontSize = 11.sp)
            }
            Icon(Icons.Rounded.Description, null, tint = MdBlue, modifier = Modifier.size(25.dp))
        }

        Spacer(Modifier.height(24.dp))
        Surface(color = MdPanel, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("ONE DOCUMENT. UP TO 300 PAGES.", color = MdMuted, fontSize = 10.sp, letterSpacing = 1.4.sp)
                Text("${pages.size} / $MD_SCANNER_MAX_PAGES", color = MdText, fontSize = 34.sp, fontWeight = FontWeight.Light)
                Text("Capture pages in order or import photos in batches until you reach 300. Your originals stay untouched.", color = MdMuted, fontSize = 12.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MdAction(Icons.Rounded.CameraAlt, "Capture", Modifier.weight(1f), enabled = !isProcessing, onClick = ::capturePage)
                    MdAction(Icons.Rounded.Image, "Import", Modifier.weight(1f), enabled = !isProcessing, onClick = {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MdAction(Icons.Rounded.TextSnippet, "Extract text", Modifier.weight(1f), enabled = pages.isNotEmpty() && !isProcessing, onClick = ::recognizePages)
                    MdAction(Icons.Rounded.SaveAlt, "Export .md", Modifier.weight(1f), enabled = markdown.isNotBlank() && !isProcessing, onClick = {
                        saveMarkdown.launch("Luo-Scan-${System.currentTimeMillis()}.md")
                    })
                }
                if (isProcessing) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MdBlue)
                        Text("Reading $progress / ${pages.size} pages on this device…", color = MdBlue, fontSize = 12.sp)
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Text(status, color = MdMuted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 4.dp))
        if (pages.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("PAGE ORDER", color = MdMuted, fontSize = 10.sp, letterSpacing = 1.4.sp)
            LazyColumn(
                Modifier.fillMaxWidth().height(174.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(pages) { index, _ ->
                    Surface(color = MdPanel, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(
                            Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            AsyncImage(
                                model = pages[index],
                                contentDescription = "Preview of page ${index + 1}",
                                modifier = Modifier.size(42.dp).clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Crop
                            )
                            Spacer(Modifier.size(10.dp))
                            Text("Page ${index + 1}", color = MdText, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Icon(
                                Icons.Rounded.ArrowUpward,
                                "Move page up",
                                tint = if (index > 0) MdBlue else MdMuted.copy(alpha = 0.3f),
                                modifier = Modifier.size(18.dp).clickable(enabled = index > 0 && !isProcessing) {
                                    val item = pages.removeAt(index)
                                    pages.add(index - 1, item)
                                    markdown = ""
                                }
                            )
                            Spacer(Modifier.size(12.dp))
                            Icon(
                                Icons.Rounded.ArrowDownward,
                                "Move page down",
                                tint = if (index < pages.lastIndex) MdBlue else MdMuted.copy(alpha = 0.3f),
                                modifier = Modifier.size(18.dp).clickable(enabled = index < pages.lastIndex && !isProcessing) {
                                    val item = pages.removeAt(index)
                                    pages.add(index + 1, item)
                                    markdown = ""
                                }
                            )
                            Spacer(Modifier.size(12.dp))
                            Icon(
                                Icons.Rounded.Close,
                                "Remove page",
                                tint = MdMuted,
                                modifier = Modifier.size(18.dp).clickable(enabled = !isProcessing) {
                                    pages.removeAt(index)
                                    markdown = ""
                                }
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(14.dp))
        Text("EDITABLE MARKDOWN", color = MdMuted, fontSize = 10.sp, letterSpacing = 1.4.sp)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = markdown,
            onValueChange = { markdown = it },
            modifier = Modifier.fillMaxWidth().height(330.dp),
            enabled = !isProcessing,
            placeholder = { Text("Your extracted text will appear here, separated by page headings.", color = MdMuted) },
            shape = RoundedCornerShape(18.dp),
            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MdText, lineHeight = 22.sp)
        )
        Spacer(Modifier.height(12.dp))
        Text(
            "OCR currently recognizes English and other Latin-script text offline. Arabic and additional scripts need a dedicated OCR engine and will be added as a separate validated milestone.",
            color = MdMuted,
            fontSize = 11.sp,
            lineHeight = 16.sp
        )
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun MdAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Surface(
        modifier = modifier.height(46.dp).clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(15.dp),
        color = if (enabled) Color(0xFF24364B) else Color(0xFF202630)
    ) {
        Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (enabled) MdBlue else MdMuted, modifier = Modifier.size(17.dp))
            Spacer(Modifier.size(7.dp))
            Text(label, color = if (enabled) MdText else MdMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
    }
}
