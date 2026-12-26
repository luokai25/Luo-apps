package com.luo.apps

import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

private val BrowserBg = LuoPalette.background
private val BrowserText = LuoPalette.text
private val BrowserMuted = LuoPalette.muted

class VaultBrowserActivity : ComponentActivity() {
    private var browserView: WebView? = null
    private var needsReauthentication = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(background = BrowserBg, surface = LuoPalette.surface, primary = BrowserText)) {
                VaultBrowserScreen(
                    onBack = { finish() },
                    onWebViewCreated = { browserView = it }
                )
            }
        }
    }

    override fun onStop() {
        super.onStop()
        clearPrivateSession()
        if (!isChangingConfigurations) needsReauthentication = true
    }

    override fun onResume() {
        super.onResume()
        if (needsReauthentication) {
            needsReauthentication = false
            if (AppLockPrefs.hasPin(this) || AppLockPrefs.isEnabled(this)) {
                startActivity(android.content.Intent(this, AppLockActivity::class.java).putExtra(AppLockActivity.EXTRA_TARGET, VaultBrowserActivity::class.java.simpleName))
                finish()
            }
        }
    }

    override fun onDestroy() {
        clearPrivateSession()
        browserView?.apply {
            stopLoading()
            destroy()
        }
        browserView = null
        super.onDestroy()
    }

    private fun clearPrivateSession() {
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
            WebStorage.getInstance().deleteAllData()
            browserView?.apply {
                stopLoading()
                clearHistory()
                clearCache(true)
                clearFormData()
                loadUrl("about:blank")
            }
        }
    }
}

@Composable
private fun VaultBrowserScreen(
    onBack: () -> Unit,
    onWebViewCreated: (WebView) -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var address by remember { mutableStateOf("") }
    var pageTitle by remember { mutableStateOf("Private browsing") }
    var status by remember { mutableStateOf("No history · Cookies cleared when you leave") }
    var loading by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var javaScriptEnabled by remember { mutableStateOf(false) }
    var webView by remember { mutableStateOf<WebView?>(null) }

    fun navigate(raw: String) {
        val value = raw.trim()
        if (value.isBlank()) return
        val candidate = if (value.contains("://")) value else if (value.contains(" ") || !value.contains(".")) {
            "https://duckduckgo.com/?q=" + Uri.encode(value)
        } else "https://$value"
        val uri = runCatching { Uri.parse(candidate) }.getOrNull()
        if (uri == null || uri.scheme?.lowercase() !in setOf("https", "http") || uri.host.isNullOrBlank()) {
            status = "Only valid web addresses are allowed."
            return
        }
        address = uri.toString()
        status = if (uri.scheme == "https") "Encrypted HTTPS connection" else "Warning · this site uses unencrypted HTTP"
        webView?.loadUrl(uri.toString())
    }

    LuoGlassBackdrop {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 14.dp)) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Rounded.ArrowBack, "Back to Vault", tint = BrowserText) }
                Column(Modifier.weight(1f).padding(start = 5.dp)) {
                    Text("PRIVATE BROWSER", color = BrowserText, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.8.sp)
                    Text(pageTitle, color = BrowserMuted, fontSize = 10.sp, maxLines = 1)
                }
                IconButton(onClick = {
                    javaScriptEnabled = !javaScriptEnabled
                    webView?.settings?.javaScriptEnabled = javaScriptEnabled
                    webView?.reload()
                    status = if (javaScriptEnabled) "JavaScript enabled for this session" else "JavaScript disabled"
                }) {
                    Icon(Icons.Rounded.Code, "Toggle JavaScript", tint = if (javaScriptEnabled) BrowserText else BrowserMuted)
                }
            }
            LuoGlassPanel(Modifier.fillMaxWidth(), radius = 18.dp) {
                Row(Modifier.padding(horizontal = 9.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = address,
                        onValueChange = { address = it },
                        modifier = Modifier.weight(1f),
                        singleLine = true,
                        placeholder = { Text("Search or enter a website", color = BrowserMuted, fontSize = 12.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onGo = { navigate(address) }),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = BrowserText, unfocusedTextColor = BrowserText,
                            focusedBorderColor = LuoThemeColor(Color(0x55FFFFFF)), unfocusedBorderColor = Color.Transparent,
                            cursorColor = BrowserText
                        )
                    )
                    IconButton(onClick = { navigate(address) }) { Icon(Icons.Rounded.Search, "Go", tint = BrowserText) }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { webView?.takeIf { it.canGoBack() }?.goBack() }, enabled = webView?.canGoBack() == true) {
                    Icon(Icons.Rounded.ArrowBack, "Previous page", tint = BrowserText)
                }
                IconButton(onClick = { webView?.takeIf { it.canGoForward() }?.goForward() }, enabled = webView?.canGoForward() == true) {
                    Icon(Icons.Rounded.ArrowForward, "Next page", tint = BrowserText)
                }
                IconButton(onClick = { webView?.reload() }, enabled = webView != null) { Icon(Icons.Rounded.Refresh, "Reload", tint = BrowserText) }
                Spacer(Modifier.weight(1f))
                Text(if (javaScriptEnabled) "JS ON" else "JS OFF", color = BrowserMuted, fontSize = 9.sp, letterSpacing = 1.sp)
            }
            if (loading) LinearProgressIndicator(progress = progress / 100f, modifier = Modifier.fillMaxWidth(), color = BrowserText)
            AndroidView(
                factory = { viewContext ->
                    WebView(viewContext).apply {
                        settings.apply {
                            javaScriptEnabled = false
                            domStorageEnabled = false
                            databaseEnabled = false
                            cacheMode = WebSettings.LOAD_NO_CACHE
                            saveFormData = false
                            @Suppress("DEPRECATION")
                            setSavePassword(false)
                            allowFileAccess = false
                            allowContentAccess = false
                            allowFileAccessFromFileURLs = false
                            allowUniversalAccessFromFileURLs = false
                            javaScriptCanOpenWindowsAutomatically = false
                            setSupportMultipleWindows(false)
                            mediaPlaybackRequiresUserGesture = true
                            setGeolocationEnabled(false)
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            if (android.os.Build.VERSION.SDK_INT >= 26) safeBrowsingEnabled = true
                        }
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                        setDownloadListener { _, _, _, _, _ ->
                            Toast.makeText(context, "Downloads are disabled in Private Browser. Use Luo Files for downloads.", Toast.LENGTH_LONG).show()
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val scheme = request.url.scheme?.lowercase()
                                if (scheme == "https" || scheme == "http") return false
                                status = "Blocked unsupported link type."
                                return true
                            }

                            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                loading = true
                                if (!url.isNullOrBlank()) address = url
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                loading = false
                                if (!url.isNullOrBlank()) {
                                    address = url
                                    pageTitle = view.title?.take(64)?.ifBlank { "Private browsing" } ?: "Private browsing"
                                    status = if (url.startsWith("https://", true)) "Encrypted HTTPS · session only" else "Warning · unencrypted HTTP"
                                }
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView, newProgress: Int) {
                                progress = newProgress
                                loading = newProgress < 100
                            }
                        }
                        webView = this
                        onWebViewCreated(this)
                    }
                },
                modifier = Modifier.weight(1f).fillMaxWidth()
            )
            Text(status, color = BrowserMuted, fontSize = 10.sp, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
        }
    }
}
