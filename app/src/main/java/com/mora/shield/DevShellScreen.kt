package com.mora.shield

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// =====================================================
// DevShell — shell pengembang cepat lewat root.
// Konsep terinspirasi DevShell (GPL): implementasi
// mandiri di Mora Shield, tanpa menyalin kode sumbernya.
// Atribusi konsep dicantumkan di kartu bawah layar ini
// dan di NOTICE.md.
// =====================================================

private val PRESET_DEVSHELL = listOf(
    "Kernel" to "uname -a; cat /sys/kernel/mora/audio_status 2>/dev/null; echo; zcat /proc/config.gz 2>/dev/null | grep STACKPROTECTOR",
    "ZRAM" to "cat /sys/block/zram0/disksize; cat /sys/block/zram0/comp_algorithm; cat /proc/swaps",
    "Modul" to "ls /data/adb/modules; for m in /data/adb/modules/*/module.prop; do echo \"-- \$m\"; grep -E '^(id|version)=' \"\$m\"; done",
    "Shield compat" to "sh /data/adb/modules/privacy_shield/bin/ps.sh compat",
    "Shield selftest" to "sh /data/adb/modules/privacy_shield/bin/ps.sh selftest",
    "dmesg" to "dmesg | tail -n 80",
    "logcat" to "logcat -d -t 80"
)

@Composable
fun DevShellScreen() {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var perintah by remember { mutableStateOf("") }
    var konfirmasi by remember { mutableStateOf<String?>(null) }
    var judul by remember { mutableStateOf("") }
    var keluaran by remember { mutableStateOf("") }

    fun jalankan(nama: String, cmd: String) {
        scope.launch {
            busy = true
            judul = nama
            val r = withContext(Dispatchers.IO) { Root.sh(cmd) }
            keluaran = "[exit ${r.code}]\n" + r.out.ifBlank { "(tidak ada keluaran)" }
            busy = false
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageIntro(
            "DevShell",
            "Shell pengembang cepat lewat root: preset diagnostik sekali ketuk " +
                "dan perintah manual dengan konfirmasi."
        )
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())

        MoraCard {
            Text("Preset diagnostik", fontWeight = FontWeight.Bold)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PRESET_DEVSHELL.forEach { (nama, cmd) ->
                    FilterChip(
                        selected = judul == nama,
                        onClick = { if (!busy) jalankan(nama, cmd) },
                        label = { Text(nama) }
                    )
                }
            }
            Text(
                "Preset hanya membaca status (kernel, ZRAM, modul, Shield, log).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        MoraCard {
            Text("Perintah manual (root)", fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = perintah,
                onValueChange = { perintah = it },
                label = { Text("Perintah shell") },
                placeholder = { Text("mis. cat /proc/swaps") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = false
            )
            Button(
                onClick = { if (perintah.isNotBlank()) konfirmasi = perintah },
                enabled = !busy && perintah.isNotBlank()
            ) { Text("Jalankan…") }
            Text(
                "Perintah manual berjalan sebagai root. Periksa dulu sebelum menjalankan; " +
                    "perintah yang salah bisa merusak sistem.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (keluaran.isNotBlank()) {
            MoraCard {
                Text("Keluaran: $judul", fontWeight = FontWeight.Bold)
                SelectionContainer {
                    Text(
                        keluaran,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        MoraCard {
            Text("Atribusi", fontWeight = FontWeight.Bold)
            Text(
                "Fitur DevShell di Mora Shield terinspirasi konsep DevShell yang " +
                    "berlisensi GPL. Implementasi ini ditulis mandiri untuk Mora Shield " +
                    "dan tidak menyalin kode sumber DevShell. Lihat NOTICE.md.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    konfirmasi?.let { cmd ->
        AlertDialog(
            onDismissRequest = { konfirmasi = null },
            title = { Text("Jalankan sebagai root?") },
            text = { Text(cmd, fontFamily = FontFamily.Monospace) },
            confirmButton = {
                TextButton(onClick = {
                    konfirmasi = null
                    jalankan("Manual", cmd)
                }) { Text("Jalankan") }
            },
            dismissButton = {
                TextButton(onClick = { konfirmasi = null }) { Text("Batal") }
            }
        )
    }
}
