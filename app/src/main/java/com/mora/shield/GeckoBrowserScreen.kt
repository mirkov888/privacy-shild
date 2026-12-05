package com.mora.shield

import android.app.Activity
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView

// =====================================================
// Browser Privasi — mesin GeckoView (Firefox).
// Sesi privat. Ekstensi dikelola di layar Ekstensi
// Browser (rute 36). Layout datar: toolbar ringkas di
// atas, area web mengisi sisa layar dan menangani
// scroll sendiri.
// =====================================================

@Composable
fun GeckoBrowserContent() {
    val context = LocalContext.current
    val view = LocalView.current
    var urlInput by remember { mutableStateOf("https://duckduckgo.com") }
    var currentUrl by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf(0) }
    var canBack by remember { mutableStateOf(false) }
    var canForward by remember { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(false) }
    var session by remember { mutableStateOf<GeckoSession?>(null) }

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

    DisposableEffect(Unit) {
        onDispose {
            setImmersive(false)
            runCatching { session?.close() }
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
                        urlInput, { urlInput = it },
                        label = { Text("Alamat web") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        var u = urlInput.trim()
                        if (!u.contains("://")) u = if (u.contains(".") && !u.contains(" ")) "https://$u" else "https://duckduckgo.com/?q=" + Uri.encode(u)
                        session?.loadUri(u)
                    }) { Text("Buka") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(enabled = canBack, onClick = { session?.goBack() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Kembali")
                    }
                    IconButton(enabled = canForward, onClick = { session?.goForward() }) {
                        Icon(Icons.Filled.ArrowForward, contentDescription = "Maju")
                    }
                    IconButton(onClick = { session?.reload() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Muat ulang")
                    }
                    OutlinedButton(onClick = {
                        fullscreen = true
                        setImmersive(true)
                    }) { Text("Layar penuh") }
                    OutlinedButton(onClick = { Store.requestedTab = 36 }) { Text("Ekstensi") }
                }
                if (progress in 1..99) {
                    LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                }
                if (currentUrl.isNotBlank()) {
                    Text(currentUrl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                Text(
                    "Mesin GeckoView (Firefox) — sesi privat, ekstensi asli didukung.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Box(Modifier.fillMaxWidth().weight(1f)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    val runtime = GeckoEngine.runtime(ctx)
                    val s = GeckoSession(
                        GeckoSessionSettings.Builder().usePrivateMode(true).build()
                    )
                    s.navigationDelegate = object : GeckoSession.NavigationDelegate {
                        override fun onLocationChange(
                            session: GeckoSession,
                            url: String?,
                            perms: List<GeckoSession.PermissionDelegate.ContentPermission>,
                            hasUserGesture: Boolean
                        ) {
                            if (!url.isNullOrBlank()) {
                                currentUrl = url
                                if (url != "about:blank") urlInput = url
                            }
                        }

                        override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                            canBack = canGoBack
                        }

                        override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                            canForward = canGoForward
                        }
                    }
                    s.progressDelegate = object : GeckoSession.ProgressDelegate {
                        override fun onProgressChange(session: GeckoSession, progressValue: Int) {
                            progress = progressValue
                        }
                    }
                    s.open(runtime)
                    session = s
                    GeckoView(ctx).apply {
                        setSession(s)
                        s.loadUri(urlInput)
                    }
                }
            )
            if (fullscreen) {
                OutlinedButton(
                    onClick = {
                        fullscreen = false
                        setImmersive(false)
                    },
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
                ) { Text("Keluar layar penuh") }
            }
        }
    }
}
