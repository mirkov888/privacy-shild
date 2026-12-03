package com.mora.shield

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.concurrent.thread

// =====================================================
// Fastboot via OTG — HP ini menjadi host fastboot untuk
// HP LAIN yang disambungkan dengan kabel OTG dalam mode
// fastboot (gaya Bugjaeger). Protokol fastboot standar
// lewat USB Host API. Tidak butuh root.
// =====================================================

private const val ACTION_USB_PERMISSION = "com.mora.shield.USB_PERMISSION"

private class FastbootClient(
    val device: UsbDevice,
    private val conn: UsbDeviceConnection,
    private val epIn: UsbEndpoint,
    private val epOut: UsbEndpoint,
    private val iface: UsbInterface
) {
    fun close() {
        try { conn.releaseInterface(iface) } catch (_: Exception) {}
        try { conn.close() } catch (_: Exception) {}
    }

    private fun readPacket(timeoutMs: Int): Pair<String, String>? {
        val buf = ByteArray(4096)
        val n = conn.bulkTransfer(epIn, buf, buf.size, timeoutMs)
        if (n < 4) return null
        val header = String(buf, 0, 4, Charsets.US_ASCII)
        val payload = if (n > 4) String(buf, 4, n - 4, Charsets.US_ASCII) else ""
        return header to payload
    }

    /** Kirim perintah ASCII; kumpulkan INFO ke log; kembalikan payload OKAY, atau null jika FAIL/timeout. */
    fun command(cmd: String, log: (String) -> Unit, timeoutMs: Int = 15000): String? {
        val bytes = cmd.toByteArray(Charsets.US_ASCII)
        if (conn.bulkTransfer(epOut, bytes, bytes.size, 5000) < 0) {
            log("Gagal mengirim perintah: $cmd")
            return null
        }
        while (true) {
            val pkt = readPacket(timeoutMs) ?: run { log("Timeout menunggu respons: $cmd"); return null }
            when (pkt.first) {
                "INFO" -> log(pkt.second)
                "OKAY" -> return pkt.second
                "FAIL" -> { log("FAIL: ${pkt.second}"); return null }
                "DATA" -> { log("DATA tak terduga: ${pkt.second}"); return pkt.second }
                else -> { log("Respons tidak dikenal: ${pkt.first} ${pkt.second}"); return null }
            }
        }
    }

    fun getVar(name: String, log: (String) -> Unit): String? = command("getvar:$name", log)

    fun getVarAll(log: (String) -> Unit): Map<String, String> {
        val map = linkedMapOf<String, String>()
        val collect: (String) -> Unit = { line ->
            val idx = line.indexOf(':')
            if (idx > 0) map[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
            log(line)
        }
        command("getvar:all", collect, 20000)
        return map
    }

    /** Unduh berkas ke perangkat target (perintah download: fastboot). */
    fun download(file: File, log: (String) -> Unit, progress: (Int) -> Unit): Boolean {
        val size = file.length()
        val cmd = "download:%08x".format(size)
        val bytes = cmd.toByteArray(Charsets.US_ASCII)
        if (conn.bulkTransfer(epOut, bytes, bytes.size, 5000) < 0) {
            log("Gagal memulai download")
            return false
        }
        var ready = false
        while (!ready) {
            val pkt = readPacket(15000) ?: run { log("Timeout menunggu DATA"); return false }
            when (pkt.first) {
                "INFO" -> log(pkt.second)
                "DATA" -> ready = true
                "FAIL" -> { log("FAIL: ${pkt.second}"); return false }
                else -> { log("Respons tidak dikenal: ${pkt.first} ${pkt.second}"); return false }
            }
        }
        var sent = 0L
        FileInputStream(file).use { input ->
            val buf = ByteArray(512 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                var off = 0
                while (off < n) {
                    val w = conn.bulkTransfer(epOut, buf, off, n - off, 30000)
                    if (w < 0) { log("Gagal mengirim data pada offset ${sent + off}"); return false }
                    off += w
                }
                sent += n
                if (size > 0) progress((sent * 100 / size).toInt())
            }
        }
        while (true) {
            val pkt = readPacket(60000) ?: run { log("Timeout menunggu OKAY download"); return false }
            when (pkt.first) {
                "INFO" -> log(pkt.second)
                "OKAY" -> return true
                "FAIL" -> { log("FAIL: ${pkt.second}"); return false }
                else -> { log("Respons tidak dikenal: ${pkt.first} ${pkt.second}"); return false }
            }
        }
    }
}

private fun findFastbootInterface(dev: UsbDevice): UsbInterface? {
    var fallback: UsbInterface? = null
    for (i in 0 until dev.interfaceCount) {
        val iface = dev.getInterface(i)
        var hasIn = false
        var hasOut = false
        for (k in 0 until iface.endpointCount) {
            val ep = iface.getEndpoint(k)
            if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                if (ep.direction == UsbConstants.USB_DIR_IN) hasIn = true else hasOut = true
            }
        }
        if (!hasIn || !hasOut) continue
        if (iface.interfaceClass == 0xFF && iface.interfaceSubclass == 0x42 && iface.interfaceProtocol == 0x03) return iface
        if (fallback == null) fallback = iface
    }
    return fallback
}

private fun parseFastbootSize(s: String?): Long {
    if (s.isNullOrBlank()) return 0L
    val t = s.trim()
    return try {
        if (t.startsWith("0x", ignoreCase = true)) t.substring(2).toLong(16) else t.toLong()
    } catch (_: Exception) { 0L }
}

@Composable
fun FastbootHostScreen() {
    val context = LocalContext.current
    val usbManager = remember { context.getSystemService(Context.USB_SERVICE) as UsbManager }
    val hasUsbHost = remember { context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_USB_HOST) }

    var fb by remember { mutableStateOf<FastbootClient?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var vars by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var partition by remember { mutableStateOf("boot") }
    var customCmd by remember { mutableStateOf("") }
    var progress by remember { mutableStateOf(-1) }
    var confirm by remember { mutableStateOf<String?>(null) } // flash / boot / erase / unlock / lock
    var imgUri by remember { mutableStateOf<Uri?>(null) }
    var imgName by remember { mutableStateOf("") }
    val logs = remember { mutableStateListOf<String>() }

    fun log(line: String) {
        logs.add(line)
        while (logs.size > 200) logs.removeAt(0)
    }

    fun refreshVars() {
        val c = fb ?: return
        thread {
            val all = c.getVarAll { log(it) }
            if (all.isNotEmpty()) vars = all
        }
    }

    fun openConnection(dev: UsbDevice) {
        thread {
            val iface = findFastbootInterface(dev)
            if (iface == null) {
                status = "Perangkat tidak punya interface fastboot."
                return@thread
            }
            var epIn: UsbEndpoint? = null
            var epOut: UsbEndpoint? = null
            for (k in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(k)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (ep.direction == UsbConstants.USB_DIR_IN) epIn = ep else epOut = ep
                }
            }
            if (epIn == null || epOut == null) {
                status = "Endpoint bulk fastboot tidak ditemukan."
                return@thread
            }
            val c = usbManager.openDevice(dev)
            if (c == null) {
                status = "Gagal membuka perangkat USB."
                return@thread
            }
            if (!c.claimInterface(iface, true)) {
                status = "Gagal claim interface USB."
                c.close()
                return@thread
            }
            fb = FastbootClient(dev, c, epIn, epOut, iface)
            status = "Terhubung ke ${dev.productName ?: dev.deviceName} (VID:PID %04x:%04x)".format(dev.vendorId, dev.productId)
            log("Terhubung ke perangkat fastboot.")
            refreshVars()
        }
    }

    fun scanAndConnect() {
        val dev = usbManager.deviceList.values.firstOrNull { findFastbootInterface(it) != null }
        if (dev == null) {
            status = "Tidak ada perangkat fastboot. Sambungkan HP target (mode fastboot) dengan kabel OTG, lalu pindai lagi."
            return
        }
        if (usbManager.hasPermission(dev)) {
            openConnection(dev)
        } else {
            status = "Meminta izin USB…"
            val pi = PendingIntent.getBroadcast(
                context, 0, Intent(ACTION_USB_PERMISSION),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            usbManager.requestPermission(dev, pi)
        }
    }

    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.action) {
                    ACTION_USB_PERMISSION -> {
                        val dev = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                        val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                        if (granted && dev != null) openConnection(dev)
                        else status = "Izin USB ditolak."
                    }
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                        val dev = intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE)
                        if (dev != null && fb?.device?.deviceId == dev.deviceId) {
                            fb?.close()
                            fb = null
                            vars = emptyMap()
                            status = "Perangkat fastboot terputus."
                            log("Perangkat terputus.")
                        }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose {
            try { context.unregisterReceiver(receiver) } catch (_: Exception) {}
            fb?.close()
            fb = null
        }
    }

    val imgPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            imgUri = uri
            imgName = uri.lastPathSegment?.substringAfterLast('/') ?: "image.img"
            status = "Image dipilih: $imgName"
        }
    }

    fun runCmd(cmd: String, timeoutMs: Int = 15000, after: (() -> Unit)? = null) {
        val c = fb ?: return
        if (busy) return
        busy = true
        thread {
            log("> $cmd")
            val r = c.command(cmd, { log(it) }, timeoutMs)
            if (r != null) log("OKAY${if (r.isNotBlank()) ": $r" else ""}")
            busy = false
            after?.invoke()
        }
    }

    fun doFlash(bootOnly: Boolean) {
        val c = fb ?: return
        val uri = imgUri ?: return
        val part = partition.trim()
        if (!bootOnly && part.isBlank()) { status = "Nama partisi kosong."; return }
        busy = true
        progress = 0
        status = "Menyiapkan image…"
        thread {
            try {
                val dir = context.getExternalFilesDir(null) ?: context.filesDir
                val f = File(dir, "mora_fb.img")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(f).use { out ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = input.read(buf); if (n < 0) break
                            out.write(buf, 0, n)
                        }
                    }
                } ?: throw IllegalStateException("Berkas tidak bisa dibaca")

                val maxDl = parseFastbootSize(vars["max-download-size"])
                if (maxDl > 0 && f.length() > maxDl) {
                    status = "Image (${f.length() / 1024 / 1024} MB) lebih besar dari max-download-size perangkat (${maxDl / 1024 / 1024} MB). Image sparse belum didukung versi ini."
                    busy = false
                    progress = -1
                    return@thread
                }

                log("Mengunduh ${f.length() / 1024 / 1024} MB ke perangkat…")
                val ok = c.download(f, { log(it) }, { p -> progress = p })
                if (!ok) {
                    status = "Download ke perangkat gagal."
                    busy = false
                    progress = -1
                    return@thread
                }
                if (bootOnly) {
                    log("> boot")
                    val r = c.command("boot", { log(it) }, 60000)
                    status = if (r != null) "Perangkat boot dari image (tanpa flash)." else "Boot gagal."
                } else {
                    log("> flash:$part")
                    val r = c.command("flash:$part", { log(it) }, 180000)
                    status = if (r != null) "Flash $part selesai." else "Flash $part gagal — lihat log."
                }
            } catch (e: Exception) {
                status = "Gagal: ${e.message}"
            }
            busy = false
            progress = -1
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageIntro(
            "Fastboot via OTG",
            "HP ini menjadi host fastboot untuk HP lain: sambungkan HP target dalam mode fastboot dengan kabel OTG, lalu flash/erase/reboot dari sini. Tidak butuh root."
        )

        if (!hasUsbHost) {
            MoraCard {
                Text("USB host tidak didukung", fontWeight = FontWeight.Bold)
                Text(
                    "Perangkat ini tidak melaporkan dukungan USB host (OTG), jadi mode host fastboot tidak bisa dipakai.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            return@Column
        }

        // ---------- Koneksi ----------
        MoraCard {
            Text("Perangkat target", fontWeight = FontWeight.Bold)
            val c = fb
            StatusChip(
                text = if (c != null) "Terhubung" else "Belum terhubung",
                container = if (c != null) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                content = if (c != null) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer
            )
            if (c != null) {
                InfoList(
                    listOf(
                        "Nama" to (c.device.productName ?: c.device.deviceName),
                        "VID:PID" to "%04x:%04x".format(c.device.vendorId, c.device.productId)
                    )
                )
            } else {
                Text(
                    "Masukkan HP target ke mode fastboot (biasanya Power + Volume Bawah), sambungkan dengan kabel OTG, lalu pindai.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { scanAndConnect() }, enabled = !busy && fb == null) { Text("Pindai & sambungkan") }
                if (fb != null) {
                    OutlinedButton(onClick = {
                        fb?.close(); fb = null; vars = emptyMap(); status = "Koneksi ditutup."
                    }, enabled = !busy) { Text("Putuskan") }
                }
            }
        }

        if (fb != null) {
            // ---------- Info fastboot ----------
            MoraCard {
                Row(Modifier.fillMaxWidth()) {
                    Text("Info fastboot", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { refreshVars() }, enabled = !busy) { Text("Baca ulang") }
                }
                val keys = listOf("product", "version-bootloader", "version-baseband", "unlocked", "current-slot", "max-download-size", "battery-voltage", "serialno")
                val shown = keys.filter { vars.containsKey(it) }
                if (shown.isEmpty()) {
                    Text("Belum ada data — tekan Baca ulang.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    InfoList(shown.map { it to (vars[it] ?: "") })
                }
            }

            // ---------- Flash ----------
            MoraCard {
                Text("Flash image", fontWeight = FontWeight.Bold)
                Text(
                    "Image diunduh ke perangkat target lalu diflash ke partisi. Untuk partisi logis (system/vendor/product/super) target harus dalam mode fastbootd. Image lebih besar dari max-download-size butuh format sparse (belum didukung).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (imgName.isNotBlank()) {
                    Text("Berkas: $imgName", style = MaterialTheme.typography.labelMedium)
                }
                OutlinedTextField(
                    value = partition,
                    onValueChange = { partition = it },
                    label = { Text("Nama partisi") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                listOf("boot", "recovery", "vendor_boot", "dtbo", "init_boot", "vbmeta", "system", "vendor", "product", "super")
                    .chunked(4).forEach { rowParts ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            rowParts.forEach { p ->
                                FilterChip(selected = partition == p, onClick = { partition = p }, label = { Text(p) })
                            }
                        }
                    }
                if (progress >= 0) {
                    LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                    Text("Mengirim… $progress%", style = MaterialTheme.typography.labelSmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { imgPicker.launch(arrayOf("*/*")) }, enabled = !busy) { Text("Pilih .img") }
                    Button(onClick = { confirm = "flash" }, enabled = !busy && imgUri != null) { Text("Flash") }
                    OutlinedButton(onClick = { confirm = "boot" }, enabled = !busy && imgUri != null) { Text("Boot saja") }
                }
            }

            // ---------- Perintah ----------
            MoraCard {
                Text("Perintah", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { runCmd("reboot") }, enabled = !busy) { Text("Reboot") }
                    OutlinedButton(onClick = { runCmd("reboot-bootloader") }, enabled = !busy) { Text("Reboot bootloader") }
                    OutlinedButton(onClick = { runCmd("continue") }, enabled = !busy) { Text("Continue") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { confirm = "erase" }, enabled = !busy) { Text("Erase partisi") }
                    OutlinedButton(onClick = { confirm = "unlock" }, enabled = !busy) { Text("Unlock bootloader") }
                    OutlinedButton(onClick = { confirm = "lock" }, enabled = !busy) { Text("Lock bootloader") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = customCmd,
                        onValueChange = { customCmd = it },
                        label = { Text("Perintah fastboot manual") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = { if (customCmd.isNotBlank()) runCmd(customCmd.trim()) }, enabled = !busy && customCmd.isNotBlank()) { Text("Kirim") }
                }
            }
        }

        // ---------- Log ----------
        if (logs.isNotEmpty()) {
            MoraCard {
                Text("Log", fontWeight = FontWeight.Bold)
                Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                    logs.forEach { line ->
                        Text(line, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                    }
                }
                TextButton(onClick = { logs.clear() }) { Text("Bersihkan log") }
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
            "flash" -> "Flash \"${partition.trim()}\"?" to "Berkas \"$imgName\" akan diflash ke partisi ${partition.trim()} di HP target. Image yang salah bisa membuat HP target gagal boot."
            "boot" -> "Boot dari image?" to "HP target akan boot sekali dari \"$imgName\" tanpa menulis partisi apa pun."
            "erase" -> "Erase \"${partition.trim()}\"?" to "Isi partisi ${partition.trim()} di HP target akan dihapus. Ini tidak bisa dibatalkan."
            "unlock" -> "Unlock bootloader?" to "Unlock bootloader MENGHAPUS SEMUA DATA di HP target dan mungkin membatalkan garansi. Lanjutkan hanya jika HP target memang mau dioprek."
            else -> "Lock bootloader?" to "Mengunci bootloader dengan firmware tidak resmi bisa membuat HP target tidak bisa boot (brick). Pastikan firmware target benar-benar resmi dan utuh."
        }
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    when (action) {
                        "flash" -> doFlash(false)
                        "boot" -> doFlash(true)
                        "erase" -> runCmd("erase:${partition.trim()}", 60000)
                        "unlock" -> runCmd("flashing unlock", 60000)
                        "lock" -> runCmd("flashing lock", 60000)
                    }
                }) { Text("Lanjutkan") }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text("Batal") } }
        )
    }
}
