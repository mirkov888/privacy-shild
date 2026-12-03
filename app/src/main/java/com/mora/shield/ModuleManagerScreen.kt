package com.mora.shield

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Satu modul root terpasang (KernelSU / Magisk / APatch). */
private data class RootModule(
    val dir: String,
    val id: String,
    val name: String,
    val version: String,
    val versionCode: Int,
    val author: String,
    val description: String,
    val updateJson: String,
    val disabled: Boolean,
    val pendingRemove: Boolean,
    val pendingUpdate: Boolean,
    val hasAction: Boolean,
    val hasWebUi: Boolean
)

/** Info update dari file updateJson modul (format standar Magisk/KernelSU). */
private data class ModuleUpdate(
    val version: String,
    val versionCode: Int,
    val zipUrl: String,
    val changelog: String
)

/**
 * Manajer modul root (ala Ax Manager): daftar modul terpasang, aktif/nonaktif,
 * hapus, pasang dari ZIP, dan reboot. Perubahan berlaku setelah reboot.
 */
@Composable
fun ModuleManagerScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var managerName by remember { mutableStateOf("Mendeteksi...") }
    var installerCmd by remember { mutableStateOf<String?>(null) }
    var modules by remember { mutableStateOf<List<RootModule>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var pendingZip by remember { mutableStateOf<File?>(null) }
    var confirmRemove by remember { mutableStateOf<RootModule?>(null) }
    var confirmReboot by remember { mutableStateOf(false) }
    var installOutput by remember { mutableStateOf<String?>(null) }
    var actionOutput by remember { mutableStateOf<Pair<String, String>?>(null) }
    var updateStates by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var availableUpdates by remember { mutableStateOf<Map<String, ModuleUpdate>>(emptyMap()) }
    var checkingUpdates by remember { mutableStateOf(false) }

    fun toast(text: String) {
        Store.message = text
    }

    fun refresh() {
        if (busy) return
        busy = true
        scope.launch {
            val detected = withContext(Dispatchers.IO) { detectManager() }
            managerName = detected.first
            installerCmd = detected.second
            modules = withContext(Dispatchers.IO) { listModules() }
            busy = false
        }
    }

    fun checkModuleUpdate(module: RootModule) {
        scope.launch {
            updateStates = updateStates + (module.dir to "Memeriksa...")
            val info = withContext(Dispatchers.IO) { fetchModuleUpdate(module.updateJson) }
            when {
                info == null -> updateStates = updateStates + (module.dir to "Gagal memeriksa update")
                info.versionCode > module.versionCode -> {
                    availableUpdates = availableUpdates + (module.dir to info)
                    updateStates = updateStates + (module.dir to "Update tersedia: ${info.version}")
                }
                else -> updateStates = updateStates + (module.dir to "Sudah versi terbaru")
            }
        }
    }

    fun checkAllUpdates() {
        val targets = modules.filter { it.updateJson.isNotBlank() }
        if (targets.isEmpty()) {
            toast("Tidak ada modul dengan updateJson")
            return
        }
        checkingUpdates = true
        scope.launch {
            targets.forEach { module ->
                val info = withContext(Dispatchers.IO) { fetchModuleUpdate(module.updateJson) }
                when {
                    info == null -> updateStates = updateStates + (module.dir to "Gagal memeriksa update")
                    info.versionCode > module.versionCode -> {
                        availableUpdates = availableUpdates + (module.dir to info)
                        updateStates = updateStates + (module.dir to "Update tersedia: ${info.version}")
                    }
                    else -> updateStates = updateStates + (module.dir to "Sudah versi terbaru")
                }
            }
            checkingUpdates = false
        }
    }

    fun downloadAndInstall(module: RootModule, update: ModuleUpdate) {
        busy = true
        status = "Mengunduh update ${module.name}..."
        scope.launch {
            val file = withContext(Dispatchers.IO) {
                runCatching {
                    val target = File(context.cacheDir, "module_update_${module.id}.zip")
                    downloadFile(update.zipUrl, target)
                    target
                }.getOrNull()
            }
            busy = false
            status = ""
            if (file != null) pendingZip = file else toast("Gagal mengunduh update")
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val file = withContext(Dispatchers.IO) {
                    runCatching {
                        val target = File(context.cacheDir, "module_install.zip")
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            target.outputStream().use { output -> input.copyTo(output) }
                        } ?: throw IllegalStateException("Tidak bisa membaca file")
                        target
                    }.getOrNull()
                }
                if (file != null) pendingZip = file else toast("Gagal membaca file ZIP")
            }
        }
    }

    LaunchedEffect(Unit) { refresh() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Manajer Modul", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "Pasang dan kelola modul KernelSU / Magisk / APatch. Perubahan berlaku setelah reboot.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        item {
            MoraCard {
                SectionHeader("Root manager", managerName)
                Text(
                    "${modules.size} modul terpasang. Pasang hanya ZIP dari sumber tepercaya — modul berjalan dengan akses root penuh.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { picker.launch(arrayOf("*/*")) },
                        enabled = !busy && installerCmd != null
                    ) { Text("Pasang modul (.zip)") }
                    OutlinedButton(onClick = { refresh() }, enabled = !busy) { Text("Muat ulang") }
                }
                if (installerCmd == null && !busy) {
                    Text(
                        "Pemasang modul tidak ditemukan (ksud/magisk/apd). Daftar modul tetap bisa dilihat.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                OutlinedButton(onClick = { confirmReboot = true }, enabled = !busy) { Text("Reboot sekarang") }
                OutlinedButton(onClick = { checkAllUpdates() }, enabled = !busy && !checkingUpdates) {
                    Text(if (checkingUpdates) "Memeriksa update..." else "Cek semua update modul")
                }
                if (status.isNotBlank()) {
                    Text(status, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }

        if (installOutput != null) {
            item {
                MoraCard {
                    SectionHeader("Hasil pemasangan")
                    SelectionContainer {
                        Text(installOutput ?: "", fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(onClick = { installOutput = null }) { Text("Tutup") }
                }
            }
        }

        if (actionOutput != null) {
            item {
                MoraCard {
                    SectionHeader("Action: " + (actionOutput?.first ?: ""))
                    SelectionContainer {
                        Text(actionOutput?.second ?: "", fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(onClick = { actionOutput = null }) { Text("Tutup") }
                }
            }
        }

        if (modules.isEmpty() && !busy) {
            item { EmptyHint("Tidak ada modul terpasang, atau akses root belum diberikan.") }
        }

        items(modules, key = { it.dir }) { module ->
            MoraCard {
                Row {
                    Column(Modifier.weight(1f)) {
                        Text(module.name.ifBlank { module.id }, style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold)
                        Text(
                            listOf(module.version, module.author).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    when {
                        module.pendingRemove -> StatusChip("Akan dihapus")
                        module.disabled -> StatusChip("Nonaktif")
                        module.pendingUpdate -> StatusChip("Update tertunda")
                        else -> StatusChip("Aktif")
                    }
                }
                if (module.description.isNotBlank()) {
                    Text(module.description, style = MaterialTheme.typography.bodyMedium)
                }
                Text(module.dir, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (module.updateJson.isNotBlank()) {
                    val update = availableUpdates[module.dir]
                    val state = updateStates[module.dir]
                    if (state != null) {
                        Text(state, style = MaterialTheme.typography.bodySmall,
                            color = if (update != null) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (update != null && update.changelog.isNotBlank()) {
                        Text(update.changelog, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { checkModuleUpdate(module) }, enabled = !busy) {
                            Text("Cek update")
                        }
                        if (update != null) {
                            Button(onClick = { downloadAndInstall(module, update) }, enabled = !busy && installerCmd != null) {
                                Text("Unduh & pasang ${update.version}")
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (module.disabled) {
                        Button(onClick = {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    Root.sh("rm -f " + Root.quote(module.dir + "/disable")).ok
                                }
                                toast(if (ok) "${module.name} diaktifkan — reboot untuk menerapkan" else "Gagal mengaktifkan")
                                refresh()
                            }
                        }, enabled = !busy) { Text("Aktifkan") }
                    } else {
                        OutlinedButton(onClick = {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) {
                                    Root.sh("touch " + Root.quote(module.dir + "/disable")).ok
                                }
                                toast(if (ok) "${module.name} dinonaktifkan — reboot untuk menerapkan" else "Gagal menonaktifkan")
                                refresh()
                            }
                        }, enabled = !busy) { Text("Nonaktifkan") }
                    }
                    OutlinedButton(onClick = { confirmRemove = module }, enabled = !busy) { Text("Hapus") }
                }
                if (module.hasAction || module.hasWebUi) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (module.hasAction) {
                            Button(onClick = {
                                busy = true
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) {
                                        Root.sh(
                                            "cd " + Root.quote(module.dir) +
                                                " && MODDIR=" + Root.quote(module.dir) + " sh action.sh"
                                        )
                                    }
                                    busy = false
                                    actionOutput = module.name.ifBlank { module.id } to
                                        r.out.ifEmpty { "(tidak ada output, kode keluar ${r.code})" }
                                }
                            }, enabled = !busy) { Text("Action") }
                        }
                        if (module.hasWebUi) {
                            OutlinedButton(onClick = {
                                Store.pendingWebUiDir = module.dir
                                Store.pendingWebUiId = module.id
                                Store.pendingWebUiName = module.name.ifBlank { module.id }
                                Store.pendingWebUiInfo = org.json.JSONObject()
                                    .put("id", module.id)
                                    .put("name", module.name)
                                    .put("version", module.version)
                                    .put("author", module.author)
                                    .put("description", module.description)
                                    .put("dir", module.dir)
                                    .toString()
                                Store.requestedTab = 21
                            }, enabled = !busy) { Text("WebUI") }
                        }
                    }
                }
            }
        }
    }

    if (pendingZip != null) {
        val zip = pendingZip
        AlertDialog(
            onDismissRequest = { pendingZip = null },
            title = { Text("Pasang modul ini?") },
            text = {
                Text(
                    "File: ${zip?.name} (${(zip?.length() ?: 0) / 1024} KB)\n\n" +
                        "Modul akan dipasang lewat $managerName dan berjalan dengan akses root. " +
                        "Pastikan kamu percaya sumber ZIP ini."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val file = pendingZip
                    pendingZip = null
                    val cmd = installerCmd
                    if (file != null && cmd != null) {
                        busy = true
                        status = "Memasang modul..."
                        scope.launch {
                            val r = withContext(Dispatchers.IO) {
                                Root.sh(cmd + " " + Root.quote(file.absolutePath))
                            }
                            busy = false
                            status = ""
                            installOutput = r.out.ifEmpty { "(tidak ada output)" }
                            toast(if (r.ok) "Modul terpasang — reboot untuk menerapkan" else "Pemasangan gagal, lihat output")
                            refresh()
                        }
                    }
                }) { Text("Pasang") }
            },
            dismissButton = {
                TextButton(onClick = { pendingZip = null }) { Text("Batal") }
            }
        )
    }

    if (confirmRemove != null) {
        val module = confirmRemove
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Hapus modul?") },
            text = {
                Text(
                    "${module?.name} akan ditandai untuk dihapus dan benar-benar terhapus setelah reboot. " +
                        "Data modul di /data/adb mungkin tertinggal."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = confirmRemove
                    confirmRemove = null
                    if (target != null) {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                Root.sh("touch " + Root.quote(target.dir + "/remove")).ok
                            }
                            toast(if (ok) "${target.name} ditandai untuk dihapus — reboot untuk menerapkan" else "Gagal menandai penghapusan")
                            refresh()
                        }
                    }
                }) { Text("Hapus") }
            },
            dismissButton = {
                TextButton(onClick = { confirmRemove = null }) { Text("Batal") }
            }
        )
    }

    if (confirmReboot) {
        AlertDialog(
            onDismissRequest = { confirmReboot = false },
            title = { Text("Reboot sekarang?") },
            text = { Text("Perangkat akan dimulai ulang untuk menerapkan perubahan modul.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmReboot = false
                    scope.launch {
                        withContext(Dispatchers.IO) { Root.sh("svc power reboot || reboot") }
                    }
                }) { Text("Reboot") }
            },
            dismissButton = {
                TextButton(onClick = { confirmReboot = false }) { Text("Batal") }
            }
        )
    }
}

/** Deteksi root manager + perintah pemasang. Mengembalikan Pair(nama, perintahInstal?). */
private fun detectManager(): Pair<String, String?> {
    val out = Root.sh(
        "echo \"ksud:\$(command -v ksud 2>/dev/null || ls /data/adb/ksud 2>/dev/null)\"; " +
            "echo \"magisk:\$(command -v magisk 2>/dev/null)\"; " +
            "echo \"apd:\$(command -v apd 2>/dev/null || ls /data/adb/apd /data/adb/ap/bin/apd 2>/dev/null | head -n 1)\""
    ).out
    var ksud = ""
    var magisk = ""
    var apd = ""
    out.lines().forEach { line ->
        when {
            line.startsWith("ksud:") -> ksud = line.removePrefix("ksud:").trim()
            line.startsWith("magisk:") -> magisk = line.removePrefix("magisk:").trim()
            line.startsWith("apd:") -> apd = line.removePrefix("apd:").trim()
        }
    }
    return when {
        ksud.isNotBlank() -> "KernelSU" to "$ksud module install"
        magisk.isNotBlank() -> "Magisk" to "$magisk --install-module"
        apd.isNotBlank() -> "APatch" to "$apd module install"
        else -> "Tidak terdeteksi" to null
    }
}

/** Pindai direktori modul dan parse module.prop masing-masing. */
private fun listModules(): List<RootModule> {
    val script = """
        for d in /data/adb/modules /data/adb/ksu/modules /data/adb/ap/modules; do
          [ -d "${'$'}d" ] || continue
          for m in "${'$'}d"/*/; do
            [ -f "${'$'}m/module.prop" ] || continue
            echo "===DIR:${'$'}m"
            cat "${'$'}m/module.prop"
            [ -f "${'$'}m/disable" ] && echo "===STATE:disabled"
            [ -f "${'$'}m/remove" ] && echo "===STATE:remove"
            [ -f "${'$'}m/update" ] && echo "===STATE:update"
            [ -f "${'$'}m/action.sh" ] && echo "===STATE:action"
            [ -f "${'$'}m/webroot/index.html" ] && echo "===STATE:webui"
          done
        done
    """.trimIndent()
    val out = Root.sh(script).out
    val result = mutableListOf<RootModule>()
    var dir: String? = null
    var props = mutableMapOf<String, String>()
    var disabled = false
    var remove = false
    var update = false
    var action = false
    var webui = false

    fun flush() {
        val d = dir ?: return
        result.add(
            RootModule(
                dir = d.trimEnd('/'),
                id = props["id"] ?: d.trimEnd('/').substringAfterLast('/'),
                name = props["name"] ?: "",
                version = props["version"] ?: "",
                versionCode = props["versionCode"]?.toIntOrNull() ?: 0,
                author = props["author"] ?: "",
                description = props["description"] ?: "",
                updateJson = props["updateJson"] ?: "",
                disabled = disabled,
                pendingRemove = remove,
                pendingUpdate = update,
                hasAction = action,
                hasWebUi = webui
            )
        )
    }

    out.lines().forEach { line ->
        when {
            line.startsWith("===DIR:") -> {
                flush()
                dir = line.removePrefix("===DIR:")
                props = mutableMapOf()
                disabled = false
                remove = false
                update = false
                action = false
                webui = false
            }
            line == "===STATE:disabled" -> disabled = true
            line == "===STATE:remove" -> remove = true
            line == "===STATE:update" -> update = true
            line == "===STATE:action" -> action = true
            line == "===STATE:webui" -> webui = true
            line.contains('=') -> {
                val key = line.substringBefore('=').trim()
                val value = line.substringAfter('=').trim()
                if (key.isNotEmpty()) props[key] = value
            }
        }
    }
    flush()
    return result.distinctBy { it.dir }.sortedBy { it.name.lowercase() }
}

/** Ambil info update dari URL updateJson modul. Null bila gagal. */
private fun fetchModuleUpdate(url: String): ModuleUpdate? {
    return try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 15000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "MoraShield")
        val text = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        val j = JSONObject(text)
        ModuleUpdate(
            version = j.optString("version", "?"),
            versionCode = j.optInt("versionCode", 0),
            zipUrl = j.optString("zipUrl", ""),
            changelog = j.optString("changelog", "")
        ).takeIf { it.zipUrl.isNotBlank() }
    } catch (_: Exception) {
        null
    }
}

/** Unduh file dari URL ke target (mengikuti redirect). */
private fun downloadFile(url: String, target: File) {
    val conn = URL(url).openConnection() as HttpURLConnection
    conn.connectTimeout = 20000
    conn.readTimeout = 60000
    conn.instanceFollowRedirects = true
    conn.setRequestProperty("User-Agent", "MoraShield")
    conn.inputStream.use { input ->
        target.outputStream().use { output -> input.copyTo(output) }
    }
    conn.disconnect()
    check(target.length() > 0) { "File kosong" }
}
