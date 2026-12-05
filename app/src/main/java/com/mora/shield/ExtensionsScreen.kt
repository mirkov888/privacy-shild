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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import org.json.JSONObject
import org.mozilla.geckoview.WebExtension
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

// =====================================================
// Ekstensi Browser (rute 36) — kelola ekstensi
// WebExtension untuk mesin GeckoView: terpasang,
// rekomendasi, cari di AMO, pasang dari URL.
// =====================================================

private data class AmoResult(val name: String, val summary: String, val users: Long, val xpiUrl: String)

private fun localized(obj: JSONObject, key: String): String {
    val v = obj.opt(key) ?: return ""
    return if (v is JSONObject) {
        v.optString("en-US").ifBlank {
            val k = v.keys().asSequence().firstOrNull()
            if (k != null) v.optString(k) else ""
        }
    } else v.toString()
}

@Composable
fun ExtensionsScreen() {
    val context = LocalContext.current
    var installed by remember { mutableStateOf<List<WebExtension>>(emptyList()) }
    var installing by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<AmoResult>>(emptyList()) }
    var customUrl by remember { mutableStateOf("") }

    fun refreshInstalled() {
        runCatching {
            GeckoEngine.runtime(context).webExtensionController.list().accept(
                { list -> installed = list ?: emptyList() },
                { e -> status = "Gagal membaca ekstensi: ${e?.message}" }
            )
        }.onFailure { status = "Mesin GeckoView belum siap: ${it.message}" }
    }

    fun installExt(url: String, label: String) {
        installing = label
        status = "Memasang $label…"
        runCatching {
            GeckoEngine.runtime(context).webExtensionController.install(url).accept(
                { ext ->
                    if (ext != null) {
                        GeckoEngine.runtime(context).webExtensionController
                            .setAllowedInPrivateBrowsing(ext, true)
                            .accept(
                                {
                                    // Verifikasi akhir: pastikan ekstensi benar-benar
                                    // terdaftar, aktif, dan diizinkan di mode privat.
                                    GeckoEngine.runtime(context).webExtensionController.list().accept(
                                        { list ->
                                            val found = list?.firstOrNull { it.metaData.name == ext.metaData.name }
                                            status = when {
                                                found == null -> "$label terpasang, tapi belum muncul di daftar — ketuk Muat ulang daftar."
                                                !found.metaData.enabled -> "$label terpasang tapi NONAKTIF."
                                                !found.metaData.allowedInPrivateBrowsing -> "$label terpasang & aktif, tapi belum diizinkan di mode privat — nyalakan saklarnya di daftar Terpasang."
                                                else -> "✓ ${found.metaData.name} ${found.metaData.version} aktif & diizinkan di mode privat. Tunggu ±1 menit agar daftar filternya selesai diunduh, lalu muat ulang halaman."
                                            }
                                            installing = null
                                            refreshInstalled()
                                        },
                                        { e ->
                                            status = "$label terpasang (verifikasi gagal: ${e?.message})."
                                            installing = null
                                            refreshInstalled()
                                        }
                                    )
                                },
                                { e ->
                                    status = "$label terpasang (izin privat gagal: ${e?.message})."
                                    installing = null
                                    refreshInstalled()
                                }
                            )
                    } else {
                        status = "Pemasangan $label tidak mengembalikan hasil."
                        installing = null
                    }
                },
                { e ->
                    status = "Gagal memasang $label: ${e?.message}"
                    installing = null
                }
            )
        }.onFailure {
            status = "Gagal memasang $label: ${it.message}"
            installing = null
        }
    }

    LaunchedEffect(Unit) { refreshInstalled() }

    Column(
        Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        OutlinedButton(onClick = { Store.requestedTab = 35 }) { Text("← Kembali ke Browser Privasi") }
        Text("Ekstensi Browser", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Text(
            "Ekstensi WebExtension asli untuk mesin GeckoView (Firefox), dipasang dari addons.mozilla.org (AMO) resmi. Aktif otomatis di sesi privat Browser Privasi.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        MoraCard {
            SectionHeader("Terpasang", if (installed.isEmpty()) "Belum ada ekstensi" else "${installed.size} ekstensi")
            installed.forEach { ext ->
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("${ext.metaData.name} ${ext.metaData.version}", fontWeight = FontWeight.Bold)
                            Text(
                                if (ext.metaData.enabled) "Aktif" else "Nonaktif",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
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
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Izinkan di mode privat", style = MaterialTheme.typography.bodySmall)
                        Switch(
                            checked = ext.metaData.allowedInPrivateBrowsing,
                            onCheckedChange = { allow ->
                                runCatching {
                                    GeckoEngine.runtime(context).webExtensionController
                                        .setAllowedInPrivateBrowsing(ext, allow)
                                        .accept(
                                            { refreshInstalled() },
                                            { e -> status = "Gagal mengubah izin: ${e?.message}" }
                                        )
                                }
                            }
                        )
                    }
                }
            }
            OutlinedButton(onClick = { refreshInstalled() }) { Text("Muat ulang daftar") }
        }

        MoraCard {
            SectionHeader("Rekomendasi privasi", "Pilihan kurasi dari AMO resmi")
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
                        onClick = { installExt(ext.url, ext.name) }
                    ) { Text(if (already) "Terpasang" else if (installing == ext.name) "Memasang…" else "Pasang") }
                }
            }
        }

        MoraCard {
            SectionHeader("Cari ekstensi lain (AMO)", "Katalog resmi addons.mozilla.org")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    query, { query = it },
                    label = { Text("Kata kunci") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Button(
                    enabled = !searching && query.isNotBlank(),
                    onClick = {
                        searching = true
                        status = "Mencari di AMO…"
                        val q = query.trim()
                        thread {
                            try {
                                val url = "https://addons.mozilla.org/api/v5/addons/search/?q=" +
                                    Uri.encode(q) + "&type=extension&app=android&page_size=10"
                                val conn = URL(url).openConnection() as HttpURLConnection
                                conn.connectTimeout = 20000
                                conn.readTimeout = 30000
                                conn.setRequestProperty("User-Agent", "MoraShield/1.0")
                                val body = conn.inputStream.bufferedReader().readText()
                                conn.disconnect()
                                val arr = JSONObject(body).optJSONArray("results")
                                val out = mutableListOf<AmoResult>()
                                if (arr != null) {
                                    for (i in 0 until arr.length()) {
                                        val o = arr.optJSONObject(i) ?: continue
                                        val file = o.optJSONObject("current_version")?.optJSONObject("file")
                                        val xpi = file?.optString("url") ?: ""
                                        if (xpi.isBlank()) continue
                                        out.add(
                                            AmoResult(
                                                name = localized(o, "name"),
                                                summary = localized(o, "summary"),
                                                users = o.optLong("average_daily_users", 0),
                                                xpiUrl = xpi
                                            )
                                        )
                                    }
                                }
                                results = out
                                status = if (out.isEmpty()) "Tidak ada hasil untuk \"$q\"." else "Ditemukan ${out.size} ekstensi."
                            } catch (e: Exception) {
                                status = "Pencarian gagal: ${e.message}"
                            }
                            searching = false
                        }
                    }
                ) { Text(if (searching) "Mencari…" else "Cari") }
            }
            results.forEach { r ->
                val already = installed.any { it.metaData.name == r.name }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name, fontWeight = FontWeight.Bold)
                        if (r.summary.isNotBlank()) {
                            Text(r.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                        }
                        if (r.users > 0) {
                            Text("${r.users} pengguna harian", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Button(
                        enabled = !already && installing == null,
                        onClick = { installExt(r.xpiUrl, r.name) }
                    ) { Text(if (already) "Terpasang" else if (installing == r.name) "Memasang…" else "Pasang") }
                }
            }
        }

        MoraCard {
            SectionHeader("Pasang dari URL", "Tempel URL file .xpi (harus bertanda tangan Mozilla)")
            OutlinedTextField(
                customUrl, { customUrl = it },
                label = { Text("URL .xpi") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                enabled = customUrl.isNotBlank() && installing == null,
                onClick = { installExt(customUrl.trim(), "ekstensi dari URL") }
            ) { Text("Pasang dari URL") }
        }
    }
}
