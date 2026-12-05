package com.mora.shield

import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import kotlin.concurrent.thread

// =====================================================
// Browser Privasi (rute 35) — dua mesin:
// WebView (Chromium) dan GeckoView (Firefox).
// Sesi dipertahankan saat keluar menu (BrowserSessionHolder);
// hanya dibersihkan lewat tombol Hapus data.
// =====================================================

private val TRACKER_DOMAINS = listOf(
    "doubleclick.net", "googlesyndication.com", "google-analytics.com",
    "googletagmanager.com", "facebook.net", "connect.facebook.net",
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

private fun orbotInstalled(context: Context): Boolean =
    try {
        context.packageManager.getPackageInfo("org.torproject.android", 0)
        true
    } catch (_: Exception) {
        false
    }

private fun orbotRunning(): Boolean = try {
    java.net.Socket().use { s ->
        s.connect(java.net.InetSocketAddress("127.0.0.1", 9050), 1500)
        true
    }
} catch (_: Exception) {
    false
}

@Composable
fun PrivacyBrowserScreen() {
    val context = LocalContext.current
    // Mesin: 0 = WebView (Chromium), 1 = GeckoView (Firefox, mendukung ekstensi)
    var engine by remember {
        mutableStateOf(
            context.getSharedPreferences("mora_browser", Context.MODE_PRIVATE).getInt("engine", 0)
        )
    }
    var torOn by remember {
        mutableStateOf(
            context.getSharedPreferences("mora_browser", Context.MODE_PRIVATE).getBoolean("tor", false)
        )
    }
    var torStatus by remember { mutableStateOf("") }
    var orbotOk by remember { mutableStateOf(false) }
    var orbotUp by remember { mutableStateOf(false) }

    LaunchedEffect(torOn) {
        if (torOn) {
            torStatus = "Memeriksa Orbot…"
            thread {
                orbotOk = orbotInstalled(context)
                orbotUp = orbotOk && orbotRunning()
                torStatus = when {
                    !orbotOk -> "Orbot belum terpasang — pasang dulu, lalu nyalakan Tor di Orbot."
                    !orbotUp -> "Orbot terpasang tapi belum berjalan — buka Orbot dan nyalakan Tor."
                    engine == 1 -> "Orbot berjalan. Untuk GeckoView, aktifkan Mode VPN di Orbot agar semua lalu lintas lewat Tor."
                    else -> "Orbot berjalan — WebView lewat Tor (SOCKS5 127.0.0.1:9050)."
                }
            }
        } else {
            torStatus = ""
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (!Store.browserFullscreen) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            androidx.compose.material3.FilterChip(
                selected = engine == 0,
                onClick = {
                    engine = 0
                    context.getSharedPreferences("mora_browser", Context.MODE_PRIVATE).edit().putInt("engine", 0).apply()
                },
                label = { Text("WebView") }
            )
            androidx.compose.material3.FilterChip(
                selected = engine == 1,
                onClick = {
                    engine = 1
                    context.getSharedPreferences("mora_browser", Context.MODE_PRIVATE).edit().putInt("engine", 1).apply()
                },
                label = { Text("GeckoView · ekstensi") }
            )
            androidx.compose.material3.FilterChip(
                selected = torOn,
                onClick = {
                    torOn = !torOn
                    context.getSharedPreferences("mora_browser", Context.MODE_PRIVATE).edit().putBoolean("tor", torOn).apply()
                },
                label = { Text("Tor (Orbot)") }
            )
        }
        if (torOn) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (torStatus.isNotBlank()) {
                    Text(torStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!orbotOk) {
                        OutlinedButton(onClick = {
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=org.torproject.android")))
                            }
                        }) { Text("Pasang Orbot") }
                    } else if (!orbotUp) {
                        OutlinedButton(onClick = {
                            runCatching {
                                context.packageManager.getLaunchIntentForPackage("org.torproject.android")?.let { context.startActivity(it) }
                            }
                        }) { Text("Buka Orbot") }
                    }
                }
            }
        }
        }
        Box(Modifier.weight(1f)) {
            if (engine == 1) GeckoBrowserContent() else WebViewBrowserContent(torOn)
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebViewBrowserContent(torOn: Boolean) {
    val context = LocalContext.current
    val holder = BrowserSessionHolder
    var fullscreen by remember { mutableStateOf(false) }
    var showOptions by remember { mutableStateOf(false) }
    var customView by remember { mutableStateOf<View?>(null) }
    var customCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    var filterInfo by remember { mutableStateOf("") }
    var filterUpdating by remember { mutableStateOf(false) }
    val view = LocalView.current

    LaunchedEffect(Unit) {
        thread {
            FilterLists.load(context)
            filterInfo = if (FilterLists.ruleCount > 0) "Daftar filter: ${FilterLists.ruleCount} domain (diperbarui ${FilterLists.lastUpdated})"
            else "Daftar filter belum diunduh — ketuk Perbarui daftar blokir."
        }
    }

    fun setImmersive(on: Boolean) {
        val activity = context as? Activity ?: return
        val controller = WindowCompat.getInsetsController(activity.window, view)
        if (on) {
            controller.hide(WindowInsetsCompat.Type.systemBars())
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    fun clearSession(wv: WebView?) {
        wv?.clearCache(true)
        wv?.clearHistory()
        wv?.clearFormData()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        android.webkit.WebStorage.getInstance().deleteAllData()
    }

    // Keluar menu TIDAK menghapus sesi — hanya pulihkan tampilan immersive.
    DisposableEffect(Unit) {
        onDispose {
            setImmersive(false)
            Store.browserFullscreen = false
        }
    }

    LaunchedEffect(fullscreen) { Store.browserFullscreen = fullscreen }

    // Mode Tor: arahkan WebView ke SOCKS5 Orbot (127.0.0.1:9050).
    LaunchedEffect(torOn) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            val executor = ContextCompat.getMainExecutor(context)
            if (torOn) {
                val config = ProxyConfig.Builder()
                    .addProxyRule("socks5://127.0.0.1:9050")
                    .addBypassRule("127.0.0.1")
                    .addBypassRule("localhost")
                    .addDirect()
                    .build()
                ProxyController.getInstance().setProxyOverride(config, executor) { holder.webView?.reload() }
            } else {
                ProxyController.getInstance().clearProxyOverride(executor) { holder.webView?.reload() }
            }
        } else if (torOn) {
            holder.webStatus = "WebView di HP ini tidak mendukung pengaturan proxy — gunakan Mode VPN Orbot."
        }
    }

    Column(Modifier.fillMaxSize()) {
        if (!fullscreen) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        holder.webUrlInput, { holder.webUrlInput = it },
                        label = { Text("Alamat web") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        var u = holder.webUrlInput.trim()
                        if (!u.contains("://")) u = if (u.contains(".") && !u.contains(" ")) "https://$u" else "https://duckduckgo.com/?q=" + Uri.encode(u)
                        holder.webView?.loadUrl(u)
                    }) { Text("Buka") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { if (holder.webView?.canGoBack() == true) holder.webView?.goBack() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Kembali")
                    }
                    IconButton(onClick = { if (holder.webView?.canGoForward() == true) holder.webView?.goForward() }) {
                        Icon(Icons.Filled.ArrowForward, contentDescription = "Maju")
                    }
                    IconButton(onClick = { holder.webView?.reload() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Muat ulang")
                    }
                    IconButton(onClick = {
                        clearSession(holder.webView)
                        holder.resetWebView()
                        holder.webStatus = "Data sesi dibersihkan."
                    }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Hapus data")
                    }
                    IconButton(onClick = {
                        fullscreen = true
                        setImmersive(true)
                    }) {
                        Icon(FullscreenIcon, contentDescription = "Layar penuh")
                    }
                    IconButton(onClick = { showOptions = !showOptions }) {
                        Icon(Icons.Filled.Settings, contentDescription = "Opsi")
                    }
                }
                if (showOptions) {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("JavaScript", style = MaterialTheme.typography.bodySmall)
                            Switch(checked = holder.webJsOn, onCheckedChange = {
                                holder.webJsOn = it
                                holder.webView?.settings?.javaScriptEnabled = it
                                holder.webView?.reload()
                            })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Mode desktop", style = MaterialTheme.typography.bodySmall)
                            Switch(checked = holder.webDesktop, onCheckedChange = {
                                holder.webDesktop = it
                                holder.webView?.settings?.userAgentString = if (it) DESKTOP_UA else null
                                holder.webView?.reload()
                            })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            enabled = !filterUpdating,
                            onClick = {
                                filterUpdating = true
                                thread {
                                    holder.webStatus = FilterLists.update(context)
                                    filterInfo = "Daftar filter: ${FilterLists.ruleCount} domain (diperbarui ${FilterLists.lastUpdated})"
                                    filterUpdating = false
                                }
                            }
                        ) { Text(if (filterUpdating) "Mengunduh…" else "Perbarui daftar blokir") }
                        Text(filterInfo, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        "Sesi dipertahankan saat keluar menu · cookie pihak ketiga mati · ${holder.webBlocked} iklan/pelacak diblokir sesi ini · tombol Hapus data membersihkan semuanya.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (holder.webProgress in 1..99) {
                    LinearProgressIndicator(progress = { holder.webProgress / 100f }, modifier = Modifier.fillMaxWidth())
                }
                if (holder.webCurrentUrl.isNotBlank()) {
                    Text(holder.webCurrentUrl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                if (holder.webStatus.isNotBlank()) {
                    Text(holder.webStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        Box(Modifier.fillMaxWidth().weight(1f)) {
            key(holder.webSessionKey) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        val existing = holder.webView
                        if (existing != null) {
                            (existing.parent as? ViewGroup)?.removeView(existing)
                            existing
                        } else {
                            WebView(ctx).apply {
                                settings.javaScriptEnabled = holder.webJsOn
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
                                        if (TRACKER_DOMAINS.any { host == it || host.endsWith(".$it") } || FilterLists.isBlocked(host)) {
                                            holder.webBlocked++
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
                                        holder.webCurrentUrl = url
                                        if (url != "about:blank") holder.webUrlInput = url
                                        // Sembunyikan wadah iklan umum (kosmetik dasar)
                                        view.evaluateJavascript(
                                            "(function(){var s=document.createElement('style');s.innerHTML='ins.adsbygoogle,[id^=\"google_ads\"],[class*=\"ad-banner\"],[class*=\"adsbygoogle\"],.ad-container,.advertisement{display:none!important}';document.head.appendChild(s);})()",
                                            null
                                        )
                                    }
                                }
                                webChromeClient = object : WebChromeClient() {
                                    override fun onProgressChanged(view: WebView, newProgress: Int) {
                                        holder.webProgress = newProgress
                                    }

                                    override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                                        customView = view
                                        customCallback = callback
                                        setImmersive(true)
                                    }

                                    override fun onHideCustomView() {
                                        customView = null
                                        customCallback = null
                                        if (!fullscreen) setImmersive(false)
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
                                        holder.webStatus = "Unduhan dimulai (folder Download)."
                                    }.onFailure { holder.webStatus = "Unduhan gagal: ${it.message}" }
                                }
                                holder.webView = this
                                loadUrl(holder.webUrlInput)
                            }
                        }
                    }
                )
            }
            if (fullscreen) {
                Box(
                    Modifier.align(Alignment.BottomEnd).padding(16.dp)
                        .size(48.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.75f))
                        .clickable {
                            fullscreen = false
                            setImmersive(false)
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(FullscreenExitIcon, contentDescription = "Keluar layar penuh", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
            customView?.let { cv ->
                AndroidView(
                    factory = { ctx -> FrameLayout(ctx).apply { addView(cv) } },
                    modifier = Modifier.fillMaxSize().background(Color.Black)
                )
            }
        }
    }
}
