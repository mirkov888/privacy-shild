package com.mora.shield

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// =====================================================
// Kernel Mora — status nyata kernel Mora + modul terkait.
// Semua nilai dibaca langsung dari node kernel / modul
// lewat root; node yang tidak ada tampil jujur sebagai
// "tidak tersedia di kernel ini", bukan nilai palsu.
// =====================================================

private const val TIDAK_TERSEDIA = "tidak tersedia di kernel ini"

/** Satu skrip root: keluaran key=value per baris. */
private fun bacaStatusKernelMora(): Map<String, String> {
    val script = """
        echo "uname=${'$'}(uname -r 2>/dev/null)"
        echo "audio_status=${'$'}(cat /sys/kernel/mora/audio_status 2>/dev/null)"
        echo "stackprotector=${'$'}(zcat /proc/config.gz 2>/dev/null | grep -E '^CONFIG_CC_STACKPROTECTOR_(STRONG|REGULAR|NONE)=' | head -n 1)"
        echo "zram_disksize=${'$'}(cat /sys/block/zram0/disksize 2>/dev/null)"
        echo "zram_algo=${'$'}(cat /sys/block/zram0/comp_algorithm 2>/dev/null)"
        echo "swaps=${'$'}(grep zram /proc/swaps 2>/dev/null | head -n 1)"
        echo "qdisc=${'$'}(cat /proc/sys/net/core/default_qdisc 2>/dev/null)"
        echo "scheduler=${'$'}(cat /sys/block/sda/queue/scheduler 2>/dev/null)"
        echo "wbt=${'$'}(cat /sys/block/sda/queue/wbt_lat_usec 2>/dev/null)"
        echo "quota=${'$'}(cat /dev/cpuctl/background/cpu.cfs_quota_us 2>/dev/null)"
        echo "prefer_idle=${'$'}(cat /dev/stune/top-app/schedtune.prefer_idle 2>/dev/null)"
        echo "wakelock=${'$'}(cat /sys/class/misc/boeffla_wakelock_blocker/wakelock_blocker 2>/dev/null || cat /sys/module/wakelock_blocker/parameters/wakelock_blocklist 2>/dev/null)"
        for m in privacy_shield mora_optimize mora_audio_suite; do
          echo "mod_${'$'}m=${'$'}(sed -n 's/^version=//p' /data/adb/modules/${'$'}m/module.prop 2>/dev/null)"
        done
        echo "cap_stackprotector=${'$'}(sh /data/adb/modules/privacy_shield/bin/ps.sh compat 2>/dev/null | sed -n 's/^cap_stackprotector=//p')"
    """.trimIndent()
    val r = Root.sh(script)
    val m = HashMap<String, String>()
    for (line in r.out.lines()) {
        val i = line.indexOf('=')
        if (i > 0) m[line.substring(0, i)] = line.substring(i + 1).trim()
    }
    return m
}

private fun gbDariByte(v: String): String {
    val b = v.toLongOrNull() ?: return TIDAK_TERSEDIA
    if (b <= 0L) return "0 (belum dibuat)"
    return "%.1f GB (%d byte)".format(b / 1073741824.0, b)
}

@Composable
private fun BarisStatus(label: String, nilai: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(
            nilai.ifBlank { TIDAK_TERSEDIA },
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = if (nilai.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant
                    else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
fun MoraKernelScreen() {
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var st by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var selftest by remember { mutableStateOf("") }

    fun reload() {
        scope.launch {
            loading = true
            st = withContext(Dispatchers.IO) { bacaStatusKernelMora() }
            loading = false
        }
    }

    LaunchedEffect(Unit) { reload() }

    val kernelMora = (st["uname"] ?: "").contains("MoraKernel")
    val audioAda = !(st["audio_status"].isNullOrBlank())
    val stackOk = st["stackprotector"] == "CONFIG_CC_STACKPROTECTOR_STRONG=y" ||
        st["cap_stackprotector"] == "1"

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageIntro(
            "Kernel Mora",
            "Status nyata kernel Mora dan modul yang terhubung (Shield, Optimize, Audio). " +
                "Nilai dibaca langsung dari kernel lewat root."
        )
        if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp)); Text("Membaca kernel…")
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())

        MoraCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Kernel", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                StatusChip(if (kernelMora) "Kernel Mora" else "Bukan Kernel Mora")
                IconButton(onClick = { reload() }) { Icon(Icons.Filled.Refresh, "Muat ulang") }
            }
            BarisStatus("Versi kernel", st["uname"] ?: "")
            BarisStatus(
                "Stack protector",
                when {
                    stackOk -> "STRONG aktif"
                    st["stackprotector"].isNullOrBlank() -> ""
                    else -> st["stackprotector"] ?: ""
                }
            )
            BarisStatus("Audio kernel", if (audioAda) st["audio_status"] ?: "" else "")
        }

        MoraCard {
            Text("Performa kernel", fontWeight = FontWeight.Bold)
            BarisStatus("ZRAM", gbDariByte(st["zram_disksize"] ?: ""))
            BarisStatus("Algoritma ZRAM", st["zram_algo"] ?: "")
            BarisStatus("Swap aktif", st["swaps"] ?: "")
            BarisStatus("Qdisc jaringan", st["qdisc"] ?: "")
            BarisStatus("Scheduler I/O (sda)", st["scheduler"] ?: "")
            BarisStatus("WBT writeback (µs)", st["wbt"] ?: "")
            BarisStatus("Quota CPU background (µs)", st["quota"] ?: "")
            BarisStatus("prefer_idle top-app", st["prefer_idle"] ?: "")
            BarisStatus("Wakelock blocker", st["wakelock"] ?: "")
        }

        MoraCard {
            Text("Modul terhubung", fontWeight = FontWeight.Bold)
            BarisStatus("Mora Privacy Shield", st["mod_privacy_shield"] ?: "")
            BarisStatus("Mora Optimize", st["mod_mora_optimize"] ?: "")
            BarisStatus("Mora Audio Suite", st["mod_mora_audio_suite"] ?: "")
            Text(
                "Kernel → modul Shield → aplikasi ini. Status stack protector di atas " +
                    "juga dilaporkan modul lewat ps.sh compat.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = {
                    scope.launch {
                        busy = true
                        val r = withContext(Dispatchers.IO) { Ps.run("selftest") }
                        selftest = r.out.lines()
                            .filter { it.contains("stackprotector", ignoreCase = true) }
                            .joinToString("\n")
                            .ifBlank { "Baris stackprotector tidak ditemukan di selftest modul." }
                        busy = false
                    }
                },
                enabled = !busy
            ) { Text("Selftest Shield (stack protector)") }
            if (selftest.isNotBlank()) {
                Text(selftest, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
