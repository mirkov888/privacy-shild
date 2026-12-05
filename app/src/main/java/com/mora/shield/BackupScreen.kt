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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

// =====================================================
// Backup Aplikasi + Data (rute 37)
// Cadangkan APK (termasuk split) + data aplikasi lewat
// root ke /sdcard/MoraBackup/apps/<pkg>_<tanggal>/,
// pulihkan kapan pun (pasang ulang + data + kepemilikan).
// =====================================================

private const val BACKUP_INTERNAL = "/sdcard/MoraBackup/apps"

private fun rootLongBackup(script: String, timeoutSec: Long = 900): Pair<Int, String> {
    return try {
        val p = ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
        val out = StringBuilder()
        val t = thread { p.inputStream.bufferedReader().forEachLine { out.appendLine(it) } }
        val finished = p.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!finished) {
            p.destroy()
            t.join(1000)
            -1 to out.toString()
        } else {
            t.join(2000)
            p.exitValue() to out.toString()
        }
    } catch (e: Exception) {
        -1 to (e.message ?: "")
    }
}

private data class AppBackup(
    val dir: String,
    val pkg: String,
    val label: String,
    val version: String,
    val date: String,
    val size: String
)

@Composable
fun BackupScreen() {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<ManagedApp>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(0) } // 0 semua, 1 pengguna, 2 sistem
    val selected = remember { mutableStateListOf<String>() }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val backups = remember { mutableStateListOf<AppBackup>() }
    var restoreTarget by remember { mutableStateOf<AppBackup?>(null) }
    var deleteTarget by remember { mutableStateOf<AppBackup?>(null) }
    val backupPrefs = remember { context.getSharedPreferences("mora_backup", android.content.Context.MODE_PRIVATE) }
    var backupBase by remember { mutableStateOf(backupPrefs.getString("base", BACKUP_INTERNAL) ?: BACKUP_INTERNAL) }
    var storages by remember { mutableStateOf(listOf("Internal" to BACKUP_INTERNAL)) }

    fun refreshBackups() {
        thread {
            val script = "mkdir -p $backupBase; for d in $backupBase/*/; do [ -d \"\$d\" ] || continue; " +
                "name=\$(basename \"\$d\"); pkg=\$(grep '^pkg=' \"\$d/meta.txt\" 2>/dev/null | cut -d= -f2); " +
                "label=\$(grep '^label=' \"\$d/meta.txt\" 2>/dev/null | cut -d= -f2-); " +
                "ver=\$(grep '^version=' \"\$d/meta.txt\" 2>/dev/null | cut -d= -f2-); " +
                "date=\$(grep '^date=' \"\$d/meta.txt\" 2>/dev/null | cut -d= -f2-); " +
                "size=\$(du -sh \"\$d\" 2>/dev/null | cut -f1); " +
                "echo \"\$name|\$pkg|\$label|\$ver|\$date|\$size\"; done"
            val out = Root.sh(script).out
            val list = out.lines().filter { it.contains("|") }.mapNotNull { line ->
                val p = line.split("|")
                if (p.size < 6) null else AppBackup(p[0], p[1], p[2], p[3], p[4], p[5])
            }.sortedByDescending { it.date }
            backups.clear()
            backups.addAll(list)
        }
    }

    LaunchedEffect(Unit) {
        thread {
            // Deteksi kartu SD eksternal dari /storage
            val vols = Root.sh("ls /storage 2>/dev/null").out.lines()
                .map { it.trim() }
                .filter { it.isNotBlank() && it != "emulated" && it != "self" && it != "sdcard" }
            storages = listOf("Internal" to BACKUP_INTERNAL) + vols.map { "SD Card ($it)" to "/storage/$it/MoraBackup/apps" }
            if (storages.none { it.second == backupBase }) backupBase = BACKUP_INTERNAL
        }
        thread {
            apps = AppControlManager.list(context).sortedBy { it.label.lowercase() }
            loading = false
        }
        refreshBackups()
    }

    fun appVersion(pkg: String): String = try {
        context.packageManager.getPackageInfo(pkg, 0).versionName ?: ""
    } catch (_: Exception) {
        ""
    }

    fun backupOne(app: ManagedApp): Boolean {
        val ts = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
        val dir = "$backupBase/${app.packageName}_$ts"
        val pkg = app.packageName
        val script = """
            mkdir -p $dir/apk
            am force-stop $pkg
            pm path $pkg | sed 's/^package://' | while read p; do cp "${'$'}p" $dir/apk/; done
            if [ -d /data/data/$pkg ]; then tar -cf - -C /data/data $pkg | gzip > $dir/data.tar.gz; fi
            if [ -d /data/user_de/0/$pkg ]; then tar -cf - -C /data/user_de/0 $pkg | gzip > $dir/user_de.tar.gz; fi
            if [ -d /sdcard/Android/data/$pkg ]; then tar -cf - -C /sdcard/Android/data $pkg | gzip > $dir/extdata.tar.gz; fi
            if [ -d /sdcard/Android/obb/$pkg ]; then tar -cf - -C /sdcard/Android/obb $pkg | gzip > $dir/obb.tar.gz; fi
            ls $dir/apk/*.apk >/dev/null 2>&1 && echo BACKUP_OK || echo BACKUP_FAIL
        """.trimIndent()
        val (_, out) = rootLongBackup(script)
        if (!out.contains("BACKUP_OK")) return false
        val meta = "pkg=$pkg\nlabel=${app.label}\nversion=${appVersion(pkg)}\ndate=${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())}\n"
        val tmp = File(context.cacheDir, "meta.txt")
        tmp.writeText(meta)
        Root.sh("cp ${tmp.absolutePath} $dir/meta.txt; chmod 644 $dir/meta.txt")
        return true
    }

    fun restoreOne(b: AppBackup) {
        busy = true
        status = "Memulihkan ${b.label}…"
        thread {
            val dir = "$backupBase/${b.dir}"
            val pkg = b.pkg
            val script = """
                am force-stop $pkg 2>/dev/null
                n=${'$'}(ls $dir/apk/*.apk 2>/dev/null | wc -l)
                if [ "${'$'}n" -gt 1 ]; then pm install-multiple -r $dir/apk/*.apk; else pm install -r $dir/apk/*.apk; fi
                am force-stop $pkg 2>/dev/null
                if [ -f $dir/data.tar.gz ]; then gzip -dc $dir/data.tar.gz | tar -xf - -C /data/data; fi
                if [ -f $dir/user_de.tar.gz ]; then gzip -dc $dir/user_de.tar.gz | tar -xf - -C /data/user_de/0; fi
                if [ -f $dir/extdata.tar.gz ]; then gzip -dc $dir/extdata.tar.gz | tar -xf - -C /sdcard/Android/data; fi
                if [ -f $dir/obb.tar.gz ]; then gzip -dc $dir/obb.tar.gz | tar -xf - -C /sdcard/Android/obb; fi
                uid=${'$'}(stat -c %u /data/data/$pkg 2>/dev/null)
                if [ -n "${'$'}uid" ]; then chown -R ${'$'}uid:${'$'}uid /data/data/$pkg /data/user_de/0/$pkg 2>/dev/null; fi
                restorecon -R /data/data/$pkg /data/user_de/0/$pkg 2>/dev/null
                echo RESTORE_DONE
            """.trimIndent()
            val (_, out) = rootLongBackup(script)
            status = if (out.contains("RESTORE_DONE") && out.contains("Success")) "Pemulihan ${b.label} selesai."
            else if (out.contains("RESTORE_DONE")) "Pemulihan ${b.label} selesai (periksa aplikasi — pemasangan APK mungkin perlu dicoba lagi)."
            else "Pemulihan ${b.label} gagal: ${out.lines().lastOrNull { it.isNotBlank() } ?: ""}"
            busy = false
        }
    }

    val shown = apps.filter { app ->
        (filter == 0 || (filter == 1 && !app.isSystem) || (filter == 2 && app.isSystem)) &&
            (query.isBlank() || app.label.contains(query, true) || app.packageName.contains(query, true))
    }

    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            MoraCard {
                SectionHeader("Cadangkan aplikasi + data", "APK + data disimpan ke $backupBase — pulihkan kapan pun, misalnya setelah ganti ROM")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Penyimpanan:", style = MaterialTheme.typography.bodySmall)
                    storages.forEach { (label, path) ->
                        FilterChip(backupBase == path, {
                            backupBase = path
                            backupPrefs.edit().putString("base", path).apply()
                            refreshBackups()
                        }, { Text(label) })
                    }
                }
                OutlinedTextField(
                    query, { query = it },
                    label = { Text("Cari aplikasi") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(filter == 0, { filter = 0 }, { Text("Semua") })
                    FilterChip(filter == 1, { filter = 1 }, { Text("Pengguna") })
                    FilterChip(filter == 2, { filter = 2 }, { Text("Sistem") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Button(
                        onClick = {
                            busy = true
                            thread {
                                val targets = apps.filter { it.packageName in selected }
                                var ok = 0
                                targets.forEachIndexed { i, app ->
                                    status = "Mencadangkan ${app.label} (${i + 1}/${targets.size})…"
                                    if (backupOne(app)) ok++
                                }
                                status = "Selesai: $ok dari ${targets.size} aplikasi tercadangkan."
                                selected.clear()
                                busy = false
                                refreshBackups()
                            }
                        },
                        enabled = !busy && selected.isNotEmpty()
                    ) { Text("Cadangkan terpilih (${selected.size})") }
                    if (busy) CircularProgressIndicator(Modifier.size(20.dp))
                }
                if (status.isNotBlank()) {
                    Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (loading) {
            item { Text("Memuat daftar aplikasi…", style = MaterialTheme.typography.bodySmall) }
        } else {
            items(shown, key = { it.packageName }) { app ->
                MoraCard {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Checkbox(
                            checked = app.packageName in selected,
                            onCheckedChange = { checked ->
                                if (checked) selected.add(app.packageName) else selected.remove(app.packageName)
                            }
                        )
                        app.icon?.let { bmp ->
                            Image(bmp, contentDescription = null, modifier = Modifier.size(36.dp))
                        }
                        Column(Modifier.weight(1f)) {
                            Text(app.label, fontWeight = FontWeight.Bold)
                            Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (app.isSystem) StatusChip("Sistem")
                    }
                }
            }
        }

        item {
            MoraCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        SectionHeader("Cadangan tersimpan", "${backups.size} cadangan di $backupBase")
                    }
                    IconButton(onClick = { refreshBackups() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Muat ulang")
                    }
                }
                if (backups.isEmpty()) {
                    Text("Belum ada cadangan.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        items(backups, key = { it.dir }) { b ->
            MoraCard {
                Text(b.label.ifBlank { b.pkg }, fontWeight = FontWeight.Bold)
                Text(
                    "${b.pkg} · v${b.version} · ${b.date} · ${b.size}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { restoreTarget = b }, enabled = !busy) { Text("Pulihkan") }
                    OutlinedButton(onClick = { deleteTarget = b }, enabled = !busy) {
                        Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(" Hapus")
                    }
                }
            }
        }
    }

    restoreTarget?.let { b ->
        AlertDialog(
            onDismissRequest = { restoreTarget = null },
            title = { Text("Pulihkan ${b.label}?") },
            text = { Text("Aplikasi akan dipasang ulang dan datanya ditimpa dengan cadangan ${b.date}. Data saat ini yang belum dicadangkan akan hilang.") },
            confirmButton = {
                Button(onClick = {
                    restoreTarget = null
                    restoreOne(b)
                }) { Text("Pulihkan") }
            },
            dismissButton = {
                OutlinedButton(onClick = { restoreTarget = null }) { Text("Batal") }
            }
        )
    }

    deleteTarget?.let { b ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Hapus cadangan ${b.label}?") },
            text = { Text("Folder cadangan ${b.dir} (${b.size}) akan dihapus permanen.") },
            confirmButton = {
                Button(onClick = {
                    deleteTarget = null
                    thread {
                        Root.sh("rm -rf $backupBase/${b.dir}")
                        refreshBackups()
                    }
                }) { Text("Hapus") }
            },
            dismissButton = {
                OutlinedButton(onClick = { deleteTarget = null }) { Text("Batal") }
            }
        )
    }
}
