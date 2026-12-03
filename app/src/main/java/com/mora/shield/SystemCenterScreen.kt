package com.mora.shield

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Pusat Sistem (digabung dari Mora System Manager): monitor baterai/thermal,
 * editor properti runtime, manajer service init, dan backup/restore
 * konfigurasi root. Semua aksi memakai Root.sh dengan validasi ketat.
 */

private val PROTECTED_PROPERTIES = setOf(
    "persist.sys.usb.config", "persist.sys.locale", "persist.sys.timezone"
)

private val CORE_SERVICES = setOf(
    "surfaceflinger", "servicemanager", "hwservicemanager",
    "vold", "installd", "system_server", "lmkd", "netd"
)

private fun isCoreService(name: String): Boolean =
    name.startsWith("zygote") || name in CORE_SERVICES

@Composable
fun SystemCenterScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var output by remember { mutableStateOf("Pilih fitur untuk mulai.") }
    var busy by remember { mutableStateOf(false) }
    var batteryInfo by remember { mutableStateOf(batterySnapshot(context)) }
    var thermalInfo by remember { mutableStateOf(thermalSnapshot(context)) }

    var showPropertyDialog by remember { mutableStateOf(false) }
    var propertyName by remember { mutableStateOf("") }
    var propertyValue by remember { mutableStateOf("") }

    var showServiceDialog by remember { mutableStateOf(false) }
    var serviceName by remember { mutableStateOf("") }

    var showRestoreDialog by remember { mutableStateOf(false) }

    fun runRoot(script: String, label: String) {
        if (Store.rootOk != true) {
            output = "Aksi ini membutuhkan akses root."
            return
        }
        scope.launch {
            busy = true
            val result = withContext(Dispatchers.IO) { Root.sh(script) }
            output = buildString {
                appendLine(if (result.ok) "$label: SUKSES" else "$label: GAGAL (exit ${result.code})")
                append(result.out.trim())
            }.trim()
            busy = false
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            PageIntro(
                "Pusat Sistem",
                "Monitor baterai/thermal, editor properti, service init, dan backup konfigurasi root."
            )
        }
        if (Store.rootOk != true) {
            item {
                MoraCard {
                    Text(
                        "Akses root tidak tersedia",
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.error
                    )
                    Text("Fitur Pusat Sistem memerlukan root (KernelSU/Magisk/APatch). Monitor baterai/thermal tetap bisa dibaca.")
                }
            }
        }

        // ---------- Baterai & Thermal ----------
        item { SectionHeader("Baterai & Thermal") }
        item {
            MoraCard {
                InfoList(
                    listOf(
                        "Baterai" to batteryInfo.first,
                        "Pengisian" to batteryInfo.second,
                        "Status thermal" to thermalInfo
                    )
                )
                OutlinedButton(onClick = {
                    batteryInfo = batterySnapshot(context)
                    thermalInfo = thermalSnapshot(context)
                }) { Text("Perbarui") }
                Text(
                    "Data dari Android framework; sensor yang tidak diekspos perangkat tidak ditampilkan.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // ---------- Editor Properti ----------
        item { SectionHeader("Editor Properti") }
        item {
            MoraCard {
                Text("Ubah properti runtime persist.* / debug.* dengan resetprop (snapshot getprop dibuat dulu).")
                Button(onClick = { showPropertyDialog = true }, enabled = !busy) { Text("Buka editor properti") }
            }
        }

        // ---------- Manajer Service ----------
        item { SectionHeader("Manajer Service") }
        item {
            MoraCard {
                Text("Lihat status service init, jalankan atau hentikan service non-inti. Service inti diblokir.")
                Button(onClick = { showServiceDialog = true }, enabled = !busy) { Text("Buka manajer service") }
            }
        }

        // ---------- Backup & Restore ----------
        item { SectionHeader("Backup Konfigurasi Root") }
        item {
            MoraCard {
                Text("Arsipkan /data/adb/ksu dan /data/adb/modules ke /sdcard/MoraBackup.")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        runRoot(
                            "mkdir -p /sdcard/MoraBackup || exit 1; stamp=\$(date +%Y%m%d-%H%M%S); set --; " +
                                "[ -d /data/adb/ksu ] && set -- \"\$@\" /data/adb/ksu; " +
                                "[ -d /data/adb/modules ] && set -- \"\$@\" /data/adb/modules; " +
                                "[ \"\$#\" -gt 0 ] || exit 4; archive=/sdcard/MoraBackup/mora-config-\$stamp.tar.gz; " +
                                "tar -czf \"\$archive\" \"\$@\" || exit 5; ls -lh \"\$archive\"",
                            "Backup konfigurasi"
                        )
                    }, enabled = !busy) { Text("Buat backup") }
                    OutlinedButton(onClick = { showRestoreDialog = true }, enabled = !busy) {
                        Text("Restore backup terakhir")
                    }
                }
            }
        }

        // ---------- Output ----------
        item { SectionHeader("Output Operasi") }
        item {
            MoraCard {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(output, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    // ---------- Dialog editor properti ----------
    if (showPropertyDialog) {
        AlertDialog(
            onDismissRequest = { showPropertyDialog = false },
            title = { Text("Editor properti runtime") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        propertyName, { propertyName = it },
                        label = { Text("Nama properti (persist.* / debug.*)") }, singleLine = true
                    )
                    OutlinedTextField(
                        propertyValue, { propertyValue = it },
                        label = { Text("Nilai baru") }, singleLine = true
                    )
                    Text(
                        "Snapshot getprop dibuat ke /sdcard/MoraBackup sebelum perubahan. Memakai resetprop -p; bukan penulisan langsung ke partisi /system.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showPropertyDialog = false
                    val key = propertyName.trim()
                    val value = propertyValue
                    if (!key.matches(Regex("[a-zA-Z0-9._-]{1,128}")) ||
                        !(key.startsWith("persist.") || key.startsWith("debug.")) ||
                        key in PROTECTED_PROPERTIES
                    ) {
                        output = "Ditolak: nama properti tidak valid atau termasuk properti boot/security yang dilindungi."
                    } else {
                        runRoot(
                            "mkdir -p /sdcard/MoraBackup && getprop > /sdcard/MoraBackup/getprop-\$(date +%Y%m%d-%H%M%S).txt && " +
                                "command -v resetprop >/dev/null 2>&1 && resetprop -p ${Root.quote(key)} ${Root.quote(value)} && echo OK",
                            "Editor properti"
                        )
                    }
                }) { Text("Backup & Terapkan") }
            },
            dismissButton = { TextButton(onClick = { showPropertyDialog = false }) { Text("Batal") } }
        )
    }

    // ---------- Dialog manajer service ----------
    if (showServiceDialog) {
        AlertDialog(
            onDismissRequest = { showServiceDialog = false },
            title = { Text("Manajer Service") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        serviceName, { serviceName = it },
                        label = { Text("Nama service init") }, singleLine = true
                    )
                    Text(
                        "Nama hanya boleh huruf, angka, titik, garis bawah, dan minus. Service inti (zygote, surfaceflinger, servicemanager, dll.) diblokir.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showServiceDialog = false
                    val name = serviceName.trim()
                    if (!name.matches(Regex("[A-Za-z0-9_.-]{1,100}")) || isCoreService(name)) {
                        output = "Ditolak: nama service tidak valid atau service inti dilindungi."
                    } else {
                        runRoot(
                            "echo 'STATUS:'; getprop init.svc.${name}; echo 'ACTION:'; " +
                                "(setprop ctl.start ${Root.quote(name)} 2>/dev/null && echo start-requested) || true",
                            "Service $name"
                        )
                    }
                }) { Text("Cek / Jalankan") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { showServiceDialog = false }) { Text("Tutup") }
                    TextButton(onClick = {
                        showServiceDialog = false
                        val name = serviceName.trim()
                        if (name.matches(Regex("[A-Za-z0-9_.-]{1,100}")) && !isCoreService(name)) {
                            runRoot(
                                "setprop ctl.stop ${Root.quote(name)} 2>/dev/null && echo stop-requested",
                                "Service $name"
                            )
                        } else {
                            output = "Stop ditolak untuk service inti atau nama tidak valid."
                        }
                    }) { Text("Hentikan", color = MaterialTheme.colorScheme.error) }
                }
            }
        )
    }

    // ---------- Dialog restore ----------
    if (showRestoreDialog) {
        AlertDialog(
            onDismissRequest = { showRestoreDialog = false },
            title = { Text("Restore konfigurasi?") },
            text = {
                Text(
                    "Restore arsip terbaru dari /sdcard/MoraBackup. Operasi menimpa /data/adb/ksu dan /data/adb/modules. " +
                        "Restore modul yang tidak kompatibel dapat menyebabkan bootloop. Pastikan punya akses recovery/fastboot."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showRestoreDialog = false
                    runRoot(
                        "file=\$(ls -1t /sdcard/MoraBackup/mora-config-*.tar.gz 2>/dev/null | head -n 1); " +
                            "[ -n \"\$file\" ] || exit 2; tar -tzf \"\$file\" >/dev/null || exit 3; " +
                            "tar -xzf \"\$file\" -C / && echo RESTORE-OK",
                        "Restore konfigurasi"
                    )
                }) { Text("Restore", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { showRestoreDialog = false }) { Text("Batal") } }
        )
    }
}

private fun batterySnapshot(context: Context): Pair<String, String> {
    val manager = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
    val level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    val status = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val plugged = status?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
    return (if (level >= 0) "$level%" else "N/A") to
        if (plugged == 0) "Tidak mengisi daya" else "Mengisi daya"
}

private fun thermalSnapshot(context: Context): String {
    if (Build.VERSION.SDK_INT < 29) return "Membutuhkan Android 10+"
    val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    return when (power.currentThermalStatus) {
        PowerManager.THERMAL_STATUS_NONE -> "Normal"
        PowerManager.THERMAL_STATUS_LIGHT -> "Ringan"
        PowerManager.THERMAL_STATUS_MODERATE -> "Sedang"
        PowerManager.THERMAL_STATUS_SEVERE -> "Berat"
        PowerManager.THERMAL_STATUS_CRITICAL -> "Kritis"
        PowerManager.THERMAL_STATUS_EMERGENCY -> "Darurat"
        PowerManager.THERMAL_STATUS_SHUTDOWN -> "Shutdown"
        else -> "Tidak diketahui"
    }
}
