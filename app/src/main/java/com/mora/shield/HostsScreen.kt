package com.mora.shield

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

// =====================================================
// Ad-blocker Hosts (rute 39)
// Blokir iklan & pelacak se-sistem lewat file hosts
// systemless (modul KernelSU/Magisk mora_hosts).
// Blocklist diunduh sekali ketuk; whitelist bisa diatur.
// =====================================================

private const val HOSTS_MODULE = "/data/adb/modules/mora_hosts"

private val HOSTS_SOURCES = listOf(
    "StevenBlack (lengkap)" to "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts",
    "AdAway (ringan)" to "https://adaway.org/hosts.txt"
)

private fun parseHostsDomains(text: String): List<String> {
    val domains = LinkedHashSet<String>()
    text.lineSequence().forEach { raw ->
        val line = raw.trim()
        if (line.isEmpty() || line.startsWith("#")) return@forEach
        val parts = line.split(Regex("\\s+"))
        if (parts.size < 2) return@forEach
        if (parts[0] != "0.0.0.0" && parts[0] != "127.0.0.1") return@forEach
        val d = parts[1].lowercase()
        if (d == "localhost" || d == "broadcasthost" || d.endsWith(".local")) return@forEach
        if (d.contains(".") && !d.contains("#")) domains.add(d)
    }
    return domains.toList()
}

@Composable
fun HostsScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("mora_hosts", Context.MODE_PRIVATE) }
    var active by remember { mutableStateOf(false) }
    var domainCount by remember { mutableStateOf(0) }
    var lastUpdated by remember { mutableStateOf(prefs.getString("updated", "") ?: "") }
    var sourceIdx by remember { mutableStateOf(prefs.getInt("source", 0)) }
    var customUrl by remember { mutableStateOf(prefs.getString("custom_url", "") ?: "") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val whitelist = remember { mutableStateListOf<String>() }
    var whitelistInput by remember { mutableStateOf("") }

    fun saveWhitelist() {
        prefs.edit().putString("whitelist", whitelist.joinToString("\n")).apply()
    }

    fun refreshStatus() {
        thread {
            val out = Root.sh(
                "if [ -f $HOSTS_MODULE/system/etc/hosts ]; then echo ADA; grep -c '^0.0.0.0' $HOSTS_MODULE/system/etc/hosts; else echo TIDAK; fi"
            ).out
            active = out.contains("ADA")
            domainCount = out.lines().mapNotNull { it.trim().toIntOrNull() }.firstOrNull() ?: 0
        }
    }

    LaunchedEffect(Unit) {
        whitelist.addAll((prefs.getString("whitelist", "") ?: "").lines().filter { it.isNotBlank() })
        refreshStatus()
    }

    fun applyHosts(domains: List<String>) {
        val sb = StringBuilder()
        sb.appendLine("# Mora Shield — ad-blocker hosts (systemless)")
        sb.appendLine("127.0.0.1 localhost")
        sb.appendLine("::1 localhost ip6-localhost ip6-loopback")
        domains.forEach { sb.appendLine("0.0.0.0 $it") }
        val hostsTmp = File(context.cacheDir, "mora_hosts.txt")
        hostsTmp.writeText(sb.toString())
        val propTmp = File(context.cacheDir, "module.prop")
        propTmp.writeText(
            "id=mora_hosts\nname=Mora Hosts Ad-blocker\nversion=1.0\nversionCode=1\nauthor=Mora\n" +
                "description=Blokir iklan & pelacak se-sistem lewat file hosts (dikelola Mora Shield)\n"
        )
        val out = Root.sh(
            "mkdir -p $HOSTS_MODULE/system/etc; " +
                "cp ${hostsTmp.absolutePath} $HOSTS_MODULE/system/etc/hosts; " +
                "cp ${propTmp.absolutePath} $HOSTS_MODULE/module.prop; " +
                "chmod 644 $HOSTS_MODULE/system/etc/hosts $HOSTS_MODULE/module.prop; " +
                "mount --bind $HOSTS_MODULE/system/etc/hosts /system/etc/hosts 2>/dev/null; echo HOSTS_OK"
        ).out
        if (out.contains("HOSTS_OK")) {
            lastUpdated = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            prefs.edit().putString("updated", lastUpdated).apply()
            status = "Blocklist diterapkan: ${domains.size} domain. Jika iklan masih muncul, reboot sekali agar modul termount penuh."
        } else {
            status = "Gagal menerapkan hosts: ${out.lines().lastOrNull { it.isNotBlank() } ?: ""}"
        }
        refreshStatus()
    }

    fun updateBlocklist() {
        if (busy) return
        busy = true
        status = "Mengunduh blocklist…"
        thread {
            try {
                val url = customUrl.trim().ifBlank { HOSTS_SOURCES[sourceIdx].second }
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 20000
                conn.readTimeout = 60000
                conn.setRequestProperty("User-Agent", "MoraShield")
                val text = conn.inputStream.bufferedReader().readText()
                conn.disconnect()
                val wl = whitelist.map { it.lowercase() }.toSet()
                val domains = parseHostsDomains(text).filter { it !in wl }
                if (domains.isEmpty()) {
                    status = "Blocklist kosong atau format tidak dikenali — tidak ada perubahan."
                } else {
                    applyHosts(domains)
                }
            } catch (e: Exception) {
                status = "Unduhan gagal: ${e.message}"
            }
            busy = false
        }
    }

    fun disableHosts() {
        thread {
            Root.sh("umount /system/etc/hosts 2>/dev/null; rm -rf $HOSTS_MODULE; echo OFF_OK")
            status = "Ad-blocker dimatikan. Reboot sekali agar file hosts asli kembali sepenuhnya."
            refreshStatus()
        }
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            MoraCard {
                SectionHeader("Ad-blocker hosts", "Blokir iklan & pelacak untuk semua aplikasi lewat file hosts systemless")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Switch(checked = active, onCheckedChange = { on ->
                        if (on) updateBlocklist() else disableHosts()
                    })
                    Text(if (active) "Aktif — $domainCount domain diblokir" else "Nonaktif", fontWeight = FontWeight.Bold)
                }
                if (lastUpdated.isNotBlank()) {
                    Text("Terakhir diperbarui: $lastUpdated", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text("Sumber blocklist:", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HOSTS_SOURCES.forEachIndexed { i, (label, _) ->
                        FilterChip(sourceIdx == i && customUrl.isBlank(), {
                            sourceIdx = i
                            customUrl = ""
                            prefs.edit().putInt("source", i).putString("custom_url", "").apply()
                        }, { Text(label) })
                    }
                }
                OutlinedTextField(
                    customUrl, {
                        customUrl = it
                        prefs.edit().putString("custom_url", it).apply()
                    },
                    label = { Text("URL blocklist kustom (opsional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { updateBlocklist() }, enabled = !busy) { Text("Perbarui blocklist") }
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp))
                }
                if (status.isNotBlank()) {
                    Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    "Bekerja sebagai modul KernelSU/Magisk (mora_hosts) — tidak mengubah partisi sistem. Perlu reboot sekali setelah pertama kali diaktifkan agar termount penuh.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            MoraCard {
                SectionHeader("Whitelist", "Domain yang tidak boleh diblokir (berlaku setelah perbarui blocklist)")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        whitelistInput, { whitelistInput = it },
                        label = { Text("Domain, mis. contoh.com") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(onClick = {
                        val d = whitelistInput.trim().lowercase()
                        if (d.isNotBlank() && d !in whitelist) {
                            whitelist.add(d)
                            saveWhitelist()
                        }
                        whitelistInput = ""
                    }) { Text("Tambah") }
                }
            }
        }

        items(whitelist, key = { it }) { domain ->
            MoraCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(domain, Modifier.weight(1f))
                    IconButton(onClick = {
                        whitelist.remove(domain)
                        saveWhitelist()
                    }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Hapus dari whitelist")
                    }
                }
            }
        }
    }
}
