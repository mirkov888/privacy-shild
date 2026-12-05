package com.mora.shield

import android.app.Activity
import android.net.Uri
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
// Sesi privat yang DIPERTAHANKAN saat keluar menu
// (BrowserSessionHolder) — tidak perlu login ulang.
// Ekstensi dikelola di layar Ekstensi Browser (rute 36).
// =====================================================

@Composable
fun GeckoBrowserContent() {
    val context = LocalContext.current
    val view = LocalView.current
    val holder = BrowserSessionHolder
    var fullscreen by remember { mutableStateOf(false) }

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

    // Keluar menu TIDAK menutup sesi — hanya pulihkan tampilan immersive.
    DisposableEffect(Unit) {
        onDispose {
            setImmersive(false)
            Store.browserFullscreen = false
        }
    }

    LaunchedEffect(fullscreen) { Store.browserFullscreen = fullscreen }

    Column(Modifier.fillMaxSize()) {
        if (!fullscreen) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        holder.geckoUrlInput, { holder.geckoUrlInput = it },
                        label = { Text("Alamat web") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        var u = holder.geckoUrlInput.trim()
                        if (!u.contains("://")) u = if (u.contains(".") && !u.contains(" ")) "https://$u" else "https://duckduckgo.com/?q=" + Uri.encode(u)
                        holder.geckoSession?.loadUri(u)
                    }) { Text("Buka") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(enabled = holder.geckoCanBack, onClick = { holder.geckoSession?.goBack() }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Kembali")
                    }
                    IconButton(enabled = holder.geckoCanForward, onClick = { holder.geckoSession?.goForward() }) {
                        Icon(Icons.Filled.ArrowForward, contentDescription = "Maju")
                    }
                    IconButton(onClick = { holder.geckoSession?.reload() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Muat ulang")
                    }
                    IconButton(onClick = {
                        holder.resetGecko()
                        holder.geckoStatus = "Sesi dibersihkan."
                    }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Hapus sesi")
                    }
                    IconButton(onClick = {
                        fullscreen = true
                        setImmersive(true)
                    }) {
                        Icon(FullscreenIcon, contentDescription = "Layar penuh")
                    }
                    IconButton(onClick = { Store.requestedTab = 36 }) {
                        Icon(ExtensionIcon, contentDescription = "Ekstensi")
                    }
                }
                if (holder.geckoProgress in 1..99) {
                    LinearProgressIndicator(progress = { holder.geckoProgress / 100f }, modifier = Modifier.fillMaxWidth())
                }
                if (holder.geckoCurrentUrl.isNotBlank()) {
                    Text(holder.geckoCurrentUrl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                }
                if (holder.geckoStatus.isNotBlank()) {
                    Text(holder.geckoStatus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    "Mesin GeckoView (Firefox) — sesi dipertahankan saat keluar menu, ekstensi asli didukung.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Box(Modifier.fillMaxWidth().weight(1f)) {
            key(holder.geckoSessionKey) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        val runtime = GeckoEngine.runtime(ctx)
                        val existing = holder.geckoSession
                        val s = existing ?: GeckoSession(
                            GeckoSessionSettings.Builder().usePrivateMode(true).build()
                        ).also { created ->
                            created.navigationDelegate = object : GeckoSession.NavigationDelegate {
                                override fun onLocationChange(
                                    session: GeckoSession,
                                    url: String?,
                                    perms: List<GeckoSession.PermissionDelegate.ContentPermission>,
                                    hasUserGesture: Boolean
                                ) {
                                    if (!url.isNullOrBlank()) {
                                        holder.geckoCurrentUrl = url
                                        if (url != "about:blank") holder.geckoUrlInput = url
                                    }
                                }

                                override fun onCanGoBack(session: GeckoSession, canGoBack: Boolean) {
                                    holder.geckoCanBack = canGoBack
                                }

                                override fun onCanGoForward(session: GeckoSession, canGoForward: Boolean) {
                                    holder.geckoCanForward = canGoForward
                                }
                            }
                            created.progressDelegate = object : GeckoSession.ProgressDelegate {
                                override fun onProgressChange(session: GeckoSession, progressValue: Int) {
                                    holder.geckoProgress = progressValue
                                }
                            }
                            created.open(runtime)
                            holder.geckoSession = created
                            created.loadUri(holder.geckoUrlInput)
                        }
                        GeckoView(ctx).apply { setSession(s) }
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
        }
    }
}
