package com.mora.shield

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Pembuka WebUI modul (webroot/index.html) dengan jembatan JavaScript `ksu`
 * yang kompatibel dengan KernelSU WebUI: exec(cmd, options, callback),
 * spawn(...), toast(msg), fullScreen(enabled), moduleInfo().
 *
 * File webroot disalin ke cache aplikasi lewat root karena /data/adb tidak
 * bisa dibaca langsung oleh proses aplikasi.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ModuleWebUiScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dir = Store.pendingWebUiDir
    val moduleId = Store.pendingWebUiId ?: "module"
    val moduleName = Store.pendingWebUiName ?: "Modul"
    val moduleInfo = Store.pendingWebUiInfo ?: "{}"

    var ready by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var webView by remember { mutableStateOf<WebView?>(null) }

    LaunchedEffect(dir) {
        if (dir == null) {
            error = "Tidak ada modul yang dipilih. Buka dari Manajer Modul."
            return@LaunchedEffect
        }
        val target = File(context.cacheDir, "webui_$moduleId")
        val copied = withContext(Dispatchers.IO) {
            val script = "rm -rf " + Root.quote(target.absolutePath) +
                " && cp -r " + Root.quote("$dir/webroot") + " " + Root.quote(target.absolutePath) +
                " && chmod -R 755 " + Root.quote(target.absolutePath)
            Root.sh(script).ok && File(target, "index.html").exists()
        }
        if (copied) ready = true else error = "Gagal menyalin webroot modul. Pastikan modul punya folder webroot dan akses root diberikan."
    }

    DisposableEffect(Unit) {
        onDispose {
            webView?.destroy()
            webView = null
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("WebUI: $moduleName", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        when {
            error != null -> Text(error ?: "", color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium)
            !ready -> Column(
                Modifier.fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                CircularProgressIndicator()
                Text("Menyiapkan WebUI...", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = true
                        settings.allowContentAccess = true
                        webViewClient = WebViewClient()
                        addJavascriptInterface(KsuBridge(this, scope, moduleInfo), "ksu")
                        loadUrl("file://" + File(ctx.cacheDir, "webui_$moduleId/index.html").absolutePath)
                        webView = this
                    }
                }
            )
        }
    }
}

/** Jembatan `window.ksu` untuk WebUI modul; perintah dijalankan lewat root. */
private class KsuBridge(
    private val webView: WebView,
    private val scope: CoroutineScope,
    private val moduleInfoJson: String
) {
    @JavascriptInterface
    fun exec(cmd: String, options: String, callback: String) {
        scope.launch(Dispatchers.IO) {
            val r = Root.sh(cmd)
            val js = "window[" + JSONObject.quote(callback) + "](" +
                r.code + ", " + JSONObject.quote(r.out) + ", " + JSONObject.quote("") + ")"
            withContext(Dispatchers.Main) { webView.evaluateJavascript(js, null) }
        }
    }

    /** spawn disederhanakan: jalankan sampai selesai, lalu kirim stdout + exit. */
    @JavascriptInterface
    fun spawn(cmd: String, args: String, options: String, callback: String) {
        scope.launch(Dispatchers.IO) {
            val r = Root.sh(cmd)
            val js = "window[" + JSONObject.quote(callback) + "](\"stdout\", " + JSONObject.quote(r.out) + ");" +
                "window[" + JSONObject.quote(callback) + "](\"exit\", " + r.code + ")"
            withContext(Dispatchers.Main) { webView.evaluateJavascript(js, null) }
        }
    }

    @JavascriptInterface
    fun toast(msg: String) {
        Store.message = msg
    }

    @JavascriptInterface
    fun fullScreen(enabled: Boolean) {
        // Tidak ada mode layar penuh khusus di Mora Shield; abaikan dengan aman.
    }

    @JavascriptInterface
    fun moduleInfo(): String = moduleInfoJson
}
