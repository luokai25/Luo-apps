package com.luo.apps

import android.graphics.Bitmap
import android.content.Intent
import android.os.Environment
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.net.URLConnection
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.SafeBrowsingResponse
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import android.view.ViewGroup
import android.webkit.WebResourceResponse
import androidx.compose.runtime.key

private val BrowserInk = LuoThemeColor(Color(0xFF08090C))
private val BrowserPanel = LuoThemeColor(Color(0xFF11141A))
private val BrowserText = LuoThemeColor(Color(0xFFF0F1F4))
private val BrowserMuted = LuoThemeColor(Color(0xFF9299A4))
private val BrowserAccent = LuoThemeColor(Color(0xFFAEB4BD))
private const val MAX_TABS = 20
private const val MAX_ACTIVE_DOWNLOADS = 3

private class SharedPreferencesBrowserStore(private val preferences: android.content.SharedPreferences) : BrowserKeyValueStore {
    override fun getString(key: String): String? = preferences.getString(key, null)
    override fun getLong(key: String, defaultValue: Long): Long = preferences.getLong(key, defaultValue)
    override fun putString(key: String, value: String) { preferences.edit().putString(key, value).apply() }
    override fun putLong(key: String, value: Long) { preferences.edit().putLong(key, value).apply() }
    override fun remove(key: String) { preferences.edit().remove(key).apply() }
    override fun keys(prefix: String): Set<String> = preferences.all.keys.filter { it.startsWith(prefix) }.toSet()
}

internal data class BrowserDownloadUi(
    val id: String,
    val url: String,
    val fileName: String,
    val bytes: Long = 0L,
    val totalBytes: Long? = null,
    val state: String = "Downloading",
    val mimeType: String = "application/octet-stream",
    val file: File? = null,
    val error: String? = null
)

private class BrowserTab(val id: Int) {
    var address by mutableStateOf("")
    var addressInput by mutableStateOf("")
    var title by mutableStateOf("New tab")
    var progress by mutableIntStateOf(0)
    var isLoading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var webView by mutableStateOf<WebView?>(null)
    var webViewGeneration by mutableIntStateOf(0)
    var searchGeneration by mutableIntStateOf(0)
}

class BrowserActivity : ComponentActivity() {
    private val browserWebViews = linkedSetOf<WebView>()
    internal val browserDownloads = mutableStateListOf<BrowserDownloadUi>()
    private val downloadJobs = mutableMapOf<String, Job>()

    private fun browserDownloadDirectory(): File =
        getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(filesDir, "downloads")

    private val browserResumeStore by lazy {
        BrowserDownloadResumeStore(SharedPreferencesBrowserStore(getSharedPreferences("luo_browser_downloads", MODE_PRIVATE)))
    }

    private fun restoreBrowserDownloads() {
        val directory = browserDownloadDirectory()
        directory.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".part", ignoreCase = true) }
            ?.sortedByDescending { it.lastModified() }
            ?.take(100)
            ?.forEach { file ->
                browserDownloads.add(BrowserDownloadUi(
                    id = file.absolutePath,
                    url = "",
                    fileName = file.name,
                    state = "Completed",
                    mimeType = URLConnection.guessContentTypeFromName(file.name) ?: "application/octet-stream",
                    file = file
                ))
            }
        val resumableRecords = browserResumeStore.all()
        val retainedPartialNames = resumableRecords.map { ".${it.id}.part" }.toSet()
        directory.listFiles()
            ?.filter { it.isFile && it.name.startsWith(".") && it.name.endsWith(".part") && it.name !in retainedPartialNames }
            ?.forEach { it.delete() }
        resumableRecords.forEach { record ->
            val partial = File(directory, ".${record.id}.part")
            if (!partial.isFile || partial.length() < record.bytesDownloaded) {
                browserResumeStore.remove(record.id)
                partial.delete()
            } else {
                browserDownloads.add(BrowserDownloadUi(
                    id = record.id, url = record.url, fileName = record.fileName,
                    bytes = record.bytesDownloaded, totalBytes = record.totalBytes,
                    state = "Paused", mimeType = record.mimeType
                ))
            }
        }
    }
    internal val browserLibrary by lazy {
        BrowserLibraryStore(SharedPreferencesBrowserStore(getSharedPreferences("luo_browser_library", MODE_PRIVATE)))
    }

    internal fun registerBrowserWebView(view: WebView) {
        browserWebViews.add(view)
    }

    internal fun unregisterBrowserWebView(view: WebView) {
        browserWebViews.remove(view)
    }

    internal fun startBrowserDownload(url: String, contentDisposition: String?, mimeType: String?): String {
        val id = UUID.randomUUID().toString()
        val suggestedName = BrowserDownloadPolicy.fileNameFromContentDisposition(contentDisposition)
            ?: url.substringAfterLast('/').substringBefore('?')
        val activeCount = browserDownloads.count { it.state == "Downloading" }
        if (activeCount >= MAX_ACTIVE_DOWNLOADS) {
            browserDownloads.add(BrowserDownloadUi(id, url, BrowserDownloadPolicy.safeFileName(suggestedName),
                state = "Failed", error = "Luo Browser supports up to $MAX_ACTIVE_DOWNLOADS active downloads at once."))
            return id
        }
        browserDownloads.add(BrowserDownloadUi(id = id, url = url, fileName = BrowserDownloadPolicy.safeFileName(suggestedName)))
        launchResumableBrowserDownload(id, url, suggestedName, mimeType, null)
        return id
    }

    internal fun resumeBrowserDownload(id: String) {
        val item = browserDownloads.firstOrNull { it.id == id && it.state == "Paused" } ?: return
        val record = browserResumeStore.get(id) ?: run {
            updateBrowserDownload(id) { it.copy(state = "Failed", error = "The saved resume information is unavailable.") }
            return
        }
        if (browserDownloads.count { it.state == "Downloading" } >= MAX_ACTIVE_DOWNLOADS) {
            updateBrowserDownload(id) { it.copy(error = "Luo Browser supports up to $MAX_ACTIVE_DOWNLOADS active downloads at once.") }
            return
        }
        updateBrowserDownload(id) { it.copy(state = "Downloading", error = null) }
        launchResumableBrowserDownload(id, item.url, item.fileName, item.mimeType, record)
    }

    private fun launchResumableBrowserDownload(
        id: String,
        url: String,
        fileName: String,
        mimeType: String?,
        resume: BrowserDownloadResumeRecord?
    ) {
        val directory = browserDownloadDirectory()
        val job = lifecycleScope.launch {
            try {
                val result = BrowserResumableDownloadClient(directory, browserResumeStore).download(
                    id, url, fileName, mimeType, resume
                ) { written, total ->
                    runOnUiThread {
                        val index = browserDownloads.indexOfFirst { it.id == id && it.state == "Downloading" }
                        if (index >= 0) browserDownloads[index] = browserDownloads[index].copy(bytes = written, totalBytes = total)
                    }
                }
                updateBrowserDownload(id) { it.copy(state = "Completed", fileName = result.fileName,
                    bytes = result.bytesWritten, totalBytes = result.totalBytes, mimeType = result.mimeType, file = result.file, error = null) }
            } catch (_: CancellationException) {
                val saved = browserResumeStore.get(id)
                updateBrowserDownload(id) { it.copy(state = if (saved != null) "Paused" else "Cancelled",
                    bytes = saved?.bytesDownloaded ?: it.bytes, totalBytes = saved?.totalBytes ?: it.totalBytes) }
            } catch (error: Exception) {
                val saved = browserResumeStore.get(id)
                updateBrowserDownload(id) { it.copy(state = if (saved != null) "Paused" else "Failed",
                    bytes = saved?.bytesDownloaded ?: it.bytes, totalBytes = saved?.totalBytes ?: it.totalBytes,
                    error = error.message ?: "Download failed.") }
            } finally {
                downloadJobs.remove(id)
            }
        }
        downloadJobs[id] = job
    }

    private fun updateBrowserDownload(id: String, transform: (BrowserDownloadUi) -> BrowserDownloadUi) {
        val index = browserDownloads.indexOfFirst { it.id == id }
        if (index >= 0) browserDownloads[index] = transform(browserDownloads[index])
    }

    internal fun cancelBrowserDownload(id: String) {
        downloadJobs[id]?.cancel()
    }

    internal fun discardPausedBrowserDownload(id: String): Boolean {
        if (downloadJobs[id]?.isActive == true) return false
        val record = browserResumeStore.get(id) ?: return false
        return try {
            val directory = browserDownloadDirectory().canonicalFile
            val partial = File(directory, ".${record.id}.part")
            if (partial.canonicalFile.parentFile != directory) return false
            if (partial.exists() && !partial.delete()) return false
            browserResumeStore.remove(id)
            browserDownloads.removeAll { it.id == id && it.state == "Paused" }
            true
        } catch (_: Exception) { false }
    }

    internal fun openBrowserDownload(item: BrowserDownloadUi): Boolean {
        val file = item.file ?: return false
        return try {
            if (file.canonicalFile.parentFile != browserDownloadDirectory().canonicalFile) return false
            val uri = FileProvider.getUriForFile(this, "$packageName.provider", file)
            val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, item.mimeType)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(intent, "Open download"))
            true
        } catch (_: Exception) { false }
    }

    internal fun deleteBrowserDownload(item: BrowserDownloadUi): Boolean {
        val file = item.file ?: return false
        return try {
            if (file.canonicalFile.parentFile != browserDownloadDirectory().canonicalFile) return false
            if (!file.delete()) return false
            browserDownloads.removeAll { it.id == item.id }
            true
        } catch (_: Exception) { false }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        restoreBrowserDownloads()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(
                background = LuoPalette.background, surface = LuoPalette.surface,
                primary = LuoPalette.silverHighlight, onBackground = LuoPalette.text, onSurface = LuoPalette.text
            )) { LuoGlassBackdrop { LuoBrowserHome(this@BrowserActivity) } }
        }
    }

    override fun onPause() {
        browserWebViews.toList().forEach { it.onPause() }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        browserWebViews.toList().forEach { it.onResume() }
    }

    override fun onDestroy() {
        browserWebViews.toList().forEach { view ->
            view.stopLoading()
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
        }
        browserWebViews.clear()
        downloadJobs.values.toList().forEach { it.cancel() }
        downloadJobs.clear()
        super.onDestroy()
    }
}

@Composable
private fun LuoBrowserHome(activity: BrowserActivity) {
    val navigationController = remember { NavigationController() }
    val tabs = remember { mutableStateListOf(BrowserTab(1)) }
    var activeTabId by remember { mutableIntStateOf(1) }
    var nextTabId by remember { mutableIntStateOf(2) }
    var showTabs by remember { mutableStateOf(false) }
    var showPrivacy by remember { mutableStateOf(false) }
    var showLibrary by remember { mutableStateOf(false) }
    var showDownloads by remember { mutableStateOf(false) }
    var libraryMode by remember { mutableStateOf("Bookmarks") }
    var libraryRevision by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf("Luo Browser is ready. Enter a website or search term.") }
    val activeTab = tabs.firstOrNull { it.id == activeTabId } ?: tabs.first()
    val activeBookmarked = remember(activeTab.address, libraryRevision) { activity.browserLibrary.isBookmarked(activeTab.address) }
    val focusManager = LocalFocusManager.current

    fun updateTab(tab: BrowserTab, raw: String) {
        when (val intent = navigationController.prepare(raw)) {
            is NavigationIntent.OpenUrl -> {
                tab.searchGeneration++
                if (!intent.url.startsWith("https://", ignoreCase = true)) {
                    tab.error = "For this first browser build, only secure HTTPS websites are enabled."
                    notice = tab.error.orEmpty()
                    return
                }
                tab.error = null
                tab.addressInput = intent.url
                tab.address = intent.url
                tab.isLoading = true
                tab.progress = 0
                val view = tab.webView ?: createLuoWebView(activity, tab).also {
                    tab.webView = it
                    activity.registerBrowserWebView(it)
                }
                view.loadUrl(intent.url)
            }
            is NavigationIntent.Search -> {
                tab.error = null
                tab.addressInput = intent.query
                tab.address = "luo://search"
                tab.title = "Luo Search"
                tab.isLoading = true
                tab.progress = 0
                val generation = ++tab.searchGeneration
                val view = tab.webView ?: createLuoWebView(activity, tab).also {
                    tab.webView = it
                    activity.registerBrowserWebView(it)
                }
                fun renderSearchPage(
                    results: List<LuoSearchResult> = emptyList(),
                    loading: Boolean = false,
                    message: String? = null,
                    sourceLabel: String = "Luo's index",
                    notice: String? = null
                ) {
                    view.loadDataWithBaseURL(
                        "https://luo.local/",
                        LuoSearchPage.html(intent.query, results, loading, message, sourceLabel, notice),
                        "text/html",
                        "UTF-8",
                        null
                    )
                }
                renderSearchPage(loading = true)
                activity.lifecycleScope.launch {
                    val localResults = withContext(Dispatchers.Default) {
                        searchBrowserWebsiteCatalog(intent.query)
                    }
                    if (tab.searchGeneration != generation) return@launch
                    val localSource = "Luo's curated site directory"
                    val localNotice = "Luo Search is using its built-in ${browserWebsiteCatalogSize()}-site directory. Full-page web indexing is not connected yet."
                    if (BuildConfig.LUO_SEARCH_API_BASE_URL.isBlank()) {
                        tab.isLoading = false
                        tab.progress = 100
                        renderSearchPage(results = localResults, sourceLabel = localSource, notice = localNotice)
                        return@launch
                    }
                    renderSearchPage(
                        results = localResults,
                        sourceLabel = localSource,
                        notice = "Searching the built-in directory while checking Luo's full-page index."
                    )
                    try {
                        val remoteResults = withContext(Dispatchers.IO) {
                            LuoSearchClient.search(BuildConfig.LUO_SEARCH_API_BASE_URL, intent.query)
                        }
                        if (tab.searchGeneration != generation) return@launch
                        tab.isLoading = false
                        tab.progress = 100
                        if (remoteResults.isNotEmpty()) {
                            renderSearchPage(results = remoteResults, sourceLabel = "Luo's full-page index")
                        } else {
                            renderSearchPage(
                                results = localResults,
                                sourceLabel = localSource,
                                notice = if (localResults.isNotEmpty()) "No full-page matches were returned. Showing local directory matches." else "The full-page index returned no matches; the local directory also has no match for this query."
                            )
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        if (tab.searchGeneration != generation) return@launch
                        tab.isLoading = false
                        tab.progress = 100
                        renderSearchPage(
                            results = localResults,
                            sourceLabel = localSource,
                            notice = if (localResults.isNotEmpty()) "Luo's full-page index is unavailable. Showing local directory matches." else "Luo's full-page index is unavailable and no local directory match was found."
                        )
                    }
                }
            }
            is NavigationIntent.Reject -> {
                tab.searchGeneration++
                tab.error = intent.reason
                notice = intent.reason
            }
        }
        focusManager.clearFocus()
    }

    fun createTab() {
        if (tabs.size >= MAX_TABS) {
            notice = "You have reached the $MAX_TABS-tab limit."
            return
        }
        val tab = BrowserTab(nextTabId++)
        tabs.add(tab)
        activeTabId = tab.id
        showTabs = false
    }

    fun closeTab(tab: BrowserTab) {
        tab.searchGeneration++ // prevent a completed search from writing into a destroyed WebView
        tab.webView?.let { view ->
            activity.unregisterBrowserWebView(view)
            view.stopLoading()
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
        }
        tab.webView = null
        if (tabs.size == 1) {
            tab.address = ""
            tab.addressInput = ""
            tab.title = "New tab"
            tab.error = null
            tab.progress = 0
            tab.isLoading = false
        } else {
            val index = tabs.indexOf(tab)
            tabs.remove(tab)
            if (activeTabId == tab.id) activeTabId = tabs[(index - 1).coerceAtLeast(0)].id
        }
    }

    BackHandler(enabled = activeTab.webView?.canGoBack() == true) {
        activeTab.searchGeneration++
        activeTab.webView?.goBack()
    }

    LuoGlassBackdrop {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("LUO", color = BrowserText, fontSize = 13.sp, fontWeight = FontWeight.Black, letterSpacing = 5.sp)
                    Text("BROWSER", color = BrowserMuted, fontSize = 10.sp, letterSpacing = 3.sp)
                }
                IconButton(onClick = {
                    val url = activeTab.address
                    if (url.startsWith("https://", true)) {
                        if (activity.browserLibrary.isBookmarked(url)) activity.browserLibrary.removeBookmark(url)
                        else activity.browserLibrary.addBookmark(activeTab.title, url, System.currentTimeMillis())
                        libraryRevision++
                    }
                }, enabled = activeTab.address.startsWith("https://", true)) {
                    Icon(if (activeBookmarked) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
                        contentDescription = "Bookmark this page", tint = BrowserText)
                }
                IconButton(onClick = { libraryMode = "Bookmarks"; showLibrary = true; libraryRevision++ }) {
                    Icon(Icons.Rounded.History, contentDescription = "History and bookmarks", tint = BrowserText)
                }
                IconButton(onClick = { showDownloads = true }) {
                    Icon(Icons.Rounded.FileDownload, contentDescription = "Downloads", tint = BrowserText)
                }
                IconButton(onClick = { showPrivacy = !showPrivacy }) {
                    Icon(Icons.Rounded.Security, contentDescription = "Security information", tint = BrowserText)
                }
                IconButton(onClick = { showTabs = true }) {
                    Icon(Icons.Rounded.Tab, contentDescription = "Open tabs", tint = BrowserText)
                }
            }

            if (activeTab.address.isNotBlank() || activeTab.webView != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp)
                    .clip(RoundedCornerShape(19.dp))
                    .background(LuoThemeColor(Color(0xFF11141A)))
                    .border(1.dp, LuoThemeColor(Color(0x66C6C9CF)), RoundedCornerShape(19.dp))
                    .padding(horizontal = 13.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    if (activeTab.address.startsWith("https://")) Icons.Rounded.Lock else Icons.Rounded.Language,
                    contentDescription = if (activeTab.address.startsWith("https://")) "Secure connection" else "Address",
                    tint = BrowserAccent,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(Modifier.width(10.dp))
                BasicTextField(
                    value = activeTab.addressInput,
                    onValueChange = { activeTab.addressInput = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(color = BrowserText, fontSize = 14.sp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { updateTab(activeTab, activeTab.addressInput) }),
                    decorationBox = { inner ->
                        Box {
                            if (activeTab.addressInput.isEmpty()) {
                                Text("Search or enter HTTPS address", color = BrowserMuted, fontSize = 13.sp)
                            }
                            inner()
                        }
                    }
                )
                Text(
                    "GO",
                    color = BrowserAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.clip(CircleShape).clickable {
                        updateTab(activeTab, activeTab.addressInput)
                    }.padding(horizontal = 9.dp, vertical = 7.dp)
                )
            }
            }


            if (activeTab.isLoading || activeTab.progress in 1..99) {
                LinearProgressIndicator(
                    progress = { activeTab.progress.coerceIn(0, 100) / 100f },
                    modifier = Modifier.fillMaxWidth().padding(top = 5.dp),
                    color = BrowserAccent,
                    trackColor = LuoThemeColor(Color(0xFF252A31))
                )
            } else {
                Spacer(Modifier.height(5.dp))
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (activeTab.address.isBlank() || activeTab.webView == null) {
                    BrowserStartPage(
                        notice = notice,
                        onSearch = { query -> updateTab(activeTab, query) },
                        onOpenExample = { updateTab(activeTab, "https://www.wikipedia.org") },
                        onOpenSite = { url -> updateTab(activeTab, url) }
                    )
                } else {
                    key(activeTab.id, activeTab.webViewGeneration) {
                        AndroidView(
                            factory = { activeTab.webView ?: createLuoWebView(activity, activeTab).also {
                                activeTab.webView = it
                                activity.registerBrowserWebView(it)
                            } },
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                if (activeTab.error != null) {
                    Surface(
                        color = LuoThemeColor(Color(0xF216202D)),
                        shape = RoundedCornerShape(16.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0x66C6C9CF))),
                        modifier = Modifier.align(Alignment.BottomCenter).padding(14.dp).fillMaxWidth()
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            Text("Couldn't load this page", color = BrowserText, fontWeight = FontWeight.SemiBold)
                            Text(activeTab.error.orEmpty(), color = BrowserMuted, fontSize = 12.sp)
                            if (activeTab.address.startsWith("https://", true)) {
                                Text("RELOAD", color = BrowserAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.clickable {
                                        val retryAddress = activeTab.address
                                        activeTab.error = null
                                        updateTab(activeTab, retryAddress)
                                    }.padding(vertical = 5.dp))
                            }
                        }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth()
                    .background(LuoThemeColor(Color(0xF208090C)))
                    .navigationBarsPadding()
                    .border(1.dp, LuoThemeColor(Color(0x33858C96)), RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                BrowserAction(Icons.Rounded.ArrowBack, "Back", activeTab.webView?.canGoBack() == true) {
                    activeTab.searchGeneration++
                    activeTab.webView?.goBack()
                }
                BrowserAction(Icons.Rounded.ArrowForward, "Forward", activeTab.webView?.canGoForward() == true) {
                    activeTab.searchGeneration++
                    activeTab.webView?.goForward()
                }
                BrowserAction(Icons.Rounded.Refresh, if (activeTab.isLoading) "Stop" else "Refresh", activeTab.webView != null) {
                    activeTab.searchGeneration++
                    if (activeTab.isLoading) activeTab.webView?.stopLoading() else activeTab.webView?.reload()
                }
                Surface(
                    onClick = { showTabs = true },
                    shape = RoundedCornerShape(11.dp),
                    color = LuoThemeColor(Color(0xFF252A31))
                ) {
                    Text("${tabs.size}", color = BrowserText, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                }
                BrowserAction(Icons.Rounded.Share, "Share page", activeTab.address.startsWith("https://", true)) {
                    if (!LuoShare.shareText(
                            activity,
                            listOf(activeTab.title, activeTab.address).filter { it.isNotBlank() }.joinToString("\n"),
                            activeTab.title,
                            "Share page"
                        )
                    ) {
                        notice = "This page couldn't be shared."
                    }
                }
                BrowserAction(Icons.Rounded.Add, "New tab", true, ::createTab)
            }
        }

        if (showPrivacy) {
            Dialog(onDismissRequest = { showPrivacy = false }) {
                Surface(
                    color = BrowserPanel,
                    shape = RoundedCornerShape(24.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0x66C6C9CF)))
                ) {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Connection & site security", color = BrowserText, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Luo Browser uses Android System WebView in this first working build. HTTPS is required and certificate errors are blocked. File access, content-provider access, mixed content, third-party cookies, site permissions and native JavaScript bridges are disabled. Downloads use a separate HTTPS-only transfer and do not reuse website cookies or credentials.",
                            color = BrowserMuted,
                            fontSize = 12.sp
                        )
                        Text("This is a secure starting configuration, not a claim that all websites or the renderer are vulnerability-free.", color = BrowserMuted, fontSize = 11.sp)
                        Text("Close", color = BrowserAccent, fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.End).clickable { showPrivacy = false }.padding(8.dp))
                    }
                }
            }
        }


        if (showLibrary) {
            val entries = remember(libraryRevision, libraryMode, showLibrary) {
                if (libraryMode == "Bookmarks") activity.browserLibrary.bookmarks() else activity.browserLibrary.history()
            }
            Dialog(onDismissRequest = { showLibrary = false }) {
                Surface(
                    color = BrowserPanel,
                    shape = RoundedCornerShape(24.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0x66C6C9CF)))
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Your library", color = BrowserText, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                                Text("Saved on this device", color = BrowserMuted, fontSize = 11.sp)
                            }
                            if (libraryMode == "History") {
                                IconButton(onClick = { activity.browserLibrary.clearHistory(); libraryRevision++ }) {
                                    Icon(Icons.Rounded.DeleteSweep, contentDescription = "Clear history", tint = BrowserMuted)
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Bookmarks", "History").forEach { mode ->
                                Surface(
                                    onClick = { libraryMode = mode; libraryRevision++ },
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (libraryMode == mode) LuoThemeColor(Color(0xFF3A3D43)) else LuoThemeColor(Color(0xFF11141A))
                                ) {
                                    Text(mode, color = if (libraryMode == mode) BrowserText else BrowserMuted,
                                        fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 15.dp, vertical = 9.dp))
                                }
                            }
                        }
                        if (entries.isEmpty()) {
                            Text(if (libraryMode == "Bookmarks") "Your saved pages will appear here." else "Pages you visit will appear here.",
                                color = BrowserMuted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 28.dp))
                        } else {
                            LazyColumn(
                                modifier = Modifier.heightIn(max = 440.dp),
                                verticalArrangement = Arrangement.spacedBy(7.dp)
                            ) {
                                items(entries, key = { item ->
                                    when (item) {
                                        is BrowserBookmark -> "bookmark:${item.url}"
                                        is BrowserVisit -> "history:${item.id}"
                                        else -> item.toString()
                                    }
                                }) { item ->
                                    val title = when (item) {
                                        is BrowserBookmark -> item.title
                                        is BrowserVisit -> item.title
                                        else -> ""
                                    }
                                    val url = when (item) {
                                        is BrowserBookmark -> item.url
                                        is BrowserVisit -> item.url
                                        else -> ""
                                    }
                                    Row(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
                                            .background(LuoThemeColor(Color(0xFF11141A)))
                                            .clickable {
                                                updateTab(activeTab, url)
                                                showLibrary = false
                                            }
                                            .padding(11.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(if (libraryMode == "Bookmarks") Icons.Rounded.Bookmark else Icons.Rounded.Language,
                                            null, tint = BrowserAccent)
                                        Spacer(Modifier.width(9.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(title, color = BrowserText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(url, color = BrowserMuted, fontSize = 10.sp,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        if (item is BrowserBookmark) {
                                            Icon(Icons.Rounded.Close, contentDescription = "Remove bookmark", tint = BrowserMuted,
                                                modifier = Modifier.clickable {
                                                    activity.browserLibrary.removeBookmark(item.url)
                                                    libraryRevision++
                                                }.padding(7.dp))
                                        }
                                    }
                                }
                            }
                        }
                        Text("Done", color = BrowserAccent, fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.align(Alignment.End).clickable { showLibrary = false }.padding(8.dp))
                    }
                }
            }
        }

        if (showDownloads) {
            Dialog(onDismissRequest = { showDownloads = false }) {
                Surface(
                    color = BrowserPanel,
                    shape = RoundedCornerShape(24.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0x66C6C9CF)))
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Downloads", color = BrowserText, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                                Text("Stored in Luo Browser on this device", color = BrowserMuted, fontSize = 11.sp)
                            }
                            Text("Done", color = BrowserAccent, modifier = Modifier.clickable { showDownloads = false }.padding(8.dp))
                        }
                        Text("HTTPS only • up to 512 MB per file • no website cookies are forwarded. Paused downloads can resume when you reopen Luo Browser.",
                            color = BrowserMuted, fontSize = 10.sp)
                        if (activity.browserDownloads.isEmpty()) {
                            Text("Your downloaded files will appear here.", color = BrowserMuted, fontSize = 13.sp,
                                modifier = Modifier.padding(vertical = 28.dp))
                        } else {
                            LazyColumn(modifier = Modifier.heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(activity.browserDownloads, key = { it.id }) { item ->
                                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
                                        .background(LuoThemeColor(Color(0xFF11141A))).padding(11.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Column(Modifier.weight(1f)) {
                                                Text(item.fileName, color = BrowserText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                val progressText = if (item.totalBytes != null && item.totalBytes > 0) {
                                                    " • ${item.bytes / 1024} / ${item.totalBytes / 1024} KB"
                                                } else if (item.bytes > 0) " • ${item.bytes / 1024} KB" else ""
                                                Text(item.state + progressText, color = BrowserMuted, fontSize = 10.sp)
                                            }
                                            if (item.state == "Downloading") {
                                                Icon(Icons.Rounded.Close, contentDescription = "Cancel download", tint = BrowserMuted,
                                                    modifier = Modifier.clickable { activity.cancelBrowserDownload(item.id) }.padding(7.dp))
                                            } else if (item.state == "Paused") {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Text("RESUME", color = BrowserAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.clickable { activity.resumeBrowserDownload(item.id) }.padding(7.dp))
                                                    Icon(Icons.Rounded.DeleteSweep, contentDescription = "Discard paused download", tint = BrowserMuted,
                                                        modifier = Modifier.clickable {
                                                            if (!activity.discardPausedBrowserDownload(item.id)) notice = "The paused download could not be discarded."
                                                        }.padding(7.dp))
                                                }
                                            } else if (item.state == "Completed") {
                                                Row(verticalAlignment = Alignment.CenterVertically) {
                                                    Text("OPEN", color = BrowserAccent, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.clickable { if (!activity.openBrowserDownload(item)) notice = "No app can open this file type." }.padding(7.dp))
                                                    Icon(Icons.Rounded.DeleteSweep, contentDescription = "Delete downloaded file", tint = BrowserMuted,
                                                        modifier = Modifier.clickable { if (!activity.deleteBrowserDownload(item)) notice = "The downloaded file could not be deleted." }.padding(7.dp))
                                                }
                                            }
                                        }
                                        if (item.state == "Downloading") {
                                            val fraction = item.totalBytes?.takeIf { it > 0 }?.let { (item.bytes.toFloat() / it).coerceIn(0f, 1f) }
                                            if (fraction == null) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = BrowserAccent)
                                            else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth(), color = BrowserAccent)
                                        }
                                        item.error?.let { Text(it, color = LuoThemeColor(Color(0xFFFFA7A7)), fontSize = 10.sp) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (showTabs) {
            Dialog(onDismissRequest = { showTabs = false }) {
                Surface(
                    color = BrowserPanel,
                    shape = RoundedCornerShape(24.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0x66C6C9CF)))
                ) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Your tabs", color = BrowserText, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                                Text("${tabs.size} open", color = BrowserMuted, fontSize = 11.sp)
                            }
                            Text("+ New", color = BrowserAccent, fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { createTab() }.padding(8.dp))
                        }
                        LazyColumn(
                            modifier = Modifier.heightIn(max = 420.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(tabs, key = { it.id }) { tab ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                        .background(if (tab.id == activeTabId) LuoThemeColor(Color(0xFF252A31)) else LuoThemeColor(Color(0xFF11141A)))
                                        .clickable { activeTabId = tab.id; showTabs = false }
                                        .padding(11.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Rounded.Language, null, tint = BrowserAccent)
                                    Spacer(Modifier.width(9.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(tab.title, color = BrowserText, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(tab.address.ifBlank { "New tab" }, color = BrowserMuted, fontSize = 10.sp,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    Icon(Icons.Rounded.Close, contentDescription = "Close tab", tint = BrowserMuted,
                                        modifier = Modifier.clickable { closeTab(tab) }.padding(7.dp))
                                }
                            }
                        }
                        Text("Done", color = BrowserMuted, modifier = Modifier.align(Alignment.End)
                            .clickable { showTabs = false }.padding(8.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun BrowserStartPage(
    notice: String,
    onSearch: (String) -> Unit,
    onOpenExample: () -> Unit,
    onOpenSite: (String) -> Unit
) {
    var query by remember { mutableStateOf("") }
    val focusManager = LocalFocusManager.current

    fun submitSearch() {
        val value = query.trim()
        if (value.isNotEmpty()) {
            onSearch(value)
            focusManager.clearFocus()
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(54.dp))
        Image(
            painter = painterResource(R.drawable.luo_browser_wordmark),
            contentDescription = "LUO liquid-chrome wordmark",
            modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            contentScale = ContentScale.Fit
        )
        Text(
            "SEARCH THE WEB",
            color = BrowserMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 4.sp
        )
        Spacer(Modifier.height(27.dp))
        Surface(
            color = LuoThemeColor(Color(0xFF11141A)),
            shape = CircleShape,
            border = androidx.compose.foundation.BorderStroke(1.dp, LuoThemeColor(Color(0xFF858C96))),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                Modifier.padding(start = 17.dp, end = 8.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Search, contentDescription = "Search", tint = BrowserMuted,
                    modifier = Modifier.size(21.dp))
                Spacer(Modifier.width(12.dp))
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(color = BrowserText, fontSize = 15.sp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submitSearch() }, onGo = { submitSearch() }),
                    decorationBox = { inner ->
                        Box {
                            if (query.isEmpty()) {
                                Text("Search or enter a website", color = BrowserMuted, fontSize = 14.sp)
                            }
                            inner()
                        }
                    }
                )
                IconButton(onClick = { submitSearch() }) {
                    Icon(Icons.Rounded.Search, contentDescription = "Submit search", tint = BrowserAccent)
                }
            }
        }
        Spacer(Modifier.height(13.dp))
        Text(
            "First-party search. Built around the LUO experience.",
            color = BrowserMuted,
            fontSize = 11.sp
        )
        Spacer(Modifier.height(30.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("QUICK ACCESS", color = BrowserMuted, fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold, letterSpacing = 2.sp)
            Spacer(Modifier.weight(1f))
            Text("Try Wikipedia", color = BrowserAccent, fontSize = 11.sp,
                modifier = Modifier.clickable(onClick = onOpenExample).padding(6.dp))
        }
        Spacer(Modifier.height(8.dp))
        BrowserWebsiteDirectory(onOpenSite = onOpenSite)
        Spacer(Modifier.height(18.dp))
        Text(notice, color = BrowserMuted, fontSize = 10.sp, lineHeight = 15.sp,
            modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(18.dp))
        Text("LUO SEARCH  •  FIRST-PARTY WEB DISCOVERY", color = BrowserMuted.copy(alpha = 0.72f),
            fontSize = 9.sp, letterSpacing = 1.4.sp)
        Spacer(Modifier.height(22.dp))
    }
}

private fun createLuoWebView(activity: BrowserActivity, tab: BrowserTab): WebView {
    return WebView(activity).apply {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            setGeolocationEnabled(false)
            mediaPlaybackRequiresUserGesture = true
            cacheMode = WebSettings.LOAD_DEFAULT
            safeBrowsingEnabled = true
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)

        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (!uri.scheme.equals("https", ignoreCase = true) || !uri.userInfo.isNullOrEmpty()) {
                    tab.error = "This navigation was blocked. Luo Browser currently allows HTTPS websites only."
                    return true
                }
                val previous = view.url
                if (request.isRedirect && previous?.startsWith("https://", true) == true &&
                    !uri.scheme.equals("https", true)) {
                    tab.error = "An insecure HTTPS-to-HTTP redirect was blocked."
                    return true
                }
                return false
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (url.startsWith("https://luo.local/", true)) {
                    tab.address = "luo://search"
                    tab.title = "Luo Search"
                    tab.isLoading = true
                    tab.progress = 0
                    return
                }
                if (!url.startsWith("https://", true)) {
                    view.stopLoading()
                    tab.error = "A non-HTTPS page was blocked."
                    tab.isLoading = false
                    return
                }
                tab.error = null
                tab.isLoading = true
                tab.progress = 0
                tab.address = url
                tab.addressInput = url
            }

            override fun onPageFinished(view: WebView, url: String) {
                tab.isLoading = false
                tab.progress = 100
                if (url.startsWith("https://luo.local/", true)) {
                    tab.address = "luo://search"
                    tab.title = "Luo Search"
                    return
                }
                tab.address = view.url ?: url
                tab.addressInput = tab.address
                tab.title = view.title?.take(120)?.ifBlank { null } ?: tab.address
                activity.browserLibrary.recordVisit(tab.title, tab.address, System.currentTimeMillis())
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    tab.isLoading = false
                    tab.error = "Network error: ${error.description}"
                }
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame && response.statusCode >= 400) {
                    tab.isLoading = false
                    tab.error = "The website returned HTTP ${response.statusCode}."
                }
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                handler.cancel()
                tab.isLoading = false
                tab.error = "The site's TLS certificate could not be verified. The connection was cancelled."
            }

            override fun onSafeBrowsingHit(
                view: WebView,
                request: WebResourceRequest,
                threatType: Int,
                callback: SafeBrowsingResponse
            ) {
                callback.backToSafety(true)
                tab.isLoading = false
                tab.error = "Android Safe Browsing blocked a potentially dangerous page."
            }

            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                (view.parent as? ViewGroup)?.removeView(view)
                activity.unregisterBrowserWebView(view)
                tab.webView = null
                tab.webViewGeneration++
                tab.isLoading = false
                tab.progress = 0
                tab.error = "The web renderer stopped unexpectedly. Reload the page to restart it."
                view.destroy()
                return true
            }
        }

        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                tab.progress = newProgress.coerceIn(0, 100)
                tab.isLoading = newProgress < 100
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                if (!title.isNullOrBlank()) tab.title = title.take(120)
            }

            override fun onPermissionRequest(request: android.webkit.PermissionRequest) {
                request.deny()
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: android.webkit.GeolocationPermissions.Callback
            ) {
                callback.invoke(origin, false, false)
            }

            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: android.webkit.ValueCallback<Array<Uri>>?,
                fileChooserParams: FileChooserParams?
            ): Boolean = false

            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean = false
        }
        setDownloadListener { url, _, contentDisposition, mimeType, _ ->
            activity.startBrowserDownload(url, contentDisposition, mimeType)
        }
    }
}

@Composable
private fun BrowserAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(icon, contentDescription = label, tint = if (enabled) BrowserText else BrowserMuted.copy(alpha = 0.35f))
    }
}
