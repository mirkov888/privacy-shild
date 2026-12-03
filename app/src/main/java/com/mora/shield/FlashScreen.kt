package com.mora.shield

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

// =====================================================
// Flash & Recovery — flash image ke partisi HP sendiri
// lewat root (dd), backup partisi, pasang zip otomatis
// lewat recovery (OpenRecoveryScript), dan menu reboot.
// Aplikasi tidak bisa fastboot-flash dirinya sendiri;
// itu wilayah layar Fastboot via OTG (HP lain).
// =====================================================

/** Seperti Root.sh tetapi dengan timeout lebih panjang untuk dd besar. */
private fun rootLong(script: String, timeoutSec: Long = 600): Root.Result = try {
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

/** Partisi yang aman diflash dari dalam Android (whitelist). */
private val FLASHABLE = listOf(
    "boot", "init_boot", "vendor_boot", "recovery", "dtbo",
    "vbmeta", "vbmeta_system", "vbmeta_vendor"
)

private data class FlashInfo(
    val slotSuffix: String = "",
    val abUpdate: Boolean = false,
    val partitions: List<String> = emptyList() // nama lengkap di by-name, mis. boot_a
)

private fun readFlashInfo(): FlashInfo {
    val script = """
        echo slot=${'$'}(getprop ro.boot.slot_suffix)
        echo ab=${'$'}(getprop ro.build.ab_update)
        ls /dev/block/by-name/ 2>/dev/null
    """.trimIndent()
    val r = Root.sh(script)
    var slot = ""
    var ab = false
    val parts = mutableListOf<String>()
    r.out.lines().forEach { line ->
        val t = line.trim()
        when {
            t.startsWith("slot=") -> slot = t.removePrefix("slot=").trim()
            t.startsWith("ab=") -> ab = t.removePrefix("ab=").trim() == "true"
            t.isNotBlank() && !t.contains(" ") -> parts.add(t)
        }
    }
    return FlashInfo(slotSuffix = slot, abUpdate = ab, partitions = parts)
}

private fun partitionSize(name: String): Long {
    val script = """
        P=/dev/block/by-name/$name
        S=${'$'}(blockdev --getsize64 ${'$'}P 2>/dev/null)
        if [ -z "${'$'}S" ]; then
          D=${'$'}(basename ${'$'}(readlink -f ${'$'}P))
          S=${'$'}(( ${'$'}(cat /sys/class/block/${'$'}D/size 2>/dev/null || echo 0) * 512 ))
        fi
        echo ${'$'}S
    """.trimIndent()
    return Root.sh(script).out.trim().lines().lastOrNull()?.trim()?.toLongOrNull() ?: 0L
}

private fun fmtSize(bytes: Long): String = when {
    bytes >= 1024L * 1024 * 1024 -> "%.2f GB".format(bytes / 1024.0 / 1024 / 1024)
    bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024)
    bytes >= 1024 -> "%.1f KB".format(bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
fun FlashScreen() {
    val context = LocalContext.current
    val rootOk by produceState<Boolean?>(initialValue = null) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Root.available() }
    }
    var info by remember { mutableStateOf<FlashInfo?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }

    var imgUri by remember { mutableStateOf<Uri?>(null) }
    var imgName by remember { mutableStateOf("") }
    var zipUri by remember { mutableStateOf<Uri?>(null) }
    var zipName by remember { mutableStateOf("") }

    var selBase by remember { mutableStateOf("boot") }
    var selSlot by remember { mutableStateOf("aktif") } // aktif / sebelah
    var confirm by remember { mutableStateOf<String?>(null) } // flash / backup / zip / reboot:<target>

    fun refresh() {
        if (busy) return
        busy = true
        thread {
            info = readFlashInfo()
            busy = false
        }
    }

    LaunchedEffect(rootOk) { if (rootOk == true && info == null) refresh() }

    val imgPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            imgUri = uri
            imgName = uri.lastPathSegment?.substringAfterLast('/') ?: "image.img"
            status = "Image dipilih: $imgName"
        }
    }
    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            zipUri = uri
            zipName = uri.lastPathSegment?.substringAfterLast('/') ?: "paket.zip"
            status = "Zip dipilih: $zipName"
        }
    }

    fun targetPartition(i: FlashInfo): String {
        val slotted = i.partitions.contains("${selBase}_a") || i.partitions.contains("${selBase}_b")
        if (!slotted) return selBase
        val cur = i.slotSuffix.ifBlank { "_a" }
        val other = if (cur == "_a") "_b" else "_a"
        return selBase + if (selSlot == "aktif") cur else other
    }

    fun copyPicked(uri: Uri, destName: String, label: String): File? {
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        val dest = File(dir, destName)
        var copied = 0L
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(dest).use { out ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n); copied += n
                    if (copied % (64L * 1024 * 1024) < buf.size) status = "$label… ${copied / 1024 / 1024} MB"
                }
            }
        } ?: return null
        return dest
    }

    fun doFlash(i: FlashInfo) {
        val uri = imgUri ?: return
        val part = targetPartition(i)
        busy = true
        status = "Menyalin image…"
        thread {
            try {
                val f = copyPicked(uri, "mora_flash.img", "Menyalin image")
                    ?: throw IllegalStateException("Berkas tidak bisa dibaca")
                val partSize = partitionSize(part)
                if (partSize > 0 && f.length() > partSize) {
                    status = "Dibatalkan: image (${fmtSize(f.length())}) lebih besar dari partisi $part (${fmtSize(partSize)})."
                    busy = false
                    return@thread
                }
                status = "Memflash $part (${fmtSize(f.length())})… jangan matikan HP."
                val r = rootLong(
                    "dd if=" + Root.quote(f.absolutePath) + " of=/dev/block/by-name/$part bs=4M conv=fsync && sync"
                )
                status = if (r.ok) "Flash $part selesai. Perubahan berlaku setelah reboot."
                else "Flash $part gagal (kode ${r.code}).\n${r.out.take(300)}"
            } catch (e: Exception) {
                status = "Flash gagal: ${e.message}"
            }
            busy = false
        }
    }

    fun doBackup(i: FlashInfo) {
        val part = targetPartition(i)
        busy = true
        status = "Mencadangkan $part…"
        thread {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
            val dest = "/sdcard/MoraBackup/${part}_$stamp.img"
            val r = rootLong("mkdir -p /sdcard/MoraBackup && dd if=/dev/block/by-name/$part of=" + Root.quote(dest) + " bs=4M conv=fsync && sync")
            status = if (r.ok) "Backup selesai: $dest"
            else "Backup $part gagal (kode ${r.code}).\n${r.out.take(300)}"
            busy = false
        }
    }

    fun doZipInstall() {
        val uri = zipUri ?: return
        busy = true
        status = "Menyiapkan zip…"
        thread {
            try {
                val safeName = zipName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "paket.zip" }
                val f = copyPicked(uri, safeName, "Menyalin zip")
                    ?: throw IllegalStateException("Berkas tidak bisa dibaca")
                val script = """
                    mkdir -p /sdcard/MoraFlash
                    cp ${Root.quote(f.absolutePath)} /sdcard/MoraFlash/$safeName || exit 1
                    printf 'install /sdcard/MoraFlash/$safeName\n' > /cache/recovery/openrecoveryscript 2>/dev/null || true
                    mkdir -p /data/cache/recovery 2>/dev/null
                    printf 'install /sdcard/MoraFlash/$safeName\n' > /data/cache/recovery/openrecoveryscript 2>/dev/null || true
                    sync
                    echo ok
                """.trimIndent()
                val r = Root.sh(script)
                if (!r.ok || !r.out.contains("ok")) {
                    status = "Gagal menyiapkan skrip recovery (kode ${r.code}).\n${r.out.take(300)}"
                    busy = false
                    return@thread
                }
                status = "Skrip terpasang. Reboot ke recovery…"
                Root.sh("reboot recovery")
            } catch (e: Exception) {
                status = "Gagal: ${e.message}"
            }
            busy = false
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageIntro(
            "Flash & Recovery",
            "Flash image ke partisi HP ini lewat root, backup partisi, pasang zip otomatis lewat recovery, dan menu reboot. Salah partisi bisa membuat HP tidak bisa boot — backup dulu."
        )

        if (rootOk == false) {
            MoraCard {
                Text("Root tidak tersedia", fontWeight = FontWeight.Bold)
                Text(
                    "Fitur ini butuh root (KernelSU/Magisk) untuk menulis partisi dan menjalankan perintah sistem.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            return@Column
        }
        if (rootOk == null || (info == null && busy)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp))
                Text("Memeriksa perangkat…", style = MaterialTheme.typography.bodyMedium)
            }
        }

        info?.let { i ->
            val available = FLASHABLE.filter { base ->
                i.partitions.contains(base) || i.partitions.contains("${base}_a") || i.partitions.contains("${base}_b")
            }
            val part = targetPartition(i)
            val slotted = i.partitions.contains("${selBase}_a") || i.partitions.contains("${selBase}_b")

            // ---------- Info perangkat ----------
            MoraCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Perangkat", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = { refresh() }, enabled = !busy) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Periksa ulang")
                    }
                }
                InfoList(
                    listOf(
                        "Slot aktif" to if (i.abUpdate) i.slotSuffix.ifBlank { "?" } else "Bukan A/B",
                        "Partisi terdeteksi" to "${i.partitions.size}",
                        "Target terpilih" to part
                    )
                )
            }

            // ---------- Pilih partisi ----------
            MoraCard {
                Text("Partisi target", fontWeight = FontWeight.Bold)
                Text(
                    "Hanya partisi yang aman diflash dari dalam Android. Partisi sistem besar (super/system/vendor/userdata) sengaja tidak disediakan — pasang ROM lewat zip recovery di bawah.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                available.chunked(3).forEach { rowParts ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowParts.forEach { base ->
                            FilterChip(selected = selBase == base, onClick = { selBase = base }, label = { Text(base) })
                        }
                    }
                }
                if (slotted && i.abUpdate) {
                    Text("Slot", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(selected = selSlot == "aktif", onClick = { selSlot = "aktif" }, label = { Text("Aktif (${i.slotSuffix.ifBlank { "_a" }})") })
                        FilterChip(selected = selSlot == "sebelah", onClick = { selSlot = "sebelah" }, label = { Text("Sebelah") })
                    }
                }
            }

            // ---------- Flash image ----------
            MoraCard {
                Text("Flash image (.img)", fontWeight = FontWeight.Bold)
                Text(
                    "Image ditulis langsung ke partisi $part. Pastikan image memang untuk perangkat ini dan partisi ini — image yang salah bisa membuat HP tidak bisa boot.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (imgName.isNotBlank()) {
                    Text("Berkas: $imgName", style = MaterialTheme.typography.labelMedium)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { imgPicker.launch(arrayOf("*/*")) }, enabled = !busy) { Text("Pilih .img") }
                    Button(onClick = { confirm = "flash" }, enabled = !busy && imgUri != null) { Text("Flash ke $part") }
                }
            }

            // ---------- Backup partisi ----------
            MoraCard {
                Text("Backup partisi", fontWeight = FontWeight.Bold)
                Text(
                    "Salin partisi $part ke /sdcard/MoraBackup/ sebelum bereksperimen, supaya bisa dikembalikan dengan fitur flash di atas.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(onClick = { confirm = "backup" }, enabled = !busy) { Text("Backup $part") }
            }

            // ---------- Pasang zip via recovery ----------
            MoraCard {
                Text("Pasang zip lewat recovery", fontWeight = FontWeight.Bold)
                Text(
                    "Zip (ROM, modul, dll.) disalin ke /sdcard/MoraFlash/, lalu HP reboot ke recovery dan memasangnya otomatis (OpenRecoveryScript). Butuh recovery kustom seperti TWRP/OrangeFox.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (zipName.isNotBlank()) {
                    Text("Berkas: $zipName", style = MaterialTheme.typography.labelMedium)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { zipPicker.launch(arrayOf("*/*")) }, enabled = !busy) { Text("Pilih .zip") }
                    Button(onClick = { confirm = "zip" }, enabled = !busy && zipUri != null) { Text("Pasang & reboot recovery") }
                }
            }

            // ---------- Menu reboot ----------
            MoraCard {
                Text("Reboot", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { confirm = "reboot:sistem" }, enabled = !busy) { Text("Sistem") }
                    OutlinedButton(onClick = { confirm = "reboot:recovery" }, enabled = !busy) { Text("Recovery") }
                    OutlinedButton(onClick = { confirm = "reboot:bootloader" }, enabled = !busy) { Text("Bootloader") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { confirm = "reboot:fastboot" }, enabled = !busy) { Text("Fastbootd") }
                    OutlinedButton(onClick = { confirm = "reboot:off" }, enabled = !busy) { Text("Matikan") }
                }
            }
        }

        status?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(8.dp))
    }

    // ---------- Dialog konfirmasi ----------
    confirm?.let { action ->
        val i = info
        val part = if (i != null) targetPartition(i) else selBase
        val (title, body) = when {
            action == "flash" -> "Flash ke $part?" to "Berkas \"$imgName\" akan ditulis menimpa partisi $part. Jika image salah perangkat/partisi, HP bisa gagal boot. Sudah backup partisi ini?"
            action == "backup" -> "Backup $part?" to "Partisi $part akan disalin ke /sdcard/MoraBackup/. Proses bisa memakan waktu tergantung ukuran partisi."
            action == "zip" -> "Pasang \"$zipName\"?" to "HP akan reboot ke recovery dan memasang zip ini otomatis. Pastikan zip memang untuk perangkat ini dan recovery kustom (TWRP/OrangeFox) terpasang."
            action == "reboot:sistem" -> "Reboot ke sistem?" to "HP akan reboot normal."
            action == "reboot:recovery" -> "Reboot ke recovery?" to "HP akan reboot ke mode recovery."
            action == "reboot:bootloader" -> "Reboot ke bootloader?" to "HP akan reboot ke mode bootloader/fastboot. Keluar dengan tombol daya atau perintah fastboot reboot."
            action == "reboot:fastboot" -> "Reboot ke fastbootd?" to "HP akan reboot ke fastbootd (fastboot mode userspace) untuk partisi dinamis."
            else -> "Matikan HP?" to "HP akan dimatikan."
        }
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    when {
                        action == "flash" -> i?.let { doFlash(it) }
                        action == "backup" -> i?.let { doBackup(it) }
                        action == "zip" -> doZipInstall()
                        action == "reboot:sistem" -> thread { Root.sh("reboot") }
                        action == "reboot:recovery" -> thread { Root.sh("reboot recovery") }
                        action == "reboot:bootloader" -> thread { Root.sh("reboot bootloader") }
                        action == "reboot:fastboot" -> thread { Root.sh("reboot fastboot") }
                        action == "reboot:off" -> thread { Root.sh("reboot -p") }
                    }
                }) { Text("Lanjutkan") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Batal") } }
        )
    }
}
