package com.mora.shield

import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

// =====================================================
// Dexopt per Aplikasi — kompilasi kode (ART) aplikasi
// pilihan dengan filter tertentu lewat root:
//   cmd package compile -m <filter> -f <package>
// Status filter saat ini dibaca dari dumpsys package.
// Kompilasi berjalan di scope latar (DexoptJob) sehingga
// halaman boleh ditinggalkan dan dibuka lagi.
// =====================================================

private fun rootLongDexopt(script: String, timeoutSec: Long = 600): Root.Result = try {
    val p = ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
    var out = ""
    val reader = thread { out = p.inputStream.bufferedReader().readText().trim() }
    if (p.waitFor(timeoutSec, java.util.concurrent.TimeUnit.SECONDS)) {
        reader.join()
        Root.Result(p.exitValue(), out)
    } else {
        p.destroyForcibly()
        Root.Result(-2, "timeout")
    }
} catch (e: Exception) {
    Root.Result(-1, e.message ?: "su tidak tersedia")
}

private data class DexoptFilter(val id: String, val label: String, val desc: String)

private val DEXOPT_FILTERS = listOf(
    DexoptFilter("verify", "verify", "Hanya verifikasi kode. Paling hemat storage, startup aplikasi lebih lambat."),
    DexoptFilter("speed-profile", "speed-profile", "Kompilasi metode yang sering dipakai berdasarkan profil. Paling seimbang — rekomendasi."),
    DexoptFilter("speed", "speed", "Kompilasi penuh (AOT). Startup tercepat, tapi memakai storage paling banyak."),
    DexoptFilter("space", "space", "Kompilasi minimal demi hemat storage."),
    DexoptFilter("everything", "everything", "Kompilasi semua metode termasuk yang jarang dipakai. Paling berat dan lama.")
)

private val DEXOPT_PKG_RE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")

data class DexoptState(
    val running: Boolean = false,
    val filter: String = "",
    val total: Int = 0,
    val done: Int = 0,
    val current: String = "",
    val results: Map<String, Boolean> = emptyMap(),
    val lastSummary: String = ""
)

object DexoptJob {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(DexoptState())
    val state: StateFlow<DexoptState> = _state.asStateFlow()
    private var job: Job? = null

    fun start(packages: List<String>, filter: String) {
        if (_state.value.running) return
        val targets = packages.filter { DEXOPT_PKG_RE.matches(it) }
        if (targets.isEmpty()) return
        job = scope.launch {
            _state.value = DexoptState(running = true, filter = filter, total = targets.size)
            val results = LinkedHashMap<String, Boolean>()
            for ((i, pkg) in targets.withIndex()) {
                _state.value = _state.value.copy(done = i, current = pkg, results = results.toMap())
                val r = rootLongDexopt("cmd package compile -m $filter -f " + Root.quote(pkg) + " 2>&1", 600)
                results[pkg] = r.ok && r.out.contains("Success", ignoreCase = true)
            }
            val okCount = results.values.count { it }
            _state.value = _state.value.copy(
                running = false,
                done = targets.size,
                current = "",
                results = results.toMap(),
                lastSummary = "Selesai: $okCount berhasil, ${targets.size - okCount} gagal (filter $filter)."
            )
        }
    }

    fun startBgJob() {
        if (_state.value.running) return
        job = scope.launch {
            _state.value = DexoptState(running = true, filter = "bg-dexopt-job", total = 1, current = "bg-dexopt-job")
            val r = rootLongDexopt("cmd package bg-dexopt-job 2>&1", 1800)
            val ok = r.ok
            _state.value = _state.value.copy(
                running = false,
                done = 1,
                current = "",
                results = mapOf("bg-dexopt-job" to ok),
                lastSummary = if (ok) "bg-dexopt-job selesai." else "bg-dexopt-job gagal: ${r.out.take(120)}"
            )
        }
    }

    fun cancel() {
        job?.cancel()
        _state.value = _state.value.copy(running = false, current = "", lastSummary = "Dihentikan setelah aplikasi yang sedang berjalan.")
    }
}

/** Baca filter kompilasi saat ini untuk banyak paket dalam satu panggilan root. */
private fun fetchCurrentFilters(packages: List<String>): Map<String, String> {
    if (packages.isEmpty()) return emptyMap()
    val list = packages.filter { DEXOPT_PKG_RE.matches(it) }.joinToString(" ")
    val script = "for p in $list; do echo \"===\$p\"; dumpsys package \"\$p\" 2>/dev/null | grep -m1 -i \"compilation filter\"; done"
    val r = rootLongDexopt(script, 900)
    val out = HashMap<String, String>()
    var current: String? = null
    for (line in r.out.lines()) {
        val t = line.trim()
        if (t.startsWith("===")) {
            current = t.removePrefix("===")
        } else if (current != null && t.contains("compilation filter", ignoreCase = true)) {
            val f = t.substringAfter(":", "").trim()
            if (f.isNotBlank()) out[current] = f
        }
    }
    return out
}

// ---------- Fitur ala modul (dibangun ulang dari nol) ----------

private const val DEXOPT_BOOT_SCRIPT = "/data/adb/service.d/mora-dexopt.sh"
private const val DEXOPT_PREFS = "mora_dexopt"

private fun hasUsageAccessDexopt(context: Context): Boolean {
    val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    val mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName)
    return mode == AppOpsManager.MODE_ALLOWED
}

/** Total waktu foreground per paket (7 hari terakhir), untuk urutan "tersering dulu". */
private fun readUsageMap(context: Context): Map<String, Long> {
    if (!hasUsageAccessDexopt(context)) return emptyMap()
    val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    val end = System.currentTimeMillis()
    val start = end - TimeUnit.DAYS.toMillis(7)
    val stats = manager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, end).orEmpty()
    return stats.groupBy { it.packageName }.mapValues { (_, entries) ->
        entries.sumOf { it.totalTimeInForeground }
    }
}

/** Paket game: kategori GAME + daftar manual dari Game Space. */
private fun readGamePackages(context: Context): Set<String> {
    val pm = context.packageManager
    val prefs = context.getSharedPreferences("mora_games", Context.MODE_PRIVATE)
    val manual = prefs.getStringSet("manual", emptySet()) ?: emptySet()
    val removed = prefs.getStringSet("removed", emptySet()) ?: emptySet()
    val byCategory = pm.getInstalledApplications(0)
        .filter { it.category == ApplicationInfo.CATEGORY_GAME }
        .map { it.packageName }
        .toSet()
    return (byCategory + manual) - removed
}

private fun bootAutoEnabled(): Boolean =
    Root.sh("test -f $DEXOPT_BOOT_SCRIPT && echo yes").out.contains("yes")

private fun setBootAuto(enabled: Boolean): Boolean {
    val script = if (enabled) {
        "mkdir -p /data/adb/service.d; printf '%s\\n' '#!/system/bin/sh' 'sleep 60' 'cmd package bg-dexopt-job' > $DEXOPT_BOOT_SCRIPT; chmod 755 $DEXOPT_BOOT_SCRIPT; echo ok"
    } else {
        "rm -f $DEXOPT_BOOT_SCRIPT; echo ok"
    }
    return Root.sh(script).ok
}

private data class ArtProp(val name: String, val value: String)

/** Profil heap ART berdasarkan RAM + jumlah core (nilai umum yang terdokumentasi). */
private fun artProfile(context: Context): List<ArtProp> {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val info = ActivityManager.MemoryInfo()
    am.getMemoryInfo(info)
    val ramGb = info.totalMem / (1024.0 * 1024.0 * 1024.0)
    val cores = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
    val (growth, heap) = when {
        ramGb >= 7.5 -> "512m" to "1024m"
        ramGb >= 5.5 -> "384m" to "768m"
        ramGb >= 3.5 -> "256m" to "512m"
        else -> "192m" to "384m"
    }
    return listOf(
        ArtProp("dalvik.vm.heapstartsize", "16m"),
        ArtProp("dalvik.vm.heapgrowthlimit", growth),
        ArtProp("dalvik.vm.heapsize", heap),
        ArtProp("dalvik.vm.heaptargetutilization", "0.75"),
        ArtProp("dalvik.vm.heapminfree", "2m"),
        ArtProp("dalvik.vm.heapmaxfree", "8m"),
        ArtProp("dalvik.vm.dex2oat-threads", cores.toString())
    )
}

private fun readProps(names: List<String>): Map<String, String> {
    val script = names.joinToString("; ") { "echo \"$it=\$(getprop $it)\"" }
    val r = Root.sh(script)
    return r.out.lines().mapNotNull { line ->
        val i = line.indexOf('=')
        if (i <= 0) null else line.substring(0, i).trim() to line.substring(i + 1).trim()
    }.toMap()
}

private fun usageLabel(ms: Long): String {
    val minutes = TimeUnit.MILLISECONDS.toMinutes(ms)
    val hours = minutes / 60
    val remain = minutes % 60
    return if (hours > 0) "${hours}j ${remain}m" else "${remain}m"
}

@Composable
fun DexoptScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val jobState by DexoptJob.state.collectAsState()

    var tab by remember { mutableStateOf(0) } // 0 kompilasi, 1 otomatis & tuning
    var apps by remember { mutableStateOf<List<ManagedApp>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var loadingStatus by remember { mutableStateOf(false) }
    var currentFilters by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var filter by remember { mutableStateOf(DEXOPT_FILTERS[1]) }
    var query by remember { mutableStateOf("") }
    var typeFilter by remember { mutableStateOf(0) } // 0 semua, 1 pengguna, 2 sistem
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var detailApp by remember { mutableStateOf<ManagedApp?>(null) }
    var confirmCompile by remember { mutableStateOf(false) }
    var sortMode by remember { mutableStateOf(0) } // 0 nama, 1 paling sering dipakai
    var usageMap by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var usageAccess by remember { mutableStateOf(hasUsageAccessDexopt(ctx)) }
    var bootAuto by remember { mutableStateOf(false) }
    var busyTrim by remember { mutableStateOf(false) }
    var confirmFull by remember { mutableStateOf(false) }
    var confirmArt by remember { mutableStateOf(false) }
    var artCurrent by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var artBackupExists by remember {
        mutableStateOf(ctx.getSharedPreferences(DEXOPT_PREFS, Context.MODE_PRIVATE).contains("art_backup"))
    }
    val artProfile = remember { artProfile(ctx) }

    fun loadApps() {
        scope.launch {
            loading = true
            val list = withContext(Dispatchers.IO) { AppControlManager.list(ctx) }
            apps = list
            loading = false
            loadingStatus = true
            val filters = withContext(Dispatchers.IO) { fetchCurrentFilters(list.map { it.packageName }) }
            currentFilters = filters
            loadingStatus = false
            usageAccess = hasUsageAccessDexopt(ctx)
            usageMap = withContext(Dispatchers.IO) { readUsageMap(ctx) }
            bootAuto = withContext(Dispatchers.IO) { bootAutoEnabled() }
            artCurrent = withContext(Dispatchers.IO) { readProps(artProfile.map { it.name }) }
        }
    }

    fun refreshStatus() {
        scope.launch {
            loadingStatus = true
            val filters = withContext(Dispatchers.IO) { fetchCurrentFilters(apps.map { it.packageName }) }
            currentFilters = filters
            loadingStatus = false
        }
    }

    LaunchedEffect(Unit) { loadApps() }

    val shown = remember(apps, query, typeFilter, sortMode, usageMap) {
        val filtered = apps.filter { app ->
            (typeFilter == 0 || (typeFilter == 1 && !app.isSystem) || (typeFilter == 2 && app.isSystem)) &&
                (query.isBlank() || app.label.contains(query, true) || app.packageName.contains(query, true))
        }
        if (sortMode == 1) {
            filtered.sortedWith(
                compareByDescending<ManagedApp> { usageMap[it.packageName] ?: 0L }.thenBy { it.label.lowercase() }
            )
        } else {
            filtered
        }
    }

    /** Urutan kompilasi mengikuti urutan tampil (tersering dulu bila mode itu aktif). */
    fun orderedSelected(): List<String> =
        shown.filter { it.packageName in selected }.map { it.packageName } +
            selected.filter { pkg -> shown.none { it.packageName == pkg } }

    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageIntro(
            "Dexopt per Aplikasi",
            "Kompilasi kode aplikasi dengan filter ART. Berjalan di latar — halaman boleh ditinggalkan."
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(tab == 0, { tab = 0 }, { Text("Kompilasi") })
            FilterChip(tab == 1, { tab = 1 }, { Text("Otomatis & Tuning") })
        }

        if (tab == 0) {
            LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item {
            MoraCard(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        when {
                            jobState.running -> "Mengompilasi…"
                            jobState.lastSummary.isNotBlank() -> "Selesai"
                            else -> "Siap"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { refreshStatus() }, enabled = !loadingStatus) {
                        Icon(Icons.Filled.Refresh, "Muat ulang status")
                    }
                }
                Row {
                    StatTile("Aplikasi", apps.size.toString(), Modifier.weight(1f), flat = true)
                    StatTile("Dipilih", selected.size.toString(), Modifier.weight(1f), flat = true)
                    StatTile(
                        "Berhasil",
                        jobState.results.values.count { it }.toString(),
                        Modifier.weight(1f),
                        flat = true
                    )
                }
                if (loadingStatus) {
                    Text(
                        "Membaca status kompilasi saat ini…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (jobState.running) {
                    if (jobState.total > 0) {
                        LinearProgressIndicator(
                            progress = { jobState.done.toFloat() / jobState.total.toFloat() },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Text(
                        "${jobState.done}/${jobState.total} — ${jobState.current}",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (jobState.lastSummary.isNotBlank()) {
                    Text(jobState.lastSummary, style = MaterialTheme.typography.bodySmall)
                }
            }
                }
                item {
            MoraCard(Modifier.fillMaxWidth()) {
                SectionHeader("Filter & pilihan", filter.desc)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DEXOPT_FILTERS.forEach { f ->
                        FilterChip(filter == f, { filter = f }, { Text(f.label) })
                    }
                }
                OutlinedTextField(
                    query, { query = it },
                    label = { Text("Cari nama atau paket") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(typeFilter == 0, { typeFilter = 0 }, { Text("Semua") })
                    FilterChip(typeFilter == 1, { typeFilter = 1 }, { Text("Pengguna") })
                    FilterChip(typeFilter == 2, { typeFilter = 2 }, { Text("Sistem") })
                    FilterChip(sortMode == 0, { sortMode = 0 }, { Text("Urut: Nama") })
                    FilterChip(sortMode == 1, { sortMode = 1 }, { Text("Urut: Tersering") })
                }
                if (sortMode == 1 && !usageAccess) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Butuh akses penggunaan agar urutan tersering akurat.",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            runCatching { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                        }) { Text("Beri akses") }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${shown.size} ditampilkan",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        scope.launch {
                            val games = withContext(Dispatchers.IO) { readGamePackages(ctx) }
                            val inList = apps.map { it.packageName }.toSet()
                            selected = selected + (games intersect inList)
                        }
                    }) { Text("Pilih game") }
                    TextButton(onClick = { selected = selected + shown.map { it.packageName } }) { Text("Pilih tampil") }
                    TextButton(onClick = { selected = emptySet() }, enabled = selected.isNotEmpty()) { Text("Bersihkan") }
                }
            }
                }
                if (loading) {
                    item {
                        Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                } else if (shown.isEmpty()) {
                    item {
                        Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                            Text(
                                "Tidak ada aplikasi yang cocok.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    items(shown, key = { it.packageName }) { app ->
                        val checked = app.packageName in selected
                        val result = jobState.results[app.packageName]
                        val cur = currentFilters[app.packageName]
                        val usageMs = usageMap[app.packageName] ?: 0L
                        MoraCard(
                            Modifier.fillMaxWidth().clickable {
                                selected = if (checked) selected - app.packageName else selected + app.packageName
                            }
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (app.icon != null) {
                                    Image(app.icon, null, Modifier.size(40.dp))
                                } else {
                                    Icon(Icons.Filled.Build, null, Modifier.size(40.dp))
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(app.label, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        app.packageName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        "Filter: ${cur ?: "—"}" +
                                            (if (sortMode == 1 && usageMs > 0) " · dipakai ${usageLabel(usageMs)}" else ""),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        StatusChip(if (app.isSystem) "Sistem" else "Pengguna")
                                        if (result != null) {
                                            if (result) {
                                                StatusChip("Berhasil")
                                            } else {
                                                StatusChip(
                                                    "Gagal",
                                                    MaterialTheme.colorScheme.errorContainer,
                                                    MaterialTheme.colorScheme.onErrorContainer
                                                )
                                            }
                                        }
                                    }
                                }
                                IconButton(onClick = { detailApp = app }) { Icon(Icons.Filled.Info, "Detail") }
                                Checkbox(checked, { on ->
                                    selected = if (on) selected + app.packageName else selected - app.packageName
                                })
                            }
                        }
                    }
                }
            }

            if (jobState.running) {
                Button(
                    onClick = { DexoptJob.cancel() },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.Close, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Hentikan (setelah aplikasi ini)")
                }
            } else {
                Button(
                    onClick = { confirmCompile = true },
                    enabled = selected.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.Build, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Kompilasi ${selected.size} aplikasi terpilih")
                }
            }
        } else {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                MoraCard(Modifier.fillMaxWidth()) {
                    SectionHeader("Otomatis", "Kompilasi terjadwal dan pembersihan cache.")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Kompilasi otomatis saat boot", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Menjalankan bg-dexopt-job 60 detik setelah boot (skrip di /data/adb/service.d).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(bootAuto, { on ->
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) { setBootAuto(on) }
                                if (ok) {
                                    bootAuto = on
                                    Store.message = if (on) "Kompilasi otomatis saat boot aktif" else "Kompilasi otomatis saat boot nonaktif"
                                } else {
                                    Store.message = "Gagal mengubah skrip boot (butuh root)"
                                }
                            }
                        })
                    }
                    OutlinedButton(
                        onClick = { confirmFull = true },
                        enabled = !jobState.running,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Kompilasi penuh semua aplikasi (mode full)")
                    }
                    OutlinedButton(
                        onClick = { DexoptJob.startBgJob() },
                        enabled = !jobState.running,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Jalankan bg-dexopt-job sekarang")
                    }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                busyTrim = true
                                val r = withContext(Dispatchers.IO) { rootLongDexopt("pm trim-caches 999999999999 2>&1", 300) }
                                busyTrim = false
                                Store.message = if (r.ok) "Cache aplikasi dibersihkan" else "Bersihkan cache gagal: ${r.out.take(80)}"
                            }
                        },
                        enabled = !busyTrim,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (busyTrim) "Membersihkan…" else "Bersihkan cache aplikasi")
                    }
                    if (jobState.running) {
                        Text(
                            "Sedang berjalan: ${jobState.done}/${jobState.total} — ${jobState.current}",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    } else if (jobState.lastSummary.isNotBlank()) {
                        Text(jobState.lastSummary, style = MaterialTheme.typography.bodySmall)
                    }
                }

                MoraCard(Modifier.fillMaxWidth()) {
                    SectionHeader(
                        "Tuning ART (heap)",
                        "Profil heap Dalvik/ART dari RAM dan core perangkat ini. Nilai asli di-backup sebelum diterapkan; perlu reboot agar berlaku."
                    )
                    Column {
                        artProfile.forEachIndexed { index, p ->
                            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    p.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "${artCurrent[p.name]?.ifBlank { "—" } ?: "—"} → ${p.value}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { confirmArt = true }, modifier = Modifier.weight(1f)) { Text("Terapkan") }
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val prefs = ctx.getSharedPreferences(DEXOPT_PREFS, Context.MODE_PRIVATE)
                                    val backup = prefs.getString("art_backup", "") ?: ""
                                    val ok = withContext(Dispatchers.IO) {
                                        var allOk = true
                                        backup.lines().forEach { line ->
                                            val i = line.indexOf('=')
                                            if (i > 0) {
                                                val name = line.substring(0, i).trim()
                                                val value = line.substring(i + 1).trim()
                                                val r = if (value.isBlank()) {
                                                    Root.sh("resetprop -d " + Root.quote(name))
                                                } else {
                                                    Root.sh("resetprop " + Root.quote(name) + " " + Root.quote(value))
                                                }
                                                if (!r.ok) allOk = false
                                            }
                                        }
                                        allOk
                                    }
                                    Store.message = if (ok) "Properti ART dipulihkan — reboot agar berlaku" else "Sebagian properti gagal dipulihkan"
                                    artCurrent = withContext(Dispatchers.IO) { readProps(artProfile.map { it.name }) }
                                }
                            },
                            enabled = artBackupExists,
                            modifier = Modifier.weight(1f)
                        ) { Text("Pulihkan") }
                    }
                }

                Text(
                    "Catatan: ART bisa mempertahankan kode yang ada atau menyesuaikan filter profil bila tidak ada profil yang bisa dipakai. Aplikasi yang baru diperbarui biasanya kembali ke verify — itu normal.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
            }
        }
    }

    if (confirmCompile) {
        AlertDialog(
            onDismissRequest = { confirmCompile = false },
            title = { Text("Kompilasi ${selected.size} aplikasi?") },
            text = {
                Text(
                    "Filter: ${filter.label}. Proses berjalan satu per satu di latar dan bisa lama bila banyak aplikasi; HP bisa terasa hangat. Halaman boleh ditinggalkan."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmCompile = false
                    DexoptJob.start(orderedSelected(), filter.id)
                }) { Text("Mulai") }
            },
            dismissButton = {
                TextButton(onClick = { confirmCompile = false }) { Text("Batal") }
            }
        )
    }

    if (confirmFull) {
        AlertDialog(
            onDismissRequest = { confirmFull = false },
            title = { Text("Kompilasi penuh semua aplikasi?") },
            text = {
                Text(
                    "Semua ${apps.size} aplikasi dikompilasi ulang paksa dengan filter ${filter.label}" +
                        (if (sortMode == 1) ", yang paling sering dipakai didahulukan" else "") +
                        ". Ini bisa lama (puluhan menit) dan HP bisa hangat. Halaman boleh ditinggalkan."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmFull = false
                    val all = if (sortMode == 1) {
                        apps.sortedWith(
                            compareByDescending<ManagedApp> { usageMap[it.packageName] ?: 0L }.thenBy { it.label.lowercase() }
                        ).map { it.packageName }
                    } else {
                        apps.map { it.packageName }
                    }
                    DexoptJob.start(all, filter.id)
                }) { Text("Mulai") }
            },
            dismissButton = {
                TextButton(onClick = { confirmFull = false }) { Text("Batal") }
            }
        )
    }

    if (confirmArt) {
        AlertDialog(
            onDismissRequest = { confirmArt = false },
            title = { Text("Terapkan tuning ART?") },
            text = {
                Text(
                    "Nilai properti heap saat ini di-backup dulu (sekali, tidak ditimpa), lalu profil baru diterapkan lewat resetprop. Perlu reboot agar berlaku. Tombol Pulihkan mengembalikan nilai asli."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmArt = false
                    scope.launch {
                        val prefs = ctx.getSharedPreferences(DEXOPT_PREFS, Context.MODE_PRIVATE)
                        val ok = withContext(Dispatchers.IO) {
                            if (!prefs.contains("art_backup")) {
                                val cur = readProps(artProfile.map { it.name })
                                val backupText = artProfile.joinToString("\n") { "${it.name}=${cur[it.name] ?: ""}" }
                                prefs.edit().putString("art_backup", backupText).apply()
                            }
                            var allOk = true
                            artProfile.forEach { p ->
                                val r = Root.sh("resetprop " + Root.quote(p.name) + " " + Root.quote(p.value))
                                if (!r.ok) allOk = false
                            }
                            allOk
                        }
                        artBackupExists = true
                        Store.message = if (ok) "Tuning ART diterapkan — reboot agar berlaku" else "Sebagian properti gagal diterapkan"
                        artCurrent = withContext(Dispatchers.IO) { readProps(artProfile.map { it.name }) }
                    }
                }) { Text("Terapkan") }
            },
            dismissButton = {
                TextButton(onClick = { confirmArt = false }) { Text("Batal") }
            }
        )
    }

    detailApp?.let { app ->
        AlertDialog(
            onDismissRequest = { detailApp = null },
            title = { Text(app.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(app.packageName, style = MaterialTheme.typography.bodySmall)
                    Text("Jenis: ${if (app.isSystem) "Sistem" else "Pengguna"}")
                    Text("Filter saat ini: ${currentFilters[app.packageName] ?: "—"}")
                    jobState.results[app.packageName]?.let {
                        Text("Hasil terakhir: ${if (it) "Berhasil" else "Gagal"}")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val pkg = app.packageName
                    detailApp = null
                    scope.launch {
                        val r = withContext(Dispatchers.IO) {
                            rootLongDexopt("cmd package compile --reset " + Root.quote(pkg) + " 2>&1", 120)
                        }
                        Store.message = if (r.ok) "Kompilasi $pkg direset" else "Reset gagal: ${r.out.take(80)}"
                        refreshStatus()
                    }
                }) { Text("Reset kompilasi") }
            },
            dismissButton = {
                TextButton(onClick = { detailApp = null }) { Text("Tutup") }
            }
        )
    }
}
