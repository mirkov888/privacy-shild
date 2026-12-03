package com.mora.shield

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// =====================================================
// Kernel & Performa — tuning CPU/GPU/ZRAM/VM/refresh
// rate + profil sekali ketuk. Semua penulisan lewat
// KernelManager (node sysfs terverifikasi + root).
// =====================================================

private fun mhzText(khz: Long): String = "${khz / 1000} MHz"
private fun mhzTextHz(hz: Long): String = "${hz / 1_000_000} MHz"
private fun gbText(bytes: Long): String = if (bytes >= 1024L * 1024 * 1024) "%.1f GB".format(bytes / 1073741824.0) else "${bytes / (1024 * 1024)} MB"

@Composable
fun KernelScreen() {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var policies by remember { mutableStateOf<List<KernelManager.Policy>>(emptyList()) }
    var freqs by remember { mutableStateOf<Map<String, List<Long>>>(emptyMap()) }
    var gpu by remember { mutableStateOf<KernelManager.GpuInfo?>(null) }
    var zram by remember { mutableStateOf<KernelManager.ZramInfo?>(null) }
    var vm by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var refresh by remember { mutableStateOf<Pair<String, String>>("" to "") }
    var profile by remember { mutableStateOf("balanced") }
    var bootSaved by remember { mutableStateOf(false) }
    var confirmProfile by remember { mutableStateOf<String?>(null) }
    var confirmZram by remember { mutableStateOf<Pair<Long, String?>?>(null) }
    var zramSizeMb by remember { mutableStateOf("") }
    var zramAlgo by remember { mutableStateOf<String?>(null) }

    fun reload() {
        scope.launch {
            loading = true
            val data = withContext(Dispatchers.IO) {
                val ps = KernelManager.policies()
                Triple(
                    ps,
                    ps.associate { it.path to KernelManager.availableFreqs(it.path) },
                    KernelManager.gpuInfo()
                )
            }
            policies = data.first; freqs = data.second; gpu = data.third
            val rest = withContext(Dispatchers.IO) {
                listOf(
                    KernelManager.zramInfo(),
                    KernelManager.VM_KEYS.associate { it.first to KernelManager.vmValue(it.first) },
                    KernelManager.refreshRate(),
                    KernelManager.activeProfile(),
                    KernelManager.bootScriptExists()
                )
            }
            @Suppress("UNCHECKED_CAST")
            zram = rest[0] as KernelManager.ZramInfo?
            @Suppress("UNCHECKED_CAST")
            vm = rest[1] as Map<String, String>
            @Suppress("UNCHECKED_CAST")
            refresh = rest[2] as Pair<String, String>
            profile = rest[3] as String
            bootSaved = rest[4] as Boolean
            zram?.let { zramSizeMb = (it.sizeBytes / (1024 * 1024)).toString(); zramAlgo = it.algorithm }
            loading = false
        }
    }

    fun act(block: () -> String) {
        scope.launch {
            busy = true
            val msg = withContext(Dispatchers.IO) { block() }
            Store.message = msg.lines().firstOrNull() ?: "Selesai"
            busy = false
            reload()
        }
    }

    LaunchedEffect(Unit) { reload() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageIntro("Kernel & Performa", "Tuning CPU, GPU, ZRAM, VM, dan refresh rate lewat root. Nilai yang salah bisa bikin panas atau tidak stabil — ubah satu kelompok dulu, lalu uji.")
        if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp)); Text("Membaca kernel…")
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())

        // ---------- Profil ----------
        MoraCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Profil performa", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                StatusChip(when (profile) { "performance" -> "Performa"; "battery" -> "Hemat"; else -> "Seimbang" })
                IconButton(onClick = { reload() }) { Icon(Icons.Filled.Refresh, "Muat ulang") }
            }
            Text("Satu ketuk menerapkan governor + batas frekuensi CPU/GPU + swappiness.", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(profile == "battery", { confirmProfile = "battery" }, { Text("Hemat") })
                FilterChip(profile == "balanced", { confirmProfile = "balanced" }, { Text("Seimbang") })
                FilterChip(profile == "performance", { confirmProfile = "performance" }, { Text("Performa") })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Terapkan saat boot", fontWeight = FontWeight.SemiBold)
                    Text("Simpan tuning saat ini ke /data/adb/service.d agar dipasang ulang tiap boot.", style = MaterialTheme.typography.bodySmall)
                }
                Switch(bootSaved, { on ->
                    act { if (on) KernelManager.saveBootScript() else KernelManager.removeBootScript() }
                })
            }
            Button({ act { KernelManager.clearRam() } }, enabled = !busy) { Text("Bersihkan RAM") }
        }

        // ---------- CPU ----------
        if (policies.isEmpty() && !loading) {
            MoraCard { EmptyHint("Policy cpufreq tidak ditemukan di perangkat ini.") }
        }
        policies.forEach { p ->
            val avail = freqs[p.path].orEmpty()
            val curMin = avail.firstOrNull { mhzText(it) == p.min }
            val curMax = avail.firstOrNull { mhzText(it) == p.max }
            MoraCard {
                Text("CPU ${p.name} — sekarang ${p.cur}", fontWeight = FontWeight.Bold)
                Text("Governor", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    p.available.forEach { g ->
                        FilterChip(p.governor == g, { act { KernelManager.setGovernor(p.path, g) } }, { Text(g) })
                    }
                }
                if (avail.isNotEmpty()) {
                    Text("Frekuensi min: ${p.min}", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        avail.forEach { f ->
                            FilterChip(curMin == f, { act { KernelManager.setFreq(p.path, f, null) } }, { Text(mhzText(f)) })
                        }
                    }
                    Text("Frekuensi maks: ${p.max}", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        avail.forEach { f ->
                            FilterChip(curMax == f, { act { KernelManager.setFreq(p.path, null, f) } }, { Text(mhzText(f)) })
                        }
                    }
                }
            }
        }

        // ---------- GPU ----------
        gpu?.let { g ->
            MoraCard {
                Text("GPU (Adreno/KGSL) — sekarang ${mhzTextHz(g.curHz)}", fontWeight = FontWeight.Bold)
                if (g.availableHz.isNotEmpty()) {
                    Text("Frekuensi maks: ${mhzTextHz(g.maxHz)}", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        g.availableHz.forEach { f ->
                            FilterChip(g.maxHz == f, { act { KernelManager.setGpuMax(f) } }, { Text(mhzTextHz(f)) })
                        }
                    }
                }
                if (g.governors.isNotEmpty()) {
                    Text("Governor GPU", style = MaterialTheme.typography.bodySmall)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        g.governors.forEach { gv ->
                            FilterChip(g.governor == gv, { act { KernelManager.setGpuGovernor(gv) } }, { Text(gv) })
                        }
                    }
                }
            }
        }

        // ---------- ZRAM ----------
        zram?.let { z ->
            MoraCard {
                Text("ZRAM", fontWeight = FontWeight.Bold)
                InfoList(listOf(
                    "Ukuran" to gbText(z.sizeBytes),
                    "Algoritma" to z.algorithm,
                    "Terpakai (swap)" to "${z.swapUsedKb / 1024} / ${z.swapTotalKb / 1024} MB",
                    "RAM untuk kompresi" to gbText(z.usedBytes)
                ))
                OutlinedTextField(zramSizeMb, { v -> zramSizeMb = v.filter { it.isDigit() } }, label = { Text("Ukuran baru (MB)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    z.algorithms.forEach { a ->
                        FilterChip(zramAlgo == a, { zramAlgo = a }, { Text(a) })
                    }
                }
                Button({
                    val mb = zramSizeMb.toLongOrNull()
                    if (mb == null || mb < 256) Store.message = "Ukuran ZRAM minimal 256 MB"
                    else confirmZram = Pair(mb * 1024 * 1024, zramAlgo)
                }, enabled = !busy) { Text("Ubah ZRAM") }
                Text("Mengubah ZRAM mematikan swap sesaat — bisa gagal bila ZRAM sedang penuh.", style = MaterialTheme.typography.bodySmall)
            }
        }

        // ---------- VM ----------
        MoraCard {
            Text("VM (memori virtual)", fontWeight = FontWeight.Bold)
            KernelManager.VM_KEYS.forEach { (key, lo, hi) ->
                var text by remember(key, vm[key]) { mutableStateOf(vm[key] ?: "") }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(text, { v -> text = v.filter { it.isDigit() } }, label = { Text("$key ($lo–$hi)") }, singleLine = true, modifier = Modifier.weight(1f))
                    Button({
                        val v = text.toIntOrNull()
                        if (v == null) Store.message = "Nilai $key tidak valid" else act { KernelManager.setVm(key, v) }
                    }, enabled = !busy) { Text("Terapkan") }
                }
            }
        }

        // ---------- Refresh rate ----------
        MoraCard {
            Text("Refresh rate layar", fontWeight = FontWeight.Bold)
            Text("Sekarang: peak=${refresh.first.ifBlank { "otomatis" }}, min=${refresh.second.ifBlank { "otomatis" }}", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(60, 90, 120).forEach { hz ->
                    FilterChip(refresh.first == hz.toString(), { act { KernelManager.setRefreshRate(hz) } }, { Text("$hz Hz") })
                }
                FilterChip(refresh.first.isBlank() || refresh.first == "null", { act { KernelManager.setRefreshRate(null) } }, { Text("Otomatis") })
            }
            Text("Layar HP ini mendukung hingga 120 Hz. Nilai di atas kemampuan layar akan diabaikan sistem.", style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(8.dp))
    }

    confirmProfile?.let { name ->
        AlertDialog(
            onDismissRequest = { confirmProfile = null },
            title = { Text("Terapkan profil?") },
            text = { Text("Profil ${when (name) { "performance" -> "Performa"; "battery" -> "Hemat"; else -> "Seimbang" }} akan mengubah governor + frekuensi CPU/GPU + swappiness sekarang juga.") },
            confirmButton = { TextButton({ confirmProfile = null; act { KernelManager.applyProfile(name) } }) { Text("Terapkan") } },
            dismissButton = { TextButton({ confirmProfile = null }) { Text("Batal") } }
        )
    }
    confirmZram?.let { (bytes, algo) ->
        AlertDialog(
            onDismissRequest = { confirmZram = null },
            title = { Text("Ubah ZRAM?") },
            text = { Text("ZRAM akan diatur ulang ke ${bytes / (1024 * 1024)} MB${if (algo != null) " dengan algoritma $algo" else ""}. Swap dimatikan sesaat selama proses.") },
            confirmButton = { TextButton({ confirmZram = null; act { KernelManager.setZram(bytes, algo) } }) { Text("Ubah") } },
            dismissButton = { TextButton({ confirmZram = null }) { Text("Batal") } }
        )
    }
}
