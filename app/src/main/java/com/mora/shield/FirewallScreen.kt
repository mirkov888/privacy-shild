package com.mora.shield

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.File
import kotlin.concurrent.thread

// =====================================================
// Firewall per Aplikasi (rute 38)
// Blokir akses WiFi / data seluler per aplikasi lewat
// iptables (rantai mora_fw, modul owner per UID).
// Aturan disimpan di prefs + skrip service.d agar
// diterapkan ulang otomatis setiap boot.
// =====================================================

private val MOBILE_IFACES = listOf("rmnet+", "ccmni+", "pdp+", "ppp+", "wwan+", "clat+")

private fun buildFirewallScript(enabled: Boolean, blocked: List<Pair<Int, Pair<Boolean, Boolean>>>): String {
    val sb = StringBuilder()
    sb.appendLine("#!/system/bin/sh")
    sb.appendLine("# Mora Shield — firewall per aplikasi (diterapkan ulang tiap boot)")
    if (!enabled) {
        sb.appendLine("iptables -D OUTPUT -j mora_fw 2>/dev/null")
        sb.appendLine("ip6tables -D OUTPUT -j mora_fw 2>/dev/null")
        sb.appendLine("iptables -F mora_fw 2>/dev/null")
        sb.appendLine("ip6tables -F mora_fw 2>/dev/null")
        return sb.toString()
    }
    sb.appendLine("iptables -N mora_fw 2>/dev/null; iptables -F mora_fw")
    sb.appendLine("iptables -C OUTPUT -j mora_fw 2>/dev/null || iptables -A OUTPUT -j mora_fw")
    sb.appendLine("ip6tables -N mora_fw 2>/dev/null; ip6tables -F mora_fw")
    sb.appendLine("ip6tables -C OUTPUT -j mora_fw 2>/dev/null || ip6tables -A OUTPUT -j mora_fw")
    for ((uid, flags) in blocked) {
        val (wifi, data) = flags
        if (wifi) {
            sb.appendLine("iptables -A mora_fw -o wlan+ -m owner --uid-owner $uid -j DROP")
            sb.appendLine("ip6tables -A mora_fw -o wlan+ -m owner --uid-owner $uid -j DROP")
        }
        if (data) {
            for (iface in MOBILE_IFACES) {
                sb.appendLine("iptables -A mora_fw -o $iface -m owner --uid-owner $uid -j DROP")
                sb.appendLine("ip6tables -A mora_fw -o $iface -m owner --uid-owner $uid -j DROP")
            }
        }
    }
    return sb.toString()
}

@Composable
fun FirewallScreen() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("mora_firewall", Context.MODE_PRIVATE) }
    var enabled by remember { mutableStateOf(prefs.getBoolean("enabled", false)) }
    var apps by remember { mutableStateOf<List<ManagedApp>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    // pkg -> (wifiBlocked, dataBlocked)
    val rules = remember { mutableStateMapOf<String, Pair<Boolean, Boolean>>() }

    fun uidOf(pkg: String): Int = try {
        context.packageManager.getApplicationInfo(pkg, 0).uid
    } catch (_: Exception) {
        -1
    }

    fun applyRules() {
        thread {
            val blocked = rules.entries
                .filter { it.value.first || it.value.second }
                .mapNotNull { (pkg, flags) ->
                    val uid = uidOf(pkg)
                    if (uid >= 0) uid to flags else null
                }
            val script = buildFirewallScript(enabled, blocked)
            val tmp = File(context.cacheDir, "mora-firewall.sh")
            tmp.writeText(script)
            val out = Root.sh(
                "mkdir -p /data/adb/service.d; cp ${tmp.absolutePath} /data/adb/service.d/mora-firewall.sh; " +
                    "chmod 755 /data/adb/service.d/mora-firewall.sh; sh /data/adb/service.d/mora-firewall.sh; echo FW_OK"
            ).out
            status = when {
                !enabled -> "Firewall nonaktif — semua aturan dibersihkan."
                out.contains("FW_OK") -> "Firewall aktif: ${blocked.size} aplikasi dibatasi. Aturan diterapkan ulang otomatis saat boot."
                else -> "Gagal menerapkan aturan: ${out.lines().lastOrNull { it.isNotBlank() } ?: ""}"
            }
        }
    }

    LaunchedEffect(Unit) {
        thread {
            val list = AppControlManager.list(context).sortedBy { it.label.lowercase() }
            list.forEach { app ->
                val w = prefs.getBoolean("wifi_${app.packageName}", false)
                val d = prefs.getBoolean("data_${app.packageName}", false)
                if (w || d) rules[app.packageName] = w to d
            }
            apps = list
            loading = false
        }
    }

    val shown = apps.filter {
        query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true)
    }
    val blockedCount = rules.values.count { it.first || it.second }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            MoraCard {
                SectionHeader("Firewall per aplikasi", "Blokir WiFi / data seluler per aplikasi lewat iptables")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Switch(checked = enabled, onCheckedChange = {
                        enabled = it
                        prefs.edit().putBoolean("enabled", it).apply()
                        applyRules()
                    })
                    Text(if (enabled) "Firewall aktif" else "Firewall nonaktif", fontWeight = FontWeight.Bold)
                }
                Text(
                    "Ketuk WiFi/Data pada aplikasi untuk memblokir jalur itu (chip menyala = diblokir). $blockedCount aplikasi dibatasi. Aturan disimpan dan diterapkan ulang otomatis setiap boot.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (status.isNotBlank()) {
                    Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedTextField(
                    query, { query = it },
                    label = { Text("Cari aplikasi") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        if (loading) {
            item { Text("Memuat daftar aplikasi…", style = MaterialTheme.typography.bodySmall) }
        } else {
            items(shown, key = { it.packageName }) { app ->
                val flags = rules[app.packageName] ?: (false to false)
                MoraCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        app.icon?.let { bmp ->
                            Image(bmp, contentDescription = null, modifier = Modifier.size(36.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(app.label, fontWeight = FontWeight.Bold)
                            Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        FilterChip(
                            selected = flags.first,
                            onClick = {
                                val next = !flags.first to flags.second
                                rules[app.packageName] = next
                                prefs.edit().putBoolean("wifi_${app.packageName}", next.first).apply()
                                if (enabled) applyRules()
                            },
                            label = { Text("WiFi") }
                        )
                        FilterChip(
                            selected = flags.second,
                            onClick = {
                                val next = flags.first to !flags.second
                                rules[app.packageName] = next
                                prefs.edit().putBoolean("data_${app.packageName}", next.second).apply()
                                if (enabled) applyRules()
                            },
                            label = { Text("Data") }
                        )
                    }
                }
            }
        }
    }
}
