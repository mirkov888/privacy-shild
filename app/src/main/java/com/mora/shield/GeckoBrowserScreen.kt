package com.mora.shield

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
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
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoSessionSettings
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.WebExtension

// =====================================================
// Browser Privasi — mesin GeckoView (Firefox).
// Mendukung ekstensi WebExtension asli (uBlock Origin
// dll.) yang dipasang dari AMO resmi. Sesi privat.
// =====================================================

@Composable
fun GeckoBrowserContent() {
    val context = LocalContext.current
    var urlInput by remember { mutableStateOf("https://duckduckgo.com") }
    var currentUrl by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf(0) }
    var canBack by remember { mutableStateOf(false) }
    var canForward by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var session by remember { mutableStateOf<GeckoSession?>(null) }
    var installed by remember { mutableStateOf<List<WebExtension>>(emptyList()) }
    var installing by remember { mutableStateOf<String?>(null) }

    fun refreshInstalled() {
        runCatching {
            GeckoEngine.runtime(context).webExtensionController.list().accept(
                { list -> installed = list ?: emptyList() },
                { e -> status = "Gagal membaca ekstensi: ${e?.message}" }
            )
        }
    }

    LaunchedEffect(Unit) { refreshInstalled() }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { session?.close() }
        }
    }

    Column(
        Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            "Mesin GeckoView (Firefox) — sesi privat, ekstensi asli didukung. Pemasangan pertama mesin ini bisa memakan beberapa detik.",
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
                session?.loadUri(u)
            }) { Text("Buka") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(enabled = canBack, onClick = { session?.goBack() }) { Text("‹") }
            OutlinedButton(enabled = canForward, onClick = { session?.goForward() }) { Text("›") }
            OutlinedButton(onClick = { session?.reload() }) { Text("Muat ulang") }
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

        MoraCard {
            SectionHeader("Ekstensi (dari AMO resmi)", "Pasang sekali, aktif di semua sesi GeckoView")
            CURATED_EXTENSIONS.forEach { ext ->
                val already = installed.any { it.metaData.name == ext.name }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(ext.name, fontWeight = FontWeight.Bold)
                        Text(ext.desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Button(
                        enabled = !already && installing == null,
                        onClick = {
                            installing = ext.name
                            status = "Memasang ${ext.name}…"
                            runCatching {
                                GeckoEngine.runtime(context).webExtensionController.install(ext.url).accept(
                                    { installedExt ->
                                        if (installedExt != null) {
                                            GeckoEngine.runtime(context).webExtensionController
                                                .setAllowedInPrivateBrowsing(installedExt, true)
                                                .accept(
                                                    {
                                                        status = "${ext.name} terpasang & aktif di mode privat."
                                                        installing = null
                                                        refreshInstalled()
                                                    },
                                                    { e ->
                                                        status = "${ext.name} terpasang (izin privat gagal: ${e?.message})."
                                                        installing = null
                                                        refreshInstalled()
                                                    }
                                                )
                                        } else {
                                            status = "Pemasangan ${ext.name} tidak mengembalikan hasil."
                                            installing = null
                                        }
                                    },
                                    { e ->
                                        status = "Gagal memasang ${ext.name}: ${e?.message}"
                                        installing = null
                                    }
                                )
                            }.onFailure {
                                status = "Gagal memasang ${ext.name}: ${it.message}"
                                installing = null
                            }
                        }
                    ) { Text(if (already) "Terpasang" else if (installing == ext.name) "Memasang…" else "Pasang") }
                }
            }
            if (installed.isNotEmpty()) {
                Text("Terpasang:", fontWeight = FontWeight.Bold)
                installed.forEach { ext ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            "${ext.metaData.name} ${ext.metaData.version}",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        OutlinedButton(onClick = {
                            runCatching {
                                GeckoEngine.runtime(context).webExtensionController.uninstall(ext).accept(
                                    {
                                        status = "${ext.metaData.name} dihapus."
                                        refreshInstalled()
                                    },
                                    { e -> status = "Gagal menghapus: ${e?.message}" }
                                )
                            }
                        }) { Text("Hapus") }
                    }
                }
            }
        }
    }
}
