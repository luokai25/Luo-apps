package com.luo.apps

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

private val ShareInk get() = LuoPalette.background
private val ShareText get() = LuoPalette.text
private val ShareMuted get() = LuoPalette.muted
private val ShareBlue get() = LuoPalette.silverHighlight
private val SharePanel get() = LuoPalette.surface

private data class LuoShareItem(val uri: Uri, val name: String, val size: Long?, val mime: String)

class LuoShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val authenticatedLaunch = AppLockLaunchTokenStore.consume(
            intent.getStringExtra(AppLockActivity.EXTRA_AUTHENTICATION_TOKEN)
        )
        if (AppLockPrefs.isEnabled(this) && !authenticatedLaunch) {
            val gate = Intent(this, AppLockActivity::class.java)
                .putExtra(AppLockActivity.EXTRA_TARGET, LuoShareActivity::class.java.simpleName)
                .addFlags(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
            gate.action = intent.action
            val incomingUris = (readIncomingUris(intent) + listOfNotNull(intent.data))
                .filter { it.scheme.equals("content", ignoreCase = true) }
                .distinct()
            val firstUri = incomingUris.firstOrNull()
            if (firstUri != null) {
                val mimeType = intent.type ?: contentResolver.getType(firstUri)
                if (mimeType != null) gate.setDataAndType(firstUri, mimeType) else gate.data = firstUri
                val clip = ClipData.newRawUri("Luo Share", firstUri)
                incomingUris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
                gate.clipData = clip
                gate.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } else {
                gate.setDataAndType(intent.data, intent.type)
                gate.clipData = intent.clipData
            }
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
    var showQrScanner by remember { mutableStateOf(false) }
    var localIdentity by remember { mutableStateOf<LuoPeerIdentity.Snapshot?>(null) }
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
        item { ShareHeroCard(fileCount = selected.size, totalBytes = selected.mapNotNull { it.size }.fold(0L) { total, size -> if (Long.MAX_VALUE - total < size) Long.MAX_VALUE else total + size }) }
        item {
            Column(
                Modifier.fillMaxWidth().background(SharePanel, RoundedCornerShape(18.dp)).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Fingerprint, null, tint = ShareBlue)
                    Text("  Shared Luo device identity", color = ShareText, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = {
                        localIdentity = runCatching { LuoPeerIdentity.loadOrCreate() }.getOrNull()
                        notice = if (localIdentity == null) "Could not access this device's Luo identity." else "Mail and Share use the same device identity on this phone."
                    }) { Text(if (localIdentity == null) "View" else "Refresh") }
                }
                Text(
                    "Luo Mail and Luo Share use the same protected device key. Viewing this identity does not connect to or trust another device.",
                    color = ShareMuted, fontSize = 11.sp, lineHeight = 16.sp
                )
                localIdentity?.let { identity ->
                    Text(identity.deviceId, color = ShareBlue, fontSize = 10.sp)
                    Text("Fingerprint: " + identity.fingerprintHex.chunked(4).joinToString(" "), color = ShareMuted, fontSize = 10.sp)
                    Text(
                        if (identity.hardwareBacked == true) "Protected by secure hardware" else "Hardware protection not confirmed on this device",
                        color = ShareMuted, fontSize = 10.sp
                    )
                }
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
                    body = "Planned: pair two phones on the same local network using a short-lived QR invitation and matching security code. Wi-Fi Direct and Bluetooth are future transport options; neither is connected yet.",
                    status = "QR validation only — no connection yet"
                )
                "anywhere" -> ShareInfoCard(
                    icon = Icons.Rounded.Public,
                    title = "Send anywhere",
                    body = "Planned direct peer-to-peer transfer only, with no file relay. Reachable IPv4/IPv6 paths and carefully reviewed NAT traversal are future work; some networks will prevent a direct connection.",
                    status = "Direct internet transport is not implemented yet"
                )
                else -> Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ShareInfoCard(
                        icon = Icons.Rounded.QrCodeScanner,
                        title = "Receive files",
                        body = "Scan a short-lived Luo Share invitation. The QR is validated against the active local network; scanning does not connect or start a transfer.",
                        status = "QR scanner only — secure connection disabled"
                    )
                    Button(
                        onClick = { showQrScanner = true },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = ShareBlue, contentColor = ShareInk)
                    ) {
                        Icon(Icons.Rounded.QrCodeScanner, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Open QR scanner")
                    }
                }
            }
        }
        if (activeTab == "receive" && showQrScanner) {
            item {
                LuoShareQrCamera(onClose = { showQrScanner = false })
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
private fun ShareHeroCard(fileCount: Int, totalBytes: Long) {
    val motion = rememberInfiniteTransition(label = "shareHero")
    val halo by motion.animateFloat(
        initialValue = 0.22f,
        targetValue = 0.52f,
        animationSpec = infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "halo"
    )
    Box(
        Modifier.fillMaxWidth()
            .background(
                Brush.linearGradient(listOf(LuoThemeColor(Color(0xFF172A43)), LuoThemeColor(Color(0xFF101722)), LuoThemeColor(Color(0xFF0B1019)))),
                RoundedCornerShape(28.dp)
            )
            .border(1.dp, ShareBlue.copy(alpha = 0.22f), RoundedCornerShape(28.dp))
            .padding(20.dp)
    ) {
        Box(
            Modifier.align(Alignment.TopEnd).size(118.dp)
                .background(ShareBlue.copy(alpha = halo * 0.12f), CircleShape)
        )
        Column(verticalArrangement = Arrangement.spacedBy(13.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Surface(color = ShareBlue.copy(alpha = 0.13f), shape = RoundedCornerShape(50)) {
                    Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Bolt, null, tint = ShareBlue, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("LUO TRANSFER", color = ShareBlue, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.5.sp)
                    }
                }
                Spacer(Modifier.weight(1f))
                Icon(Icons.Rounded.Shield, null, tint = ShareBlue.copy(alpha = 0.8f), modifier = Modifier.size(19.dp))
            }
            Text("Your files.\nYour connection.", color = ShareText, fontSize = 29.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold)
            Text(
                "One place for nearby and direct peer-to-peer transfers — designed for large files, privacy and control. No file relay.",
                color = ShareMuted, fontSize = 12.sp, lineHeight = 18.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ShareMetricPill(Icons.Rounded.InsertDriveFile, "$fileCount selected")
                ShareMetricPill(Icons.Rounded.Storage, if (fileCount == 0) "Ready when you are" else formatShareSize(totalBytes))
            }
        }
    }
}

@Composable
private fun ShareMetricPill(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String) {
    Surface(color = Color.White.copy(alpha = 0.055f), shape = RoundedCornerShape(50), border = BorderStroke(1.dp, Color.White.copy(alpha = 0.07f))) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(icon, null, tint = ShareBlue, modifier = Modifier.size(13.dp))
            Text(label, color = ShareText, fontSize = 10.sp)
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
