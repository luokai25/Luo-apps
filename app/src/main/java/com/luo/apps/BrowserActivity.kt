package com.luo.apps

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bookmarks
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val BrowserInk = Color(0xFF080B12)
private val BrowserPanel = Color(0xFF111925)
private val BrowserText = Color(0xFFF0F4FA)
private val BrowserMuted = Color(0xFF91A0B4)
private val BrowserAccent = Color(0xFF80C8E8)
private const val MAX_TABS = 50

private data class BrowserTab(val id: Int, val title: String = "New tab", val address: String = "")

private sealed class AddressIntent {
    data class Open(val url: String) : AddressIntent()
    data class Search(val query: String) : AddressIntent()
    data class Invalid(val reason: String) : AddressIntent()
}

/** Classifies input only. It deliberately does not perform network navigation. */
private fun classifyAddress(raw: String): AddressIntent {
    val value = raw.trim()
    if (value.isEmpty()) return AddressIntent.Invalid("Enter a website or search term.")
    if (value.any { it.isISOControl() }) return AddressIntent.Invalid("This address contains unsupported control characters.")
    if (value.startsWith("//")) return AddressIntent.Invalid("Protocol-relative addresses are not accepted.")

    val schemeMatch = Regex("^([A-Za-z][A-Za-z0-9+.-]*):").find(value)
    if (schemeMatch != null) {
        val scheme = schemeMatch.groupValues[1].lowercase()
        if (scheme != "http" && scheme != "https") {
            return AddressIntent.Invalid("Only HTTP and HTTPS addresses are allowed.")
        }
        if (!value.startsWith("$scheme://", ignoreCase = true)) {
            return AddressIntent.Invalid("The website address must include a valid host.")
        }
        val host = value.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
        if (host.isBlank() || host.contains('@') || host.any { it.isWhitespace() }) {
            return AddressIntent.Invalid("That website address is not valid.")
        }
        return AddressIntent.Open(value)
    }

    val looksLikeHost = !value.any { it.isWhitespace() } &&
        (value.startsWith("localhost", true) ||
            Regex("^[A-Za-z0-9.-]+(:[0-9]{1,5})?([/?#].*)?$").matches(value)) &&
        (value.contains('.') || value.startsWith("localhost", true) || value.startsWith("127.0.0.1"))
    return if (looksLikeHost) AddressIntent.Open("https://$value") else AddressIntent.Search(value)
}

class BrowserActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { LuoBrowserHome(onBack = ::finish) }
    }
}

@Composable
private fun LuoBrowserHome(onBack: () -> Unit) {
    val tabs = remember { mutableStateListOf(BrowserTab(1)) }
    var activeTabId by remember { mutableIntStateOf(1) }
    var nextTabId by remember { mutableIntStateOf(2) }
    var showTabOverview by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    var showTools by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Your private space on the web is taking shape.") }
    val activeTab = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
    val address = activeTab.address

    fun updateActiveTab(transform: (BrowserTab) -> BrowserTab) {
        val index = tabs.indexOfFirst { it.id == activeTabId }
        if (index >= 0) tabs[index] = transform(tabs[index])
    }

    fun createTab() {
        if (tabs.size >= MAX_TABS) {
            message = "Luo Browser currently supports up to $MAX_TABS open tabs."
            return
        }
        val id = nextTabId++
        tabs.add(BrowserTab(id))
        activeTabId = id
    }

    fun submitAddress() {
        when (val intent = classifyAddress(address)) {
            is AddressIntent.Open -> message = "Ready to open ${intent.url}. Secure navigation is not connected in this preview yet."
            is AddressIntent.Search -> message = "Search prepared for: ${intent.query}. Connect a search provider to continue."
            is AddressIntent.Invalid -> message = intent.reason
        }
    }

    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(Color(0xFF18283A), BrowserInk, Color(0xFF07090E)))
        )
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().statusBarsPadding(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 108.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("LUO", color = BrowserText, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 5.sp)
                        Text("BROWSER", color = BrowserMuted, fontSize = 10.sp, letterSpacing = 3.sp)
                    }
                    BrowserIconButton(Icons.Rounded.Security, "Privacy", onClick = { showPrivacy = !showPrivacy })
                    Spacer(Modifier.width(9.dp))
                    BrowserIconButton(Icons.Rounded.MoreVert, "More tools", onClick = { showTools = !showTools })
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("A clearer way\nto explore.", color = BrowserText, fontSize = 34.sp, lineHeight = 39.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp)
                    Text("Fast by design. Private by default. Yours to shape.", color = BrowserMuted, fontSize = 13.sp)
                }
            }
            item {
                Column {
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                            .background(Color(0xFF182434))
                            .border(1.dp, Color(0x557FA8C8), RoundedCornerShape(22.dp))
                            .padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Search, null, tint = BrowserAccent, modifier = Modifier.size(21.dp))
                        Spacer(Modifier.width(10.dp))
                        BasicTextField(
                            value = address,
                            onValueChange = { value -> updateActiveTab { it.copy(address = value) } },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(color = BrowserText, fontSize = 14.sp),
                            decorationBox = { inner ->
                                Box {
                                    if (address.isEmpty()) Text("Search or enter address", color = BrowserMuted, fontSize = 14.sp)
                                    inner()
                                }
                            }
                        )
                        if (address.isNotBlank()) {
                            Text("GO", color = BrowserAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clip(CircleShape).clickable { submitAddress() }.padding(8.dp))
                        }
                    }
                    Text("Address checking is local only. Network navigation is not enabled yet.", color = BrowserMuted, fontSize = 10.sp, modifier = Modifier.padding(start = 8.dp, top = 6.dp))
                    if (address.isNotBlank()) {
                        when (val intent = classifyAddress(address)) {
                            is AddressIntent.Open -> AddressSuggestion("Open website", intent.url, Icons.Rounded.Language) { submitAddress() }
                            is AddressIntent.Search -> AddressSuggestion("Search the web for", intent.query, Icons.Rounded.Search) { submitAddress() }
                            is AddressIntent.Invalid -> AddressSuggestion("Can't use this address", intent.reason, Icons.Rounded.Security) { message = intent.reason }
                        }
                    }
                }
            }
            if (showPrivacy) item {
                BrowserPanelCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Security, null, tint = BrowserAccent)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Privacy centre", color = BrowserText, fontWeight = FontWeight.SemiBold)
                            Text("Protection controls will appear here as they are implemented.", color = BrowserMuted, fontSize = 11.sp)
                        }
                        Text("PREVIEW", color = BrowserAccent, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
            if (showTools) item {
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    BrowserTool(Icons.Rounded.Bookmarks, "Bookmarks", Modifier.weight(1f)) { message = "Bookmarks are planned for the browser foundation." }
                    BrowserTool(Icons.Rounded.History, "History", Modifier.weight(1f)) { message = "History is not active in this preview." }
                    BrowserTool(Icons.Rounded.Download, "Downloads", Modifier.weight(1f)) { message = "Downloads are not active in this preview." }
                    BrowserTool(Icons.Rounded.Settings, "Settings", Modifier.weight(1f)) { message = "Browser settings are coming with the browser host." }
                }
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Your launchpad", color = BrowserText, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text("EDIT SOON", color = BrowserMuted, fontSize = 9.sp, letterSpacing = 1.5.sp)
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                    BrowserShortcut("Discover", "Explore ideas", "✦", Modifier.weight(1f)) { message = "Discover will be powered by your chosen search provider." }
                    BrowserShortcut("Read later", "Saved for you", "◈", Modifier.weight(1f)) { message = "Your reading list will live here." }
                }
            }
            item {
                BrowserPanelCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFF20364A)), contentAlignment = Alignment.Center) {
                            Icon(Icons.Rounded.Language, null, tint = BrowserAccent, modifier = Modifier.size(23.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Luo Engine", color = BrowserText, fontWeight = FontWeight.SemiBold)
                            Text("Building the web, one layer at a time.", color = BrowserMuted, fontSize = 11.sp)
                        }
                        Surface(color = Color(0x2229C78A), shape = CircleShape) {
                            Text("IN DEV", color = Color(0xFF75DAB4), fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp))
                        }
                    }
                }
            }
            item { BrowserPanelCard { Text(message, color = BrowserMuted, fontSize = 12.sp) } }
        }

        if (showTabOverview) {
            androidx.compose.ui.window.Dialog(onDismissRequest = { showTabOverview = false }) {
                Surface(
                    color = Color(0xFF101925),
                    shape = RoundedCornerShape(26.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x445B7894))
                ) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Your tabs", color = BrowserText, fontSize = 21.sp, fontWeight = FontWeight.SemiBold)
                                Text("${tabs.size} open tabs", color = BrowserMuted, fontSize = 11.sp)
                            }
                            Text("+ New", color = BrowserAccent, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { createTab(); showTabOverview = false }.padding(10.dp))
                        }
                        LazyColumn(modifier = Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(tabs.size) { index ->
                                val tab = tabs[index]
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(15.dp))
                                        .background(if (tab.id == activeTabId) Color(0xFF20364A) else Color(0xFF182230))
                                        .border(1.dp, if (tab.id == activeTabId) BrowserAccent.copy(alpha = 0.55f) else Color(0x223F5B77), RoundedCornerShape(15.dp))
                                        .clickable { activeTabId = tab.id; showTabOverview = false }
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Rounded.Language, null, tint = BrowserAccent, modifier = Modifier.size(20.dp))
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(tab.title, color = BrowserText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                        Text(tab.address.ifBlank { "Luo start page" }, color = BrowserMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Icon(Icons.Rounded.Close, contentDescription = "Close tab", tint = BrowserMuted,
                                        modifier = Modifier.clip(CircleShape).clickable {
                                            if (tabs.size > 1) {
                                                val oldIndex = tabs.indexOfFirst { it.id == tab.id }
                                                tabs.removeAll { it.id == tab.id }
                                                if (activeTabId == tab.id) activeTabId = tabs[(oldIndex - 1).coerceAtLeast(0)].id
                                            } else {
                                                tabs[0] = BrowserTab(tab.id)
                                            }
                                        }.padding(6.dp))
                                }
                            }
                        }
                        Text("Close", color = BrowserMuted, modifier = Modifier.align(Alignment.End).clickable { showTabOverview = false }.padding(8.dp))
                    }
                }
            }
        }

        Row(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Color(0xF20C121B)).navigationBarsPadding()
                .border(width = 1.dp, color = Color(0x223E536A), shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            BrowserBottomAction(Icons.Rounded.ArrowBack, "Back", onBack)
            BrowserBottomAction(Icons.Rounded.ArrowForward, "Forward") { message = "No page to move forward to yet." }
            BrowserBottomAction(Icons.Rounded.Refresh, "Refresh") { message = "Nothing to refresh in preview mode." }
            Surface(onClick = { showTabOverview = true }, shape = RoundedCornerShape(12.dp), color = Color(0xFF203044)) {
                Text("${tabs.size}", color = BrowserText, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            }
            BrowserBottomAction(Icons.Rounded.Add, "New tab") { createTab() }
        }
    }
}

@Composable
private fun AddressSuggestion(title: String, detail: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF111D2A))
            .clickable(onClick = onClick).padding(horizontal = 13.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = BrowserAccent, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = BrowserText, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            Text(detail, color = BrowserMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun BrowserPanelCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(), color = BrowserPanel.copy(alpha = 0.86f),
        shape = RoundedCornerShape(20.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x273F5B77)), tonalElevation = 0.dp
    ) { Column(Modifier.padding(16.dp), content = content) }
}

@Composable
private fun BrowserIconButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Surface(onClick = onClick, color = Color(0x332B4057), shape = CircleShape,
        border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x334F7392))) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = BrowserText, modifier = Modifier.size(19.dp))
        }
    }
}

@Composable
private fun BrowserTool(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(15.dp)).background(Color(0xFF172333)).clickable(onClick = onClick).padding(vertical = 13.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Icon(icon, null, tint = BrowserAccent, modifier = Modifier.size(19.dp))
        Text(label, color = BrowserMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun BrowserShortcut(title: String, subtitle: String, glyph: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(modifier = modifier.height(116.dp).clickable(onClick = onClick), color = Color(0xFF172333),
        shape = RoundedCornerShape(20.dp), border = androidx.compose.foundation.BorderStroke(1.dp, Color(0x294D718E))) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text(glyph, color = BrowserAccent, fontSize = 23.sp, fontWeight = FontWeight.Light)
            Column {
                Text(title, color = BrowserText, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = BrowserMuted, fontSize = 10.sp)
            }
        }
    }
}

@Composable
private fun BrowserBottomAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(icon, contentDescription = label, tint = BrowserText, modifier = Modifier.size(20.dp)) }
}
