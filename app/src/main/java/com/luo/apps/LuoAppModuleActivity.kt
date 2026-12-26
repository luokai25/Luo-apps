package com.luo.apps

import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import java.io.ByteArrayInputStream

class LuoAppModuleActivity : ComponentActivity() {
    companion object { const val EXTRA_MODULE_ID = "luo_module_id" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val moduleId = intent.getStringExtra(EXTRA_MODULE_ID).orEmpty()
        val module = LuoAppModuleStore.get(this, moduleId)
        if (module == null) {
            finish()
            return
        }
        val assetLoader = WebViewAssetLoader.Builder()
            .setDomain("$moduleId.appassets.androidplatform.net")
            .addPathHandler("/modules/", WebViewAssetLoader.InternalStoragePathHandler(this, LuoAppModuleStore.moduleDirectory(this)))
            .build()
        setContent {
            var webView by remember { mutableStateOf<WebView?>(null) }
            var canGoBack by remember { mutableStateOf(false) }
            BackHandler(enabled = canGoBack) { webView?.goBack() }
            MaterialTheme(colorScheme = darkColorScheme(
                background = LuoPalette.background,
                surface = LuoPalette.surface,
                primary = LuoPalette.silverHighlight,
                onBackground = LuoPalette.text,
                onSurface = LuoPalette.text
            )) { LuoGlassBackdrop {
                Column(Modifier.fillMaxSize().background(Color.Transparent)) {
                    Row(
                        Modifier.fillMaxWidth().background(LuoPalette.upper).padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { finish() }) {
                            Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(module.name, color = Color.White, style = MaterialTheme.typography.titleMedium)
                            Text("Luo App Module • v${module.version}", color = LuoThemeColor(Color(0xFF9CA9B8)), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { context ->
                            WebView(context).apply {
                                setBackgroundColor(AndroidColor.rgb(8, 9, 12))
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                settings.allowFileAccessFromFileURLs = false
                                settings.allowUniversalAccessFromFileURLs = false
                                settings.javaScriptCanOpenWindowsAutomatically = false
                                settings.setSupportMultipleWindows(false)
                                settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                settings.safeBrowsingEnabled = true
                                // Module updates reuse the same origin; bypass cached assets so a newly
                                // installed version cannot accidentally render stale HTML/CSS/JS.
                                settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
                                settings.setGeolocationEnabled(false)
                                settings.mediaPlaybackRequiresUserGesture = true
                                webViewClient = object : WebViewClient() {
                                    private fun isModuleUrl(uri: Uri): Boolean =
                                        uri.scheme == "https" &&
                                            uri.host == "$moduleId.appassets.androidplatform.net" &&
                                            uri.path.orEmpty().startsWith("/modules/$moduleId/")

                                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                        val uri = request.url
                                        if (!isModuleUrl(uri)) {
                                            return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(ByteArray(0)))
                                        }
                                        val response = assetLoader.shouldInterceptRequest(uri) ?: return WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
                                        val headers = (response.responseHeaders ?: emptyMap()).toMutableMap()
                                        headers["Cache-Control"] = "no-store, max-age=0"
                                        headers["X-Content-Type-Options"] = "nosniff"
                                        if (response.mimeType == "text/html") {
                                            headers["Content-Security-Policy"] = "default-src 'self' data:; img-src 'self' data: blob:; media-src 'self' data: blob:; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; font-src 'self' data:; connect-src 'none'; worker-src 'none'; manifest-src 'none'; object-src 'none'; frame-src 'none'; frame-ancestors 'none'; form-action 'none'; base-uri 'none'"
                                        }
                                        return WebResourceResponse(response.mimeType, response.encoding, response.statusCode, response.reasonPhrase, headers, response.data)
                                    }

                                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                        !isModuleUrl(request.url)
                                }
                                webView = this
                                loadUrl("https://$moduleId.appassets.androidplatform.net/modules/$moduleId/${module.entry}")
                            }
                        },
                        update = { canGoBack = it.canGoBack() }
                    )
                }
            }
            DisposableEffect(Unit) {
                onDispose { webView?.destroy(); webView = null }
            }
        }
    }
}
}
