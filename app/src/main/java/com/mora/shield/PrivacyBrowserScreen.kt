package com.mora.shield

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.ByteArrayInputStream

// =====================================================
// Browser Privasi: WebView tanpa riwayat persisten,
// cookie pihak ketiga mati, pelacak umum diblokir,
// http ditingkatkan ke https, dan semua data sesi
// dibersihkan saat layar ditutup.
// =====================================================

private val TRACKER_DOMAINS = listOf(
    "google-analytics.com", "googletagmanager.com", "doubleclick.net",
    "connect.facebook.net", "facebook.net", "analytics.twitter.com",
    "hotjar.com", "mixpanel.com", "segment.io", "segment.com",
    "amplitude.com", "scorecardresearch.com", "quantserve.com",
    "adservice.google.com", "pagead2.googlesyndication.com",
    "amazon-adsystem.com", "criteo.com", "taboola.com", "outbrain.com",
    "mc.yandex.ru", "bat.bing.com", "clarity.ms", "fullstory.com",
    "mouseflow.com", "smartlook.com", "loggly.com", "sentry.io",
    "bugsnag.com", "newrelic.com", "nr-data.net", "demdex.net",
    "adsrvr.org", "adnxs.com", "rubiconproject.com", "pubmatic.com",
    "openx.net", "casalemedia.com", "sharethrough.com", "teads.tv"
)

private const val DESKTOP_UA =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PrivacyBrowserScreen() {
    val context = LocalContext.current
    var urlInput by remember { mutableStateOf("https://duckduckgo.com") }
    var currentUrl by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf(0) }
    var jsOn by remember { mutableStateOf(true) }
    var desktopMode by remember { mutableStateOf(false) }
    var blockedCount by remember { mutableStateOf(0) }
    var webView by remember { mutableStateOf<WebView?>(null) }
    var status by remember { mutableStateOf("") }

    fun clearSession(wv: WebView?) {
        wv?.clearCache(true)
        wv?.clearHistory()
        wv?.clearFormData()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        android.webkit.WebStorage.getInstance().deleteAllData()
    }

    DisposableEffect(Unit) {
        onDispose {
            clearSession(webView)
            webView?.destroy()
        }
    }

    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Browser Privasi", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            "Tanpa riwayat tersimpan · cookie pihak ketiga mati · $blockedCount pelacak diblokir sesi ini · data dibersihkan saat keluar.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                urlInput, { urlInput = it },
                label = { Text("Alamat web") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(onClick = {
                var u = urlInput.trim()
                if (!u.contains("://")) u = if (u.contains(".") && !u.contains(" ")) "https://$u" else "https://duckduckgo.com/?q=" + Uri.encode(u)
                webView?.loadUrl(u)
            }) { Text("Buka") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = { if (webView?.canGoBack() == true) webView?.goBack() }) { Text("‹") }
            OutlinedButton(onClick = { if (webView?.canGoForward() == true) webView?.goForward() }) { Text("›") }
            OutlinedButton(onClick = { webView?.reload() }) { Text("Muat ulang") }
            OutlinedButton(onClick = {
                clearSession(webView)
                blockedCount = 0
                status = "Data sesi dibersihkan."
                webView?.loadUrl("about:blank")
            }) { Text("Hapus data") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("JavaScript", style = MaterialTheme.typography.bodySmall)
                Switch(checked = jsOn, onCheckedChange = {
                    jsOn = it
                    webView?.settings?.javaScriptEnabled = it
                    webView?.reload()
                })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Mode desktop", style = MaterialTheme.typography.bodySmall)
                Switch(checked = desktopMode, onCheckedChange = {
                    desktopMode = it
                    webView?.settings?.userAgentString = if (it) DESKTOP_UA else null
                    webView?.reload()
                })
            }
        }
        if (progress in 1..99) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        }
        if (currentUrl.isNotBlank()) {
            Text(currentUrl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        AndroidView(
            modifier = Modifier.fillMaxWidth().weight(1f),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = jsOn
                    settings.domStorageEnabled = true
                    settings.cacheMode = WebSettings.LOAD_NO_CACHE
                    settings.safeBrowsingEnabled = true
                    settings.loadsImagesAutomatically = true
                    settings.mediaPlaybackRequiresUserGesture = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                            val host = request.url.host ?: return null
                            if (TRACKER_DOMAINS.any { host == it || host.endsWith(".$it") }) {
                                blockedCount++
                                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                            }
                            return null
                        }

                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val u = request.url
                            if (u.scheme == "http" && u.host != "127.0.0.1" && u.host != "localhost") {
                                view.loadUrl(u.buildUpon().scheme("https").build().toString())
                                return true
                            }
                            return false
                        }

                        override fun onPageFinished(view: WebView, url: String) {
                            currentUrl = url
                            if (url != "about:blank") urlInput = url
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView, newProgress: Int) {
                            progress = newProgress
                        }
                    }
                    setDownloadListener { url, _, contentDisposition, mimeType, _ ->
                        runCatching {
                            val req = DownloadManager.Request(Uri.parse(url))
                            req.setMimeType(mimeType)
                            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                            req.setDestinationInExternalPublicDir(
                                Environment.DIRECTORY_DOWNLOADS,
                                android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType)
                            )
                            (ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(req)
                            status = "Unduhan dimulai (folder Download)."
                        }.onFailure { status = "Unduhan gagal: ${it.message}" }
                    }
                    webView = this
                    loadUrl(urlInput)
                }
            }
        )
    }
}
