package com.luo.apps

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

private val ShareInk = Color(0xFF080B12)
private val ShareText = Color(0xFFF2F6FC)
private val ShareMuted = Color(0xFFA8B6C8)
private val ShareBlue = Color(0xFF83B8FF)
private val SharePanel = Color(0xFF151C28)

private data class LuoShareItem(val uri: Uri, val name: String, val size: Long?, val mime: String)

class LuoShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (AppLockPrefs.isEnabled(this)) {
            val gate = Intent(this, AppLockActivity::class.java)
                .putExtra(AppLockActivity.EXTRA_TARGET, LuoShareActivity::class.java.simpleName)
                .addFlags(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
            gate.action = intent.action
            gate.setDataAndType(intent.data, intent.type)
            gate.clipData = intent.clipData
            intent.extras?.let { extras ->
                extras.keySet().forEach { key ->
                    when (val value = runCatching { extras.get(key) }.getOrNull()) {
                        is String -> gate.putExtra(key, value)
                        is Uri -> gate.putExtra(key, value)
                        is ArrayList<*> -> if (value.all { it is Uri }) {
                            gate.putParcelableArrayListExtra(key, ArrayList(value.filterIsInstance<Uri>()))
                        }
                    }
                }
            }
            startActivity(gate)
            finish()
            return
        }
        val incomingItems = readItems(readIncomingUris(intent))
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = ShareInk, surface = SharePanel, primary = ShareBlue, onSurface = ShareText)) {
                LuoGlassBackdrop {
                    LuoShareScreen(
                        onBack = { finish() },
                        initialItems = incomingItems,
                        loadItems = ::readItems,
                        onFallbackShare = { items ->
                            LuoShare.shareUris(this@LuoShareActivity, items.map { it.uri }, chooserTitle = "Share files")
                        }
                    )
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun readIncomingUris(source: Intent?): List<Uri> {
        if (source == null) return emptyList()
        val result = mutableListOf<Uri>()
        source.clipData?.let { clip ->
            for (index in 0 until clip.itemCount) clip.getItemAt(index).uri?.let(result::add)
        }
        when (source.action) {
            Intent.ACTION_SEND -> {
                val uri = if (android.os.Build.VERSION.SDK_INT >= 33) {
                    source.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    source.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
                }
                uri?.let(result::add)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                val uris = if (android.os.Build.VERSION.SDK_INT >= 33) {
                    source.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    source.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                }
                uris?.let(result::addAll)
            }
        }
        return result.distinct().filter { it.scheme.equals("content", ignoreCase = true) }
    }

    private fun readItems(uris: List<Uri>): List<LuoShareItem> = uris.distinct().map { uri ->
        var name = "File"
        var size: Long? = null
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIndex >= 0) name = LuoShareStream.safeDisplayName(cursor.getString(nameIndex))
                        if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) size = cursor.getLong(sizeIndex).takeIf { it >= 0L }
                    }
                }
        }
        val mime = runCatching { contentResolver.getType(uri) }.getOrNull() ?: "application/octet-stream"
        LuoShareItem(uri, name, size, mime)
    }
}

@Composable
private fun LuoShareScreen(
    onBack: () -> Unit,
    initialItems: List<LuoShareItem>,
    loadItems: (List<Uri>) -> List<LuoShareItem>,
    onFallbackShare: (List<LuoShareItem>) -> Boolean
) {
    var selected by remember { mutableStateOf(initialItems) }
    var activeTab by remember { mutableStateOf("nearby") }
    var notice by remember { mutableStateOf("Choose files to prepare a transfer.") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            selected = (selected + loadItems(uris)).distinctBy { it.uri }
            notice = "${selected.size} file(s) ready. Original files stay where they are."
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                LuoGlassIconButton(onClick = onBack, icon = { Icon(Icons.Rounded.ArrowBack, "Back", tint = ShareText) })
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text("LUO SHARE", color = ShareText, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text("Move files. Not limits.", color = ShareMuted, fontSize = 12.sp)
                }
                Icon(Icons.Rounded.Security, contentDescription = "Private transfers", tint = ShareBlue)
            }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Send anything.", color = ShareText, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
                Text("Photos, folders, videos, apps, documents and unknown file types. Luo Share streams files instead of loading them into memory.", color = ShareMuted, fontSize = 14.sp, lineHeight = 21.sp)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                ShareModeChip("Nearby", Icons.Rounded.Bluetooth, activeTab == "nearby") { activeTab = "nearby" }
                ShareModeChip("Anywhere", Icons.Rounded.Public, activeTab == "anywhere") { activeTab = "anywhere" }
                ShareModeChip("Receive", Icons.Rounded.Download, activeTab == "receive") { activeTab = "receive" }
            }
        }
        item {
            when (activeTab) {
                "nearby" -> ShareInfoCard(
                    icon = Icons.Rounded.BluetoothSearching,
                    title = "Nearby transfer",
                    body = "Planned: pair both phones with a short-lived QR invitation and matching security code. Use the fastest available local link, with Bluetooth Classic as the offline fallback.",
                    status = "Nearby transport is being integrated"
                )
                "anywhere" -> ShareInfoCard(
                    icon = Icons.Rounded.Public,
                    title = "Send anywhere",
                    body = "Remote transfers need a secure relay/signalling service so two phones can connect across different networks. Transfers will be encrypted, resumable and invitation-based.",
                    status = "Internet relay service required"
                )
                else -> ShareInfoCard(
                    icon = Icons.Rounded.QrCodeScanner,
                    title = "Receive files",
                    body = "The receiver will be able to scan a QR invitation or accept a trusted incoming transfer. Nothing is accepted silently.",
                    status = "Waiting for a transfer connection"
                )
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text("Transfer list", color = ShareText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (selected.isEmpty()) "No files selected" else "${selected.size} selected", color = ShareMuted, fontSize = 12.sp)
                }
                TextButton(onClick = { picker.launch(arrayOf("*/*")) }) {
                    Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add files")
                }
            }
        }
        if (selected.isEmpty()) {
            item {
                Column(
                    Modifier.fillMaxWidth().background(SharePanel, RoundedCornerShape(22.dp)).padding(26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Rounded.FolderOpen, null, tint = ShareBlue, modifier = Modifier.size(38.dp))
                    Text("Drop nothing. Select everything.", color = ShareText, fontWeight = FontWeight.Medium)
                    Text("Pick one file or many files from your phone or cloud providers.", color = ShareMuted, fontSize = 12.sp)
                    Button(onClick = { picker.launch(arrayOf("*/*")) }) { Text("Choose files") }
                }
            }
        } else {
            items(selected, key = { it.uri.toString() }) { item ->
                Row(
                    Modifier.fillMaxWidth().background(SharePanel, RoundedCornerShape(16.dp)).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.InsertDriveFile, null, tint = ShareBlue, modifier = Modifier.size(24.dp))
                    Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                        Text(item.name, color = ShareText, fontSize = 13.sp, maxLines = 1)
                        Text("${formatShareSize(item.size)}  •  ${item.mime}", color = ShareMuted, fontSize = 10.sp, maxLines = 1)
                    }
                    IconButton(onClick = { selected = selected.filterNot { it.uri == item.uri } }) {
                        Icon(Icons.Rounded.Close, "Remove", tint = ShareMuted)
                    }
                }
            }
            item {
                Button(
                    onClick = {
                        val opened = onFallbackShare(selected)
                        notice = if (opened) "Opened Android sharing as a temporary compatibility option." else "Could not open the Android sharing panel."
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = ShareBlue, contentColor = ShareInk)
                ) {
                    Icon(Icons.Rounded.IosShare, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Share with Android (fallback)")
                }
                TextButton(onClick = { selected = emptyList(); notice = "Selection cleared." }) {
                    Text("Clear selection", color = ShareMuted)
                }
            }
        }
        item {
            Text(notice, color = ShareMuted, fontSize = 11.sp)
            Text("No arbitrary app file-size cap • bounded-memory streaming core • file names treated as untrusted input", color = ShareMuted, fontSize = 10.sp, lineHeight = 15.sp)
        }
    }
}

@Composable
private fun ShareModeChip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(18.dp),
        color = if (selected) ShareBlue.copy(alpha = 0.18f) else SharePanel,
        border = BorderStroke(1.dp, if (selected) ShareBlue.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.08f)),
        modifier = Modifier.height(42.dp)
    ) {
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, null, tint = if (selected) ShareBlue else ShareMuted, modifier = Modifier.size(16.dp))
            Text(label, color = if (selected) ShareText else ShareMuted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun ShareInfoCard(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, body: String, status: String) {
    Column(
        Modifier.fillMaxWidth().background(SharePanel, RoundedCornerShape(22.dp)).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(icon, null, tint = ShareBlue, modifier = Modifier.size(24.dp))
            Text(title, color = ShareText, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        }
        Text(body, color = ShareMuted, fontSize = 12.sp, lineHeight = 18.sp)
        Surface(color = ShareBlue.copy(alpha = 0.10f), shape = RoundedCornerShape(50)) {
            Text(status, color = ShareBlue, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp))
        }
    }
}

private fun formatShareSize(size: Long?): String {
    if (size == null) return "Size unknown"
    if (size < 1024L) return "$size B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = size.toDouble()
    var index = -1
    do { value /= 1024.0; index++ } while (value >= 1024.0 && index < units.lastIndex)
    return String.format(Locale.ROOT, "%.1f %s", value, units[index])
}
