package com.mora.shield

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlin.concurrent.thread

data class ManagedApp(
    val packageName: String,
    val label: String,
    val icon: androidx.compose.ui.graphics.ImageBitmap?,
    val disabled: Boolean,
    val hidden: Boolean,
    val isSystem: Boolean = false,
    val isProtected: Boolean = false
)

object AppControlManager {
    private val packagePattern = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
    private val protectedPackages = setOf("com.mora.shield")
    private val protectedPrefixes = listOf("com.android.", "com.google.android.", "com.miui.", "com.xiaomi.", "android.")

    /** Komponen inti yang tidak boleh dibekukan/dicopot (dari Mora System Manager). */
    private val protectedSystemPackages = setOf(
        "android", "com.mora.shield",
        "com.android.systemui", "com.android.settings",
        "com.android.phone", "com.android.server.telecom",
        "com.android.providers.settings", "com.android.providers.media",
        "com.android.packageinstaller", "com.google.android.packageinstaller",
        "com.android.permissioncontroller", "com.android.shell",
        "com.android.bluetooth", "com.android.nfc",
        "com.android.providers.telephony", "com.android.providers.contacts",
        "com.android.providers.downloads",
        "com.android.networkstack", "com.android.networkstack.tethering"
    )

    fun isSafeThirdPartyPackage(packageName: String): Boolean =
        packagePattern.matches(packageName) &&
            packageName !in protectedPackages &&
            packageName != "android" &&
            protectedPrefixes.none { packageName.startsWith(it) }

    /** Boleh dikendalikan (bekukan/copot/sembunyikan): pola valid dan bukan komponen inti. */
    fun isControllable(packageName: String): Boolean =
        packagePattern.matches(packageName) && packageName !in protectedSystemPackages

    fun isProtectedSystem(packageName: String): Boolean =
        packageName in protectedSystemPackages

    fun parsePackages(output: String): Set<String> = output.lineSequence()
        .map { it.trim().removePrefix("package:") }
        .filter { isSafeThirdPartyPackage(it) }
        .toSet()

    private fun parseAllPackages(output: String): Set<String> = output.lineSequence()
        .map { it.trim().removePrefix("package:") }
        .filter { packagePattern.matches(it) }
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
        val installed = installedUserApps(context, PackageManager.MATCH_DISABLED_COMPONENTS, includeSystem = true)
            .filter { packagePattern.matches(it.packageName) }
        val disabled = parseAllPackages(Root.sh("pm list packages -d --user 0 2>/dev/null").out)
        val hidden = hiddenPackages(context)
        return installed.map { info ->
            val icon = try { pm.getApplicationIcon(info).toBitmap(96, 96).asImageBitmap() } catch (_: Exception) { null }
            ManagedApp(
                info.packageName,
                try { pm.getApplicationLabel(info).toString() } catch (_: Exception) { info.packageName },
                icon,
                info.packageName in disabled || !info.enabled,
                info.packageName in hidden,
                (info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0,
                isProtectedSystem(info.packageName)
            )
        }.sortedWith(compareBy<ManagedApp> { it.disabled }.thenBy { it.label.lowercase() })
    }

    fun setDisabled(packageName: String, disabled: Boolean): Root.Result {
        if (!isControllable(packageName)) return Root.Result(2, "Paket tidak diizinkan untuk dikendalikan")
        val command = if (disabled) "pm disable-user --user 0" else "pm enable --user 0"
        return Root.sh("$command '$packageName'")
    }

    /** Copot aplikasi pihak ketiga untuk user 0 (APK sistem tidak disentuh). */
    fun uninstallUserApp(packageName: String): Root.Result {
        if (!isControllable(packageName)) return Root.Result(2, "Paket tidak diizinkan untuk dicopot")
        return Root.sh("pm uninstall --user 0 '$packageName'")
    }

    private fun sysAppModuleId(packageName: String): String =
        "mora_sysapp_" + packageName.replace(Regex("[^A-Za-z0-9_]"), "_")

    /** Apakah aplikasi ini dijadikan sistem oleh Mora Shield (modul overlay ada)? */
    fun isMoraSystemApp(packageName: String): Boolean {
        if (!packagePattern.matches(packageName)) return false
        return Root.sh("test -d /data/adb/modules/${sysAppModuleId(packageName)} && echo YES").out.contains("YES")
    }

    /**
     * Jadikan aplikasi pihak ketiga sebagai aplikasi sistem lewat modul
     * KernelSU/Magisk (overlay system/app). Berlaku setelah reboot.
     */
    fun makeSystemApp(context: Context, packageName: String): Root.Result {
        if (!packagePattern.matches(packageName) || packageName == "com.mora.shield") {
            return Root.Result(2, "Paket tidak diizinkan")
        }
        val pm = context.packageManager
        val info = try {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION") pm.getPackageInfo(packageName, 0)
            }
        } catch (_: Exception) {
            return Root.Result(3, "Paket tidak ditemukan")
        }
        val appInfo = info.applicationInfo ?: return Root.Result(3, "Info aplikasi kosong")
        if ((appInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0) {
            return Root.Result(4, "Sudah aplikasi sistem")
        }
        val baseApk = appInfo.sourceDir ?: return Root.Result(3, "Path APK tidak diketahui")
        val splits = appInfo.splitSourceDirs?.toList() ?: emptyList()
        val label = try { pm.getApplicationLabel(appInfo).toString() } catch (_: Exception) { packageName }
        val safeName = label.replace(Regex("[^A-Za-z0-9]"), "").ifBlank { "App" }
        val moduleId = sysAppModuleId(packageName)
        val dir = "/data/adb/modules/$moduleId/system/app/$safeName"
        val copies = (listOf(baseApk) + splits).joinToString("\n") { path ->
            val fileName = path.substringAfterLast('/')
            "cp ${Root.quote(path)} ${Root.quote("$dir/$fileName")} || exit 6"
        }
        val script = """
            mkdir -p ${Root.quote(dir)} || exit 5
            $copies
            chmod 755 /data/adb/modules/$moduleId /data/adb/modules/$moduleId/system /data/adb/modules/$moduleId/system/app ${Root.quote(dir)}
            chmod 644 ${Root.quote(dir)}/*.apk
            chown -R 0:0 /data/adb/modules/$moduleId
            printf 'id=%s\nname=%s (Sistem)\nversion=1.0\nversionCode=1\nauthor=Mora Shield\ndescription=Menjadikan %s aplikasi sistem (overlay system/app)\n' ${Root.quote(moduleId)} ${Root.quote(label)} ${Root.quote(packageName)} > /data/adb/modules/$moduleId/module.prop
            echo OK
        """.trimIndent()
        return Root.sh(script)
    }

    /** Kembalikan aplikasi sistem buatan Mora Shield jadi aplikasi biasa (hapus modul). */
    fun revertSystemApp(packageName: String): Root.Result {
        if (!packagePattern.matches(packageName)) return Root.Result(2, "Paket tidak diizinkan")
        return Root.sh("rm -rf /data/adb/modules/${sysAppModuleId(packageName)} && echo OK")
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
        if (!isControllable(packageName)) return Root.Result(2, "Paket tidak diizinkan untuk dikendalikan")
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
    var typeFilter by remember { mutableStateOf("user") }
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
        val matchesType = when (typeFilter) {
            "user" -> !app.isSystem
            "system" -> app.isSystem
            else -> true
        }
        matches && matchesType && when (filter) {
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
                placeholder = { Text("Cari nama atau package") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Filled.Close, contentDescription = "Hapus pencarian")
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(22.dp)
            )
            Text("Jenis", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = typeFilter == "user", onClick = { typeFilter = "user" }, label = { Text("Pihak ketiga") })
                FilterChip(selected = typeFilter == "system", onClick = { typeFilter = "system" }, label = { Text("Sistem") })
                FilterChip(selected = typeFilter == "all", onClick = { typeFilter = "all" }, label = { Text("Semua jenis") })
            }
            if (typeFilter != "user") {
                Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.errorContainer) {
                    Text(
                        "Mode aplikasi sistem: membekukan/mencopot aplikasi sistem yang salah bisa menyebabkan bootloop. Komponen inti dilindungi dan tidak bisa diubah.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
            Text("Status", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = filter == "all", onClick = { filter = "all" }, label = { Text("Semua") })
                FilterChip(selected = filter == "enabled", onClick = { filter = "enabled" }, label = { Text("Aktif") })
                FilterChip(selected = filter == "disabled", onClick = { filter = "disabled" }, label = { Text("Dibekukan") })
                FilterChip(selected = filter == "hidden", onClick = { filter = "hidden" }, label = { Text("Disembunyikan") })
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${visible.size} aplikasi · ${apps.count { it.disabled }} dibekukan · ${apps.count { it.hidden }} disembunyikan", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                IconButton(onClick = { reload() }) { Icon(Icons.Filled.Refresh, contentDescription = "Muat ulang") }
                IconButton(onClick = {
                    val report = buildString {
                        appendLine("Mora Shield — Inventaris Aplikasi")
                        appendLine("Total: ${apps.size} aplikasi (${apps.count { it.isSystem }} sistem, ${apps.count { !it.isSystem }} pihak ketiga)")
                        appendLine()
                        apps.forEach { app ->
                            appendLine("${app.label}\t${app.packageName}\t${if (app.isSystem) "SISTEM" else "PIHAK KETIGA"}\t${if (app.disabled) "DIBEKUKAN" else "AKTIF"}${if (app.hidden) "\tDISEMBUNYIKAN" else ""}")
                        }
                    }
                    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(android.content.Intent.EXTRA_SUBJECT, "Inventaris Aplikasi Mora Shield")
                        putExtra(android.content.Intent.EXTRA_TEXT, report)
                    }
                    context.startActivity(android.content.Intent.createChooser(send, "Ekspor inventaris aplikasi"))
                }) { Icon(Icons.Filled.Share, contentDescription = "Ekspor inventaris") }
            }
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
                        var menuOpen by remember { mutableStateOf(false) }
                        MoraCard(onClick = { detailApp = app }) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (app.icon != null) Image(app.icon, null, Modifier.size(42.dp).alpha(if (app.disabled) 0.45f else 1f))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(app.label, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(app.packageName, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        StatusChip(
                                            text = when {
                                                app.isProtected -> "Dilindungi"
                                                app.disabled -> "Dibekukan"
                                                app.hidden -> "Disembunyikan"
                                                else -> "Aktif"
                                            },
                                            container = when {
                                                app.isProtected -> MaterialTheme.colorScheme.secondaryContainer
                                                app.disabled -> MaterialTheme.colorScheme.errorContainer
                                                app.hidden -> MaterialTheme.colorScheme.tertiaryContainer
                                                else -> MaterialTheme.colorScheme.primaryContainer
                                            },
                                            content = when {
                                                app.isProtected -> MaterialTheme.colorScheme.onSecondaryContainer
                                                app.disabled -> MaterialTheme.colorScheme.onErrorContainer
                                                app.hidden -> MaterialTheme.colorScheme.onTertiaryContainer
                                                else -> MaterialTheme.colorScheme.onPrimaryContainer
                                            }
                                        )
                                        if (app.isSystem) Text("Sistem", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                if (app.isProtected) {
                                    Icon(Icons.Filled.Lock, contentDescription = "Dilindungi", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                                } else {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        FilledTonalButton(enabled = !actionBusy, onClick = { pendingAction = "freeze"; pending = app }) { Text(if (app.disabled) "Aktifkan" else "Bekukan") }
                                        Box {
                                            IconButton(onClick = { menuOpen = true }) {
                                                Icon(Icons.Filled.MoreVert, contentDescription = "Aksi lainnya")
                                            }
                                            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                                DropdownMenuItem(
                                                    text = { Text(if (app.hidden) "Tampilkan ikon" else "Sembunyikan ikon") },
                                                    enabled = !actionBusy && !app.disabled,
                                                    onClick = { menuOpen = false; pendingAction = "hide"; pending = app }
                                                )
                                                DropdownMenuItem(
                                                    text = { Text("Detail") },
                                                    onClick = { menuOpen = false; detailApp = app }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        status?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        Text("Sembunyikan menonaktifkan komponen ikon launcher saja. Aplikasi tetap terpasang dan dapat berjalan, serta paketnya tetap terlihat melalui Settings, ADB, dan pemeriksaan sistem. Komponen inti (SystemUI, Settings, telepon, installer, dll.) dan Mora Shield dilindungi. Membekukan/mencopot aplikasi sistem yang salah bisa menyebabkan bootloop — copot untuk user 0 bisa dibatalkan dengan memasang lagi dari Terminal (pm install-existing).",
            Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

    detailApp?.let { app ->
        val moraSystemApp by produceState(initialValue = false, app.packageName) {
            value = if (app.isSystem) {
                withContext(Dispatchers.IO) { AppControlManager.isMoraSystemApp(app.packageName) }
            } else false
        }
        AlertDialog(
            onDismissRequest = { detailApp = null },
            title = { Text(app.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(app.packageName, style = MaterialTheme.typography.bodyMedium)
                    InfoList(
                        listOf(
                            "Jenis" to if (app.isSystem) "Aplikasi sistem" else "Aplikasi pihak ketiga",
                            "Status" to when {
                                app.disabled -> "Dibekukan"
                                app.hidden -> "Aktif, ikon disembunyikan"
                                else -> "Aktif"
                            }
                        ) + AppControlManager.detail(context, app.packageName)
                    )
                    if (!app.isSystem && !app.isProtected) {
                        Button(enabled = !actionBusy, onClick = {
                            detailApp = null
                            pendingAction = "makesys"
                            pending = app
                        }) { Text("Jadikan aplikasi sistem") }
                    }
                    if (moraSystemApp) {
                        OutlinedButton(enabled = !actionBusy, onClick = {
                            detailApp = null
                            pendingAction = "revertsys"
                            pending = app
                        }) { Text("Kembalikan jadi aplikasi biasa") }
                    }
                }
            },
            confirmButton = {
                if (!app.isProtected) {
                    TextButton(enabled = !actionBusy, onClick = {
                        detailApp = null
                        pendingAction = "uninstall"
                        pending = app
                    }) { Text("Copot untuk user 0", color = MaterialTheme.colorScheme.error) }
                }
            },
            dismissButton = { TextButton(onClick = { detailApp = null }) { Text("Tutup") } }
        )
    }

    pending?.let { app ->
        val hiding = pendingAction == "hide"
        val uninstalling = pendingAction == "uninstall"
        val makingSystem = pendingAction == "makesys"
        val revertingSystem = pendingAction == "revertsys"
        val disabling = !app.disabled
        AlertDialog(
            onDismissRequest = { if (!actionBusy) pending = null },
            title = { Text(when { makingSystem -> "Jadikan aplikasi sistem?"; revertingSystem -> "Kembalikan jadi aplikasi biasa?"; uninstalling -> "Copot aplikasi?"; hiding && app.hidden -> "Tampilkan aplikasi?"; hiding -> "Sembunyikan aplikasi?"; disabling -> "Bekukan aplikasi?"; else -> "Aktifkan aplikasi?" }) },
            text = { Text(when {
                makingSystem -> "${app.label} akan dipasang sebagai aplikasi sistem lewat modul KernelSU/Magisk (overlay system/app). Berlaku setelah reboot. Sebagai aplikasi sistem, aplikasi tidak bisa dicopot biasa dan bisa mendapat izin khusus. Modulnya bisa dihapus kapan saja dari Manajer Modul atau dari sini."
                revertingSystem -> "Modul overlay untuk ${app.label} akan dihapus. Setelah reboot, aplikasi kembali jadi aplikasi biasa (tetap terpasang sebagai aplikasi pengguna)."
                uninstalling && app.isSystem -> "${app.label} adalah aplikasi SISTEM dan akan dicopot untuk user 0 (APK tetap di partisi sistem, bisa dipasang lagi). Aplikasi sistem yang penting untuk ROM bisa menyebabkan bootloop. Lanjutkan hanya jika kamu yakin."
                uninstalling -> "${app.label} akan dicopot untuk user 0. Data aplikasi dapat ikut terhapus."
                hiding && app.hidden -> "${app.label} akan ditampilkan kembali di launcher. Aplikasi tetap aktif."
                hiding -> "${app.label} tetap terpasang dan dapat berjalan. Hanya komponen ikon launcher yang dinonaktifkan; aplikasi masih dapat dipanggil melalui intent atau tautan, dan paket tetap terlihat melalui Settings/ADB."
                disabling && app.isSystem -> "${app.label} adalah aplikasi SISTEM dan akan dinonaktifkan untuk pengguna saat ini. Jika ROM bergantung padanya, perangkat bisa bootloop. Data tidak dihapus dan bisa diaktifkan lagi dari sini."
                disabling -> "${app.label} akan dinonaktifkan untuk pengguna saat ini. Data tidak dihapus, tetapi aplikasi tidak dapat dijalankan."
                else -> "${app.label} akan diaktifkan kembali. Data aplikasi tetap dipertahankan."
            }) },
            confirmButton = {
                TextButton(enabled = !actionBusy, onClick = {
                    actionBusy = true
                    pending = null
                    thread {
                        val result = when {
                            makingSystem -> AppControlManager.makeSystemApp(context.applicationContext, app.packageName)
                            revertingSystem -> AppControlManager.revertSystemApp(app.packageName)
                            uninstalling -> AppControlManager.uninstallUserApp(app.packageName)
                            hiding -> AppControlManager.setHidden(context.applicationContext, app.packageName, !app.hidden)
                            else -> AppControlManager.setDisabled(app.packageName, disabling)
                        }
                        apps = if (result.ok) AppControlManager.list(context.applicationContext) else apps
                        status = if (result.ok) when {
                            makingSystem -> "${app.label} dijadikan aplikasi sistem. Reboot untuk menerapkan."
                            revertingSystem -> "Modul ${app.label} dihapus. Reboot untuk menerapkan."
                            uninstalling -> "${app.label} berhasil dicopot."
                            hiding && app.hidden -> "${app.label} ditampilkan kembali."
                            hiding -> "${app.label} disembunyikan dari launcher."
                            disabling -> "${app.label} berhasil dibekukan."
                            else -> "${app.label} berhasil diaktifkan."
                        } else "Gagal mengubah ${app.label}: ${result.out.take(160)}"
                        actionBusy = false
                    }
                }) { Text(when { makingSystem -> "Jadikan sistem"; revertingSystem -> "Kembalikan"; uninstalling -> "Copot"; hiding && app.hidden -> "Tampilkan"; hiding -> "Sembunyikan"; disabling -> "Bekukan"; else -> "Aktifkan" }) }
            },
            dismissButton = { TextButton(enabled = !actionBusy, onClick = { pending = null }) { Text("Batal") } }
        )
    }
}
