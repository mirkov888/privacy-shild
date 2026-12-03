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
import java.io.RandomAccessFile
import java.util.zip.GZIPOutputStream
import kotlin.concurrent.thread

// =====================================================
// Sistem Kedua (DSU) — pasang GSI sebagai sistem kedua
// tanpa menghapus ROM utama (Dynamic System Updates),
// plus pengecek virtualisasi (KVM/Gunyah/AVF) untuk VM
// gaya AndVM. Semua perintah lewat Root.sh.
// =====================================================

private data class DsuInfo(
    val kvm: Boolean = false,
    val gunyah: Boolean = false,
    val gzvm: Boolean = false,
    val avfFeature: Boolean = false,
    val hypervisorProps: String = "",
    val gsiTool: Boolean = false,
    val dynsystem: Boolean = false,
    val imageRunning: Boolean = false,
    val imageInstalled: Boolean = false,
    val abUpdate: Boolean = false,
    val abi: String = "",
    val freeDataGb: Double = -1.0
)

private fun readDsuInfo(context: android.content.Context): DsuInfo {
    val script = """
        for n in kvm gunyah gzvm; do [ -e /dev/${'$'}n ] && echo "node_${'$'}n=1" || echo "node_${'$'}n=0"; done
        command -v gsi_tool >/dev/null 2>&1 && echo gsi_tool=1 || echo gsi_tool=0
        pm path com.android.dynsystem >/dev/null 2>&1 && echo dynsystem=1 || echo dynsystem=0
        echo running=${'$'}(getprop ro.gsid.image_running)
        echo installed=${'$'}(getprop ro.gsid.image_installed)
        echo ab=${'$'}(getprop ro.build.ab_update)
        echo abi=${'$'}(getprop ro.product.cpu.abi)
        df /data | tail -1
        getprop | grep -i hypervisor
    """.trimIndent()
    val r = Root.sh(script)
    val kv = mutableMapOf<String, String>()
    var freeGb = -1.0
    val hyper = StringBuilder()
    r.out.lines().forEach { line ->
        val t = line.trim()
        when {
            t.contains("=") && !t.startsWith("[") -> {
                val p = t.split("=", limit = 2)
                kv[p[0].trim()] = p.getOrElse(1) { "" }.trim()
            }
            t.startsWith("[") && t.contains("hypervisor", ignoreCase = true) -> hyper.appendLine(t)
            t.contains("/data") -> {
                val cols = t.split(Regex("\\s+"))
                // df: Filesystem 1K-blocks Used Available Use% Mounted-on
                cols.getOrNull(3)?.toLongOrNull()?.let { freeGb = it / 1024.0 / 1024.0 }
            }
        }
    }
    return DsuInfo(
        kvm = kv["node_kvm"] == "1",
        gunyah = kv["node_gunyah"] == "1",
        gzvm = kv["node_gzvm"] == "1",
        avfFeature = context.packageManager.hasSystemFeature("android.software.virtualization"),
        hypervisorProps = hyper.toString().trim(),
        gsiTool = kv["gsi_tool"] == "1",
        dynsystem = kv["dynsystem"] == "1",
        imageRunning = kv["running"] == "1",
        imageInstalled = kv["installed"] == "1",
        abUpdate = kv["ab"] == "true",
        abi = kv["abi"] ?: "",
        freeDataGb = freeGb
    )
}

/** Ukuran tak-terkompresi dari footer gzip (ISIZE, 4 byte terakhir little-endian). */
private fun gzipIsize(f: File): Long = try {
    RandomAccessFile(f, "r").use { raf ->
        raf.seek(f.length() - 4)
        val b = ByteArray(4); raf.readFully(b)
        (b[0].toLong() and 0xFF) or ((b[1].toLong() and 0xFF) shl 8) or
            ((b[2].toLong() and 0xFF) shl 16) or ((b[3].toLong() and 0xFF) shl 24)
    }
} catch (e: Exception) { 0L }

@Composable
fun DsuScreen() {
    val context = LocalContext.current
    val rootOk by produceState<Boolean?>(initialValue = null) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Root.available() }
    }
    var info by remember { mutableStateOf<DsuInfo?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var pickedUri by remember { mutableStateOf<Uri?>(null) }
    var pickedName by remember { mutableStateOf("") }
    var userdataGb by remember { mutableStateOf(8) }
    var confirm by remember { mutableStateOf<String?>(null) } // install / sticky / oneshot / reboot

    fun refresh() {
        if (busy) return
        busy = true
        thread {
            val i = readDsuInfo(context)
            info = i
            busy = false
        }
    }

    LaunchedEffect(rootOk) { if (rootOk == true && info == null) refresh() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            pickedUri = uri
            pickedName = uri.lastPathSegment?.substringAfterLast('/') ?: "image"
            status = "Berkas dipilih: $pickedName"
        }
    }

    fun runShell(label: String, script: String) {
        busy = true
        status = "$label…"
        thread {
            val r = Root.sh(script)
            status = if (r.ok) "$label selesai." + if (r.out.isNotBlank()) "\n${r.out.take(300)}" else ""
            else "$label gagal (kode ${r.code})." + if (r.out.isNotBlank()) "\n${r.out.take(300)}" else ""
            busy = false
            refresh()
        }
    }

    fun installGsi() {
        val uri = pickedUri ?: return
        busy = true
        status = "Menyiapkan image…"
        thread {
            try {
                val dir = context.getExternalFilesDir(null) ?: context.filesDir
                val gzFile = File(dir, "mora_dsu.img.gz")
                val isGz = pickedName.endsWith(".gz", ignoreCase = true)
                var systemSize = 0L
                var copied = 0L
                context.contentResolver.openInputStream(uri)?.use { input ->
                    if (isGz) {
                        FileOutputStream(gzFile).use { out ->
                            val buf = ByteArray(1 shl 16)
                            while (true) {
                                val n = input.read(buf); if (n < 0) break
                                out.write(buf, 0, n); copied += n
                                if (copied % (64L * 1024 * 1024) < buf.size) status = "Menyalin image… ${copied / 1024 / 1024} MB"
                            }
                        }
                        systemSize = gzipIsize(gzFile)
                        if (systemSize <= 0L) systemSize = gzFile.length()
                    } else {
                        GZIPOutputStream(FileOutputStream(gzFile)).use { out ->
                            val buf = ByteArray(1 shl 16)
                            while (true) {
                                val n = input.read(buf); if (n < 0) break
                                out.write(buf, 0, n); copied += n; systemSize += n
                                if (copied % (64L * 1024 * 1024) < buf.size) status = "Mengompres image… ${copied / 1024 / 1024} MB"
                            }
                        }
                    }
                } ?: throw IllegalStateException("Berkas tidak bisa dibaca")
                val userdataBytes = userdataGb.toLong() * 1024 * 1024 * 1024
                val cmd = "am start-activity -n com.android.dynsystem/com.android.dynsystem.VerificationActivity" +
                    " -a android.os.image.action.START_INSTALL" +
                    " -d " + Root.quote("file://" + gzFile.absolutePath) +
                    " --el KEY_SYSTEM_SIZE $systemSize --el KEY_USERDATA_SIZE $userdataBytes"
                val r = Root.sh(cmd)
                status = if (r.ok) "Permintaan pemasangan dikirim. Selesaikan konfirmasi sistem yang muncul, tunggu proses selesai, lalu reboot ke sistem kedua dari notifikasi DSU."
                else "Gagal memulai pemasangan (kode ${r.code}).\n${r.out.take(300)}"
            } catch (e: Exception) {
                status = "Gagal menyiapkan image: ${e.message}"
            }
            busy = false
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageIntro(
            "Sistem Kedua (DSU)",
            "Coba GSI/custom ROM lain sebagai sistem kedua tanpa menghapus ROM utama, plus pengecek virtualisasi untuk VM gaya AndVM."
        )

        if (rootOk == false) {
            MoraCard {
                Text("Root tidak tersedia", fontWeight = FontWeight.Bold)
                Text(
                    "Fitur ini butuh root (KernelSU/Magisk) untuk membaca status DSU dan menjalankan perintah sistem.",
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
            // ---------- Pengecek virtualisasi ----------
            MoraCard {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Virtualisasi (VM gaya AndVM)", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    IconButton(onClick = { refresh() }, enabled = !busy) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Periksa ulang")
                    }
                }
                val virtAda = i.kvm || i.gunyah || i.gzvm
                StatusChip(
                    text = if (virtAda) "Virtualisasi terdeteksi" else "Tidak didukung di perangkat ini",
                    container = if (virtAda) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                    content = if (virtAda) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer
                )
                InfoList(
                    listOf(
                        "/dev/kvm" to if (i.kvm) "Ada" else "Tidak ada",
                        "/dev/gunyah" to if (i.gunyah) "Ada" else "Tidak ada",
                        "/dev/gzvm" to if (i.gzvm) "Ada" else "Tidak ada",
                        "Fitur AVF" to if (i.avfFeature) "Ada" else "Tidak ada"
                    )
                )
                if (i.hypervisorProps.isNotBlank()) {
                    Text(i.hypervisorProps, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    if (virtAda) "Node virtualisasi ditemukan — VM Android berjendela (AndVM/DroidVM) mungkin bisa dicoba."
                    else "Tidak ada node virtualisasi non-protected. VM Android berjendela gaya AndVM tidak bisa jalan di chipset/kernel ini — ini batas hardware, bukan batas aplikasi.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // ---------- Status DSU ----------
            MoraCard {
                Text("Status DSU", fontWeight = FontWeight.Bold)
                InfoList(
                    listOf(
                        "gsi_tool" to if (i.gsiTool) "Ada" else "Tidak ada",
                        "Layanan DSU" to if (i.dynsystem) "Ada" else "Tidak ada",
                        "Sedang di DSU" to if (i.imageRunning) "Ya — ini sistem kedua" else "Tidak",
                        "DSU terpasang" to if (i.imageInstalled) "Ya" else "Tidak terdeteksi",
                        "Ruang bebas /data" to if (i.freeDataGb >= 0) "%.1f GB".format(i.freeDataGb) else "?",
                        "Tipe GSI cocok" to ((if (i.abUpdate) "arm64-ab" else "arm64-a") + if (i.abi.isNotBlank()) " · ${i.abi}" else "")
                    )
                )
                if (!i.gsiTool || !i.dynsystem) {
                    Text(
                        "ROM ini tampaknya tidak menyediakan DSU (gsi_tool/layanan dynsystem tidak ditemukan), jadi pemasangan GSI lewat DSU tidak tersedia.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }

            // ---------- Pasang GSI ----------
            MoraCard {
                Text("Pasang GSI sebagai sistem kedua", fontWeight = FontWeight.Bold)
                Text(
                    "Pilih berkas GSI (.img atau .img.gz) yang cocok dengan tipe di atas. DSU memasang GSI generik, bukan ROM khusus perangkat — kamera/sensor/fitur vendor mungkin tidak sempurna. ROM utama tidak diubah dan DSU bisa dibuang kapan pun.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (pickedName.isNotBlank()) {
                    Text("Berkas: $pickedName", style = MaterialTheme.typography.labelMedium)
                }
                Text("Ukuran userdata sistem kedua", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(4, 8, 16).forEach { gb ->
                        FilterChip(selected = userdataGb == gb, onClick = { userdataGb = gb }, label = { Text("$gb GB") })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }, enabled = !busy) { Text("Pilih berkas GSI") }
                    Button(
                        onClick = { confirm = "install" },
                        enabled = !busy && pickedUri != null && i.gsiTool && i.dynsystem
                    ) { Text("Pasang GSI") }
                }
            }

            // ---------- Unduh GSI populer ----------
            MoraCard {
                Text("Unduh GSI populer", fontWeight = FontWeight.Bold)
                Text(
                    "Pilih varian yang sesuai tipe perangkatmu (${if (i.abUpdate) "arm64-ab" else "arm64-a"}). GMS = dengan Google Apps, Vanilla = tanpa. Berkas .xz harus diekstrak dulu menjadi .img.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                val gsiSources = listOf(
                    Triple("Daftar GSI lengkap (TrebleDroid)", "Semua ROM & versi Android: LineageOS, crDroid, PixelOS, Evolution X, dll.", "https://github.com/TrebleDroid/treble_experimentations/wiki/Generic-System-Image-%28GSI%29-list"),
                    Triple("LineageOS GSI (Andy Yan)", "Build LineageOS klasik untuk semua arsitektur (.xz, ekstrak dulu)", "https://sourceforge.net/projects/andyyan-gsi/files/"),
                    Triple("Google GSI resmi (AOSP)", "GSI resmi Google, dengan atau tanpa GMS", "https://developer.android.com/topic/generic-system-image/releases?hl=en&authuser=00"),
                    Triple("Panduan + tautan unduhan (DroidWin)", "Tautan LineageOS, crDroid, PixelOS, DerpFest, RisingOS, dll. + panduan pasang", "https://droidwin.com/how-to-download-install-android-16-gsi-with-without-twrp/")
                )
                gsiSources.forEach { (name, desc, url) ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(desc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = {
                            try {
                                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url)))
                            } catch (e: Exception) {
                                status = "Tidak bisa membuka tautan: ${e.message}"
                            }
                        }) { Text("Buka") }
                    }
                }
            }

            // ---------- Kelola DSU ----------
            MoraCard {
                Text("Kelola sistem kedua", fontWeight = FontWeight.Bold)
                Text(
                    "Permanen (sticky): DSU tetap terpasang di setiap reboot sampai dibuang. Sekali pakai: DSU dibuang otomatis setelah reboot berikutnya. Untuk membuang sekarang juga, pakai tombol \"Discard\" pada notifikasi DSU.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { confirm = "sticky" }, enabled = !busy && i.gsiTool) { Text("Permanen") }
                    OutlinedButton(onClick = { confirm = "oneshot" }, enabled = !busy && i.gsiTool) { Text("Sekali pakai") }
                    OutlinedButton(onClick = { confirm = "reboot" }, enabled = !busy) { Text("Reboot") }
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
        val (title, body) = when (action) {
            "install" -> "Pasang GSI ini?" to "GSI akan dipasang sebagai sistem kedua (userdata $userdataGb GB). Pastikan tipe GSI cocok (${if (info?.abUpdate == true) "arm64-ab" else "arm64-a"}), ruang bebas cukup, dan bootloader sudah unlocked. ROM utama tidak diubah."
            "sticky" -> "Jadikan DSU permanen?" to "Setiap reboot akan masuk ke sistem kedua sampai DSU dibuang (Discard pada notifikasi DSU)."
            "oneshot" -> "Jadikan DSU sekali pakai?" to "DSU hanya dipakai pada reboot berikutnya, lalu dibuang otomatis."
            else -> "Reboot sekarang?" to "Perangkat akan reboot. Jika DSU terpasang dan aktif, reboot masuk ke sistem kedua."
        }
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    when (action) {
                        "install" -> installGsi()
                        "sticky" -> runShell("Mengaktifkan mode permanen", "gsi_tool enable")
                        "oneshot" -> runShell("Mengaktifkan mode sekali pakai", "gsi_tool disable")
                        "reboot" -> runShell("Reboot", "reboot")
                    }
                }) { Text("Lanjutkan") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Batal") } }
        )
    }
}
