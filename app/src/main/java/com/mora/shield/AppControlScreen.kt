package com.mora.shield

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlin.concurrent.thread

data class ManagedApp(
    val packageName: String,
    val label: String,
    val icon: androidx.compose.ui.graphics.ImageBitmap?,
    val disabled: Boolean,
    val hidden: Boolean
)

object AppControlManager {
    private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
    private val protectedPackages = setOf("com.mora.shield")
    private val protectedPrefixes = listOf("com.android.", "com.google.android.", "com.miui.", "com.xiaomi.", "android.")

    fun isSafeThirdPartyPackage(packageName: String): Boolean =
        packagePattern.matches(packageName) &&
            packageName !in protectedPackages &&
            packageName != "android" &&
            protectedPrefixes.none { packageName.startsWith(it) }

    fun parsePackages(output: String): Set<String> = output.lineSequence()
        .map { it.trim().removePrefix("package:") }
        .filter { isSafeThirdPartyPackage(it) }
        .toSet()

    fun parseLauncherComponents(output: String, packageName: String): Set<String> =
        output.lineSequence()
            .map { it.trim().substringBefore(' ') }
            .filter {
                it.startsWith("$packageName/") &&
                    Regex(Regex.escape(packageName) + "/[A-Za-z0-9_.$]+").matches(it)
            }
            .toSet()

    private const val HIDDEN_LAUNCHER_PREFIX = "hidden_launcher:"

    private fun hiddenPackages(context: Context): Set<String> =
        context.getSharedPreferences("app_control", Context.MODE_PRIVATE).all.keys
            .filter { it.startsWith(HIDDEN_LAUNCHER_PREFIX) }
            .map { it.removePrefix(HIDDEN_LAUNCHER_PREFIX) }
            .toSet()

    fun list(context: Context): List<ManagedApp> {
        val pm = context.packageManager
        val installed = installedUserApps(context, PackageManager.MATCH_DISABLED_COMPONENTS)
            .filter { isSafeThirdPartyPackage(it.packageName) }
        val disabled = parsePackages(Root.sh("pm list packages -3 -d --user 0 2>/dev/null").out)
        val hidden = hiddenPackages(context)
        return installed.map { info ->
            val icon = try { pm.getApplicationIcon(info).toBitmap(96, 96).asImageBitmap() } catch (_: Exception) { null }
            ManagedApp(
                info.packageName,
                try { pm.getApplicationLabel(info).toString() } catch (_: Exception) { info.packageName },
                icon,
                info.packageName in disabled || !info.enabled,
                info.packageName in hidden
            )
        }.sortedWith(compareBy<ManagedApp> { it.disabled }.thenBy { it.label.lowercase() })
    }

    fun setDisabled(packageName: String, disabled: Boolean): Root.Result {
        if (!isSafeThirdPartyPackage(packageName)) return Root.Result(2, "Paket tidak diizinkan untuk dikendalikan")
        val command = if (disabled) "pm disable-user --user 0" else "pm enable --user 0"
        return Root.sh("$command '$packageName'")
    }

    /** Copot aplikasi pihak ketiga untuk user 0 (APK sistem tidak disentuh). */
    fun uninstallUserApp(packageName: String): Root.Result {
        if (!isSafeThirdPartyPackage(packageName)) return Root.Result(2, "Paket tidak diizinkan untuk dicopot")
        return Root.sh("pm uninstall --user 0 '$packageName'")
    }

    /** Detail paket untuk dialog: versi, UID, dan path APK. */
    fun detail(context: Context, packageName: String): List<Pair<String, String>> {
        val pm = context.packageManager
        return try {
            val info = if (android.os.Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION") pm.getPackageInfo(packageName, 0)
            }
            val appInfo = info.applicationInfo
            listOf(
                "Versi" to (info.versionName ?: "-"),
                "Kode versi" to (if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()).toString(),
                "UID" to (appInfo?.uid?.toString() ?: "-"),
                "Path APK" to (appInfo?.sourceDir ?: "-")
            )
        } catch (_: Exception) {
            listOf("Detail" to "Tidak bisa dibaca")
        }
    }

    fun setHidden(context: Context, packageName: String, hidden: Boolean): Root.Result {
        if (!isSafeThirdPartyPackage(packageName)) return Root.Result(2, "Paket tidak diizinkan untuk dikendalikan")
        val prefs = context.getSharedPreferences("app_control", Context.MODE_PRIVATE)
        val key = HIDDEN_LAUNCHER_PREFIX + packageName

        if (hidden) {
            val query = Root.sh("cmd package query-activities --brief --components --user 0 -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p '$packageName' 2>/dev/null")
            val components = parseLauncherComponents(query.out, packageName)
            if (components.isEmpty()) return Root.Result(3, query.out.ifBlank { "Komponen launcher tidak ditemukan; ROM mungkin tidak mendukung query-activities." })
            val changed = mutableListOf<String>()
            for (component in components) {
                val result = Root.sh("pm disable-user --user 0 '$component'")
                if (!result.ok) {
                    changed.forEach { Root.sh("pm enable --user 0 '$it'") }
                    return Root.Result(result.code, result.out)
                }
                changed += component
            }
            prefs.edit().putStringSet(key, components).apply()
            return Root.Result(0, "Ikon launcher disembunyikan; aplikasi tetap aktif.")
        }

        val components = prefs.getStringSet(key, null)?.toSet().orEmpty()
        if (components.isEmpty()) return Root.Result(3, "Data komponen launcher tidak ditemukan; tidak ada perubahan yang dilakukan.")
        for (component in components) {
            val result = Root.sh("pm enable --user 0 '$component'")
            if (!result.ok) return Root.Result(result.code, result.out)
        }
        prefs.edit().remove(key).apply()
        return Root.Result(0, "Ikon launcher ditampilkan kembali.")
    }
}

@Composable
fun AppControlScreen() {
    val context = LocalContext.current
    var apps by remember { mutableStateOf<List<ManagedApp>>(emptyList()) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("all") }
    var loading by remember { mutableStateOf(true) }
    var rootAvailable by remember { mutableStateOf<Boolean?>(null) }
    var pending by remember { mutableStateOf<ManagedApp?>(null) }
    var detailApp by remember { mutableStateOf<ManagedApp?>(null) }
    var pendingAction by remember { mutableStateOf("freeze") }
    var actionBusy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    fun reload() {
        loading = true
        thread {
            val hasRoot = Root.available()
            val result = if (hasRoot) AppControlManager.list(context.applicationContext) else emptyList()
            rootAvailable = hasRoot
            apps = result
            loading = false
        }
    }

    LaunchedEffect(Unit) { reload() }
    val visible = apps.filter { app ->
        val matches = query.isBlank() || app.label.contains(query, true) || app.packageName.contains(query, true)
        matches && when (filter) {
            "enabled" -> !app.disabled
            "disabled" -> app.disabled
            "hidden" -> app.hidden
            else -> true
        }
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PageIntro("Kontrol aplikasi", "Bekukan aplikasi atau sembunyikan ikon launcher tanpa menonaktifkannya.")
        if (rootAvailable == false) {
            MoraCard {
                Text("Akses root tidak tersedia", fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
                Text("Izinkan Mora Shield melalui KernelSU-Next atau Magisk, lalu muat ulang.")
                Button(onClick = { reload() }) { Text("Periksa root lagi") }
            }
        } else {
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                label = { Text("Cari nama atau package") },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp)
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = filter == "all", onClick = { filter = "all" }, label = { Text("Semua") })
                FilterChip(selected = filter == "enabled", onClick = { filter = "enabled" }, label = { Text("Aktif") })
                FilterChip(selected = filter == "disabled", onClick = { filter = "disabled" }, label = { Text("Dibekukan") })
                FilterChip(selected = filter == "hidden", onClick = { filter = "hidden" }, label = { Text("Disembunyikan") })
                TextButton(onClick = { reload() }) { Text("Muat ulang") }
                TextButton(onClick = {
                    val report = buildString {
                        appendLine("Mora Shield — Inventaris Aplikasi")
                        appendLine("Total: ${apps.size} aplikasi pihak ketiga")
                        appendLine()
                        apps.forEach { app ->
                            appendLine("${app.label}\t${app.packageName}\t${if (app.disabled) "DIBEKUKAN" else "AKTIF"}${if (app.hidden) "\tDISEMBUNYIKAN" else ""}")
                        }
                    }
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_SUBJECT, "Inventaris Aplikasi Mora Shield")
                        putExtra(android.content.Intent.EXTRA_TEXT, report)
                    }
                    context.startActivity(android.content.Intent.createChooser(send, "Ekspor inventaris aplikasi"))
                }) { Text("Ekspor") }
            }
            Text("${visible.size} aplikasi · ${apps.count { it.disabled }} dibekukan · ${apps.count { it.hidden }} disembunyikan", style = MaterialTheme.typography.labelMedium)
            if (loading) {
                Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator()
                    Text("Memindai aplikasi…", Modifier.padding(top = 8.dp))
                }
            } else if (visible.isEmpty()) {
                EmptyHint("Tidak ada aplikasi yang cocok.")
            } else {
                LazyColumn(
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(visible, key = { it.packageName }) { app ->
                        MoraCard {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (app.icon != null) Image(app.icon, null, Modifier.size(42.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(app.label, fontWeight = FontWeight.SemiBold)
                                    Text(app.packageName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(when { app.disabled -> "Dibekukan · tidak berjalan"; app.hidden -> "Aktif · ikon disembunyikan"; else -> "Aktif · terlihat di launcher" }, style = MaterialTheme.typography.labelSmall,
                                        color = if (app.disabled) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                                }
                                Column(horizontalAlignment = Alignment.End) {
                                    Button(enabled = !actionBusy, onClick = { pendingAction = "freeze"; pending = app }) { Text(if (app.disabled) "Aktifkan" else "Bekukan") }
                                    TextButton(enabled = !actionBusy && !app.disabled, onClick = { pendingAction = "hide"; pending = app }) { Text(if (app.hidden) "Tampilkan" else "Sembunyikan") }
                                    TextButton(enabled = !actionBusy, onClick = { detailApp = app }) { Text("Detail") }
                                }
                            }
                        }
                    }
                }
            }
        }
        status?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        Text("Sembunyikan menonaktifkan komponen ikon launcher saja. Aplikasi tetap terpasang dan dapat berjalan, serta paketnya tetap terlihat melalui Settings, ADB, dan pemeriksaan sistem. Aplikasi sistem dan Mora Shield dilindungi.",
            Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    detailApp?.let { app ->
        AlertDialog(
            onDismissRequest = { detailApp = null },
            title = { Text(app.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(app.packageName, style = MaterialTheme.typography.bodyMedium)
                    InfoList(
                        listOf(
                            "Status" to when {
                                app.disabled -> "Dibekukan"
                                app.hidden -> "Aktif, ikon disembunyikan"
                                else -> "Aktif"
                            }
                        ) + AppControlManager.detail(context, app.packageName)
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = !actionBusy, onClick = {
                    detailApp = null
                    pendingAction = "uninstall"
                    pending = app
                }) { Text("Copot untuk user 0", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { detailApp = null }) { Text("Tutup") } }
        )
    }

    pending?.let { app ->
        val hiding = pendingAction == "hide"
        val uninstalling = pendingAction == "uninstall"
        val disabling = !app.disabled
        AlertDialog(
            onDismissRequest = { if (!actionBusy) pending = null },
            title = { Text(when { uninstalling -> "Copot aplikasi?"; hiding && app.hidden -> "Tampilkan aplikasi?"; hiding -> "Sembunyikan aplikasi?"; disabling -> "Bekukan aplikasi?"; else -> "Aktifkan aplikasi?" }) },
            text = { Text(when {
                uninstalling -> "${app.label} akan dicopot untuk user 0. Data aplikasi dapat ikut terhapus."
                hiding && app.hidden -> "${app.label} akan ditampilkan kembali di launcher. Aplikasi tetap aktif."
                hiding -> "${app.label} tetap terpasang dan dapat berjalan. Hanya komponen ikon launcher yang dinonaktifkan; aplikasi masih dapat dipanggil melalui intent atau tautan, dan paket tetap terlihat melalui Settings/ADB."
                disabling -> "${app.label} akan dinonaktifkan untuk pengguna saat ini. Data tidak dihapus, tetapi aplikasi tidak dapat dijalankan."
                else -> "${app.label} akan diaktifkan kembali. Data aplikasi tetap dipertahankan."
            }) },
            confirmButton = {
                TextButton(enabled = !actionBusy, onClick = {
                    actionBusy = true
                    pending = null
                    thread {
                        val result = when {
                            uninstalling -> AppControlManager.uninstallUserApp(app.packageName)
                            hiding -> AppControlManager.setHidden(context.applicationContext, app.packageName, !app.hidden)
                            else -> AppControlManager.setDisabled(app.packageName, disabling)
                        }
                        apps = if (result.ok) AppControlManager.list(context.applicationContext) else apps
                        status = if (result.ok) when {
                            uninstalling -> "${app.label} berhasil dicopot."
                            hiding && app.hidden -> "${app.label} ditampilkan kembali."
                            hiding -> "${app.label} disembunyikan dari launcher."
                            disabling -> "${app.label} berhasil dibekukan."
                            else -> "${app.label} berhasil diaktifkan."
                        } else "Gagal mengubah ${app.label}: ${result.out.take(160)}"
                        actionBusy = false
                    }
                }) { Text(when { uninstalling -> "Copot"; hiding && app.hidden -> "Tampilkan"; hiding -> "Sembunyikan"; disabling -> "Bekukan"; else -> "Aktifkan" }) }
            },
            dismissButton = { TextButton(enabled = !actionBusy, onClick = { pending = null }) { Text("Batal") } }
        )
    }
}
