package com.mora.shield

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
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

@Composable
fun DexoptScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val jobState by DexoptJob.state.collectAsState()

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

    val shown = remember(apps, query, typeFilter) {
        apps.filter { app ->
            (typeFilter == 0 || (typeFilter == 1 && !app.isSystem) || (typeFilter == 2 && app.isSystem)) &&
                (query.isBlank() || app.label.contains(query, true) || app.packageName.contains(query, true))
        }
    }

    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageIntro(
            "Dexopt per Aplikasi",
            "Kompilasi kode aplikasi pilihan dengan filter ART. Kompilasi berjalan di latar — halaman boleh ditinggalkan dan dibuka lagi."
        )

        MoraCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when {
                        jobState.running -> "Mengompilasi…"
                        jobState.lastSummary.isNotBlank() -> "Selesai"
                        else -> "Siap"
                    },
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { refreshStatus() }, enabled = !loadingStatus) {
                    Icon(Icons.Filled.Refresh, "Muat ulang status")
                }
            }
            Text("Ditemukan ${apps.size} aplikasi", style = MaterialTheme.typography.bodyMedium)
            Text("${selected.size} aplikasi dipilih", style = MaterialTheme.typography.bodyMedium)
            if (loadingStatus) {
                Text("Membaca status kompilasi saat ini…", style = MaterialTheme.typography.bodySmall)
            }
            if (jobState.running) {
                Spacer(Modifier.height(8.dp))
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

        Text("Filter kompilasi", fontWeight = FontWeight.Bold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DEXOPT_FILTERS.forEach { f ->
                FilterChip(filter == f, { filter = f }, { Text(f.label) })
            }
        }
        Text(filter.desc, style = MaterialTheme.typography.bodySmall)
        Text(
            "ART bisa mempertahankan kode yang ada atau menyesuaikan filter profil bila tidak ada profil yang bisa dipakai. Aplikasi yang baru diperbarui biasanya kembali ke verify — itu normal.",
            style = MaterialTheme.typography.bodySmall
        )

        OutlinedTextField(
            query, { query = it },
            label = { Text("Cari nama atau paket") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(typeFilter == 0, { typeFilter = 0 }, { Text("Semua aplikasi") })
            FilterChip(typeFilter == 1, { typeFilter = 1 }, { Text("Aplikasi pengguna") })
            FilterChip(typeFilter == 2, { typeFilter = 2 }, { Text("Aplikasi sistem") })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${shown.size} aplikasi ditampilkan", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = { selected = selected + shown.map { it.packageName } }) { Text("Pilih yang tampil") }
            TextButton(onClick = { selected = emptySet() }, enabled = selected.isNotEmpty()) { Text("Bersihkan") }
        }

        if (loading) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else {
            LazyColumn(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(shown, key = { it.packageName }) { app ->
                    val checked = app.packageName in selected
                    val result = jobState.results[app.packageName]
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
                            Column(Modifier.weight(1f)) {
                                Text(app.label, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(app.packageName, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    StatusChip(if (app.isSystem) "Sistem" else "Pengguna")
                                    val cur = currentFilters[app.packageName]
                                    StatusChip("Saat ini: ${cur ?: "—"}")
                                    if (result != null) {
                                        StatusChip(if (result) "Berhasil" else "Gagal")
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
            OutlinedButton(
                onClick = { DexoptJob.startBgJob() },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Jalankan bg-dexopt-job (semua aplikasi)")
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
                    DexoptJob.start(selected.toList(), filter.id)
                }) { Text("Mulai") }
            },
            dismissButton = {
                TextButton(onClick = { confirmCompile = false }) { Text("Batal") }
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
