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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

// =====================================================
// Kali NetHunter (Generic) — rootfs Kali resmi arm64
// di chroot yang sama dengan layar Linux
// (/data/local/mora-linux/kali), jadi shell/SSH/VNC di
// layar Linux tetap nyambung dan tidak ada rootfs dobel.
// Rootfs diunduh saat install (tidak dibundel ke APK)
// dan diverifikasi SHA256 dari SHA256SUMS resmi Kali
// sebelum diekstrak. Bukan image perangkat lain:
// tidak ada kernel/boot image yang diflash dari sini.
// Tools untuk sistem milik sendiri / yang diizinkan.
// Atribusi Kali/NetHunter di NOTICE.md.
// =====================================================

private const val KALI_ROOT = "/data/local/mora-linux/kali"
private const val KALI_BASE_URL = "https://kali.download/nethunter-images/current/rootfs"

private data class KaliVariant(val id: String, val label: String, val file: String, val sizeLabel: String)

private val KALI_VARIANTS = listOf(
    KaliVariant("minimal", "Minimal", "kali-nethunter-rootfs-minimal-arm64.tar.xz", "±131 MB unduhan"),
    KaliVariant("full", "Full", "kali-nethunter-rootfs-full-arm64.tar.xz", "±1,6 GiB unduhan, sesudah ekstrak bisa 10-15 GB")
)

private data class KaliTool(val name: String, val pkg: String, val bin: String)

private val KALI_TOOLS = listOf(
    KaliTool("Nmap", "nmap", "nmap"),
    KaliTool("Metasploit", "metasploit-framework", "msfconsole"),
    KaliTool("Hydra", "hydra", "hydra"),
    KaliTool("SQLMap", "sqlmap", "sqlmap"),
    KaliTool("John", "john", "john"),
    KaliTool("tcpdump + tshark", "tcpdump tshark", "tshark"),
    KaliTool("Aircrack-ng", "aircrack-ng", "aircrack-ng")
)

private val KALI_PRESETS = listOf(
    "Versi Kali" to "cat /etc/os-release",
    "Alamat IP" to "ip -brief address 2>/dev/null || ifconfig",
    "Rute" to "ip route 2>/dev/null || route -n",
    "DNS" to "cat /etc/resolv.conf; getent hosts kali.org"
)

private fun rootLongKali(script: String, timeoutSec: Long = 900): Root.Result = try {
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

private fun kaliMountScript(): String = """
    mkdir -p $KALI_ROOT/proc $KALI_ROOT/sys $KALI_ROOT/dev $KALI_ROOT/dev/pts $KALI_ROOT/dev/shm $KALI_ROOT/sdcard
    grep -q ' $KALI_ROOT/proc ' /proc/mounts || mount -t proc proc $KALI_ROOT/proc 2>/dev/null
    grep -q ' $KALI_ROOT/sys ' /proc/mounts || mount -t sysfs sysfs $KALI_ROOT/sys 2>/dev/null
    grep -q ' $KALI_ROOT/dev ' /proc/mounts || mount -o bind /dev $KALI_ROOT/dev 2>/dev/null
    grep -q ' $KALI_ROOT/dev/pts ' /proc/mounts || mount -t devpts devpts $KALI_ROOT/dev/pts 2>/dev/null
    grep -q ' $KALI_ROOT/dev/shm ' /proc/mounts || mount -t tmpfs tmpfs $KALI_ROOT/dev/shm 2>/dev/null
    grep -q ' $KALI_ROOT/sdcard ' /proc/mounts || mount -o bind /sdcard $KALI_ROOT/sdcard 2>/dev/null
    printf 'nameserver 8.8.8.8\nnameserver 1.1.1.1\n' > $KALI_ROOT/etc/resolv.conf 2>/dev/null
    grep -q '^127.0.0.1' $KALI_ROOT/etc/hosts 2>/dev/null || echo '127.0.0.1 localhost' >> $KALI_ROOT/etc/hosts 2>/dev/null
    echo done
""".trimIndent()

private fun kaliUnmountScript(): String = """
    for m in $KALI_ROOT/sdcard $KALI_ROOT/dev/shm $KALI_ROOT/dev/pts $KALI_ROOT/dev $KALI_ROOT/sys $KALI_ROOT/proc; do
      umount ${'$'}m 2>/dev/null || umount -l ${'$'}m 2>/dev/null
    done
    echo done
""".trimIndent()

private fun kaliFindTar(): String {
    val script = """
        if [ -x /data/adb/magisk/busybox ]; then echo "/data/adb/magisk/busybox tar";
        elif [ -x /data/adb/ksu/bin/busybox ]; then echo "/data/adb/ksu/bin/busybox tar";
        elif command -v busybox >/dev/null 2>&1; then echo "busybox tar";
        else echo "tar"; fi
    """.trimIndent()
    return Root.sh(script).out.trim().lines().lastOrNull()?.trim().orEmpty().ifBlank { "tar" }
}

private fun kaliFindXz(): String {
    val script = """
        if command -v xz >/dev/null 2>&1; then echo "xz";
        elif [ -x /data/adb/magisk/busybox ] && /data/adb/magisk/busybox --list 2>/dev/null | grep -qx xz; then echo "/data/adb/magisk/busybox xz";
        elif [ -x /data/adb/ksu/bin/busybox ] && /data/adb/ksu/bin/busybox --list 2>/dev/null | grep -qx xz; then echo "/data/adb/ksu/bin/busybox xz";
        elif command -v busybox >/dev/null 2>&1 && busybox --list 2>/dev/null | grep -qx xz; then echo "busybox xz";
        else echo ""; fi
    """.trimIndent()
    return Root.sh(script).out.trim().lines().lastOrNull()?.trim().orEmpty()
}

private fun kaliDownload(url: String, dest: File, progress: (Int) -> Unit): Boolean {
    var current = url
    var attempts = 0
    while (attempts < 6) {
        attempts++
        val conn = URL(current).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = false
        conn.setRequestProperty("User-Agent", "MoraShield/1.0")
        conn.connectTimeout = 30000
        conn.readTimeout = 120000
        val code = conn.responseCode
        if (code in 301..308) {
            val loc = conn.getHeaderField("Location") ?: return false
            current = URL(URL(current), loc).toString()
            conn.disconnect()
            continue
        }
        if (code != 200) {
            conn.disconnect()
            return false
        }
        val total = conn.contentLengthLong
        var done = 0L
        conn.inputStream.use { input ->
            FileOutputStream(dest).use { out ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (total > 0) progress((done * 100 / total).toInt())
                }
            }
        }
        conn.disconnect()
        return true
    }
    return false
}

/** SHA256 resmi dari SHA256SUMS Kali; null kalau tidak bisa diambil/ditemukan. */
private fun kaliExpectedSha256(fileName: String): String? = try {
    val conn = URL("$KALI_BASE_URL/SHA256SUMS").openConnection() as HttpURLConnection
    conn.setRequestProperty("User-Agent", "MoraShield/1.0")
    conn.connectTimeout = 30000
    conn.readTimeout = 60000
    if (conn.responseCode != 200) {
        conn.disconnect()
        null
    } else {
        val text = conn.inputStream.bufferedReader().readText()
        conn.disconnect()
        text.lines().map { it.trim() }
            .firstOrNull { it.endsWith(fileName) }
            ?.split(Regex("\\s+"))?.firstOrNull()?.lowercase()
    }
} catch (_: Exception) {
    null
}

private fun kaliSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    FileInputStream(file).use { input ->
        val buf = ByteArray(1 shl 16)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            digest.update(buf, 0, n)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** Keadaan layar Kali yang bertahan selama aplikasi hidup (install lama). */
private object KaliHolder {
    val busy = mutableStateOf(false)
    val status = mutableStateOf<String?>(null)
    val progress = mutableStateOf(-1)
    val installed = mutableStateOf<Boolean?>(null)
    val sizeMb = mutableStateOf<Long?>(null)
    val mounted = mutableStateOf(false)
    val udc = mutableStateOf("")
    val tools = mutableStateOf<Map<String, Boolean>>(emptyMap())
    val outputTitle = mutableStateOf("")
    val output = mutableStateOf("")
}

private fun kaliRefreshStatus() {
    val script = """
        if [ -f $KALI_ROOT/etc/os-release ] && [ -e $KALI_ROOT/bin/sh ]; then echo INSTALLED=1; else echo INSTALLED=0; fi
        echo SIZE_MB=${'$'}(du -sm $KALI_ROOT 2>/dev/null | cut -f1)
        if grep -q ' $KALI_ROOT/proc ' /proc/mounts; then echo MOUNTED=1; else echo MOUNTED=0; fi
        echo UDC=${'$'}(ls /sys/class/udc 2>/dev/null | tr '\n' ' ')
    """.trimIndent()
    val r = rootLongKali(script, 180)
    var installed = false
    r.out.lines().forEach { line ->
        val p = line.trim().split("=", limit = 2)
        if (p.size == 2) {
            when (p[0]) {
                "INSTALLED" -> { installed = p[1] == "1"; KaliHolder.installed.value = installed }
                "SIZE_MB" -> KaliHolder.sizeMb.value = p[1].trim().toLongOrNull()
                "MOUNTED" -> KaliHolder.mounted.value = p[1] == "1"
                "UDC" -> KaliHolder.udc.value = p[1].trim()
            }
        }
    }
    if (installed) {
        val check = KALI_TOOLS.joinToString("; ") { t ->
            "if command -v ${t.bin} >/dev/null 2>&1; then echo TOOL_${t.bin}=1; else echo TOOL_${t.bin}=0; fi"
        }
        val tr = rootLongKali(Root.chrootCmd(KALI_ROOT, check), 120)
        val map = mutableMapOf<String, Boolean>()
        tr.out.lines().forEach { line ->
            val p = line.trim().split("=", limit = 2)
            if (p.size == 2 && p[0].startsWith("TOOL_")) {
                map[p[0].removePrefix("TOOL_")] = p[1] == "1"
            }
        }
        KaliHolder.tools.value = map
    } else {
        KaliHolder.tools.value = emptyMap()
    }
}

@Composable
fun KaliScreen() {
    val context = LocalContext.current
    var busy by KaliHolder.busy
    var status by KaliHolder.status
    var progress by KaliHolder.progress
    val installed by KaliHolder.installed
    val sizeMb by KaliHolder.sizeMb
    val mounted by KaliHolder.mounted
    val udc by KaliHolder.udc
    val tools by KaliHolder.tools
    var outputTitle by KaliHolder.outputTitle
    var output by KaliHolder.output
    var perintah by remember { mutableStateOf("") }
    var konfirmasiInstall by remember { mutableStateOf<KaliVariant?>(null) }
    var konfirmasiPerintah by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        if (!busy) thread { kaliRefreshStatus() }
    }

    fun jalankan(nama: String, inner: String, timeoutSec: Long = 600) {
        if (busy) return
        busy = true
        outputTitle = nama
        thread {
            try {
                rootLongKali(kaliMountScript(), 120)
                val r = rootLongKali(Root.chrootCmd(KALI_ROOT, inner), timeoutSec)
                output = "[exit ${r.code}]\n" + r.out.ifBlank { "(tidak ada keluaran)" }
            } catch (e: Exception) {
                output = "Gagal: ${e.message}"
            }
            busy = false
            kaliRefreshStatus()
        }
    }

    fun pasangTool(tool: KaliTool) {
        jalankan(
            "Pasang ${tool.name}",
            "apt-get -o DPkg::Lock::Timeout=180 update && " +
                "DEBIAN_FRONTEND=noninteractive apt-get -o DPkg::Lock::Timeout=180 install -y ${tool.pkg} && " +
                "echo PASANG_OK && command -v ${tool.bin}",
            1800
        )
    }

    fun installRootfs(variant: KaliVariant) {
        if (busy) return
        busy = true
        progress = 0
        status = "Mengunduh Kali ${variant.label} (${variant.sizeLabel})…"
        thread {
            val dir = context.getExternalFilesDir(null) ?: context.filesDir
            val dl = File(dir, variant.file)
            val tarFile = File(dir, "mora_kali_rootfs.tar")
            try {
                if (!kaliDownload("$KALI_BASE_URL/${variant.file}", dl) { p -> progress = p }) {
                    status = "Unduhan Kali ${variant.label} gagal."
                    busy = false; progress = -1
                    return@thread
                }
                progress = -1
                status = "Memverifikasi SHA256 resmi…"
                val expected = kaliExpectedSha256(variant.file)
                if (expected == null) {
                    status = "SHA256SUMS resmi tidak bisa diambil, install dibatalkan."
                    dl.delete()
                    busy = false
                    return@thread
                }
                val actual = kaliSha256(dl)
                if (actual != expected) {
                    status = "SHA256 tidak cocok, berkas dibuang. Coba unduh lagi."
                    dl.delete()
                    busy = false
                    return@thread
                }
                val xzBin = kaliFindXz()
                if (xzBin.isBlank()) {
                    status = "Alat xz tidak ditemukan di perangkat (butuh busybox dengan xz)."
                    busy = false
                    return@thread
                }
                status = "SHA256 cocok. Mengekstrak Kali ${variant.label}… (jangan tutup aplikasi)"
                val dr = rootLongKali(
                    "$xzBin -dc " + Root.quote(dl.absolutePath) + " > " + Root.quote(tarFile.absolutePath),
                    1800
                )
                if (!dr.ok) {
                    status = "Dekompresi xz gagal (kode ${dr.code})."
                    busy = false
                    return@thread
                }
                val tarCmd = kaliFindTar()
                val extractScript = """
                    ${kaliUnmountScript()}
                    rm -rf $KALI_ROOT
                    mkdir -p $KALI_ROOT
                    $tarCmd -xf ${Root.quote(tarFile.absolutePath)} -C $KALI_ROOT || exit 1
                    if [ ! -d $KALI_ROOT/bin ] && [ ! -d $KALI_ROOT/usr ]; then
                      D=${'$'}(ls $KALI_ROOT | head -n1)
                      if [ -n "${'$'}D" ] && [ -d "$KALI_ROOT/${'$'}D" ]; then
                        mv $KALI_ROOT/${'$'}D/* $KALI_ROOT/ 2>/dev/null
                        mv $KALI_ROOT/${'$'}D/.[!.]* $KALI_ROOT/ 2>/dev/null
                        rmdir $KALI_ROOT/${'$'}D 2>/dev/null
                      fi
                    fi
                    printf '%s' ${Root.quote("Kali NetHunter (${variant.id})")} > $KALI_ROOT/.mora-distro-name
                    mkdir -p $KALI_ROOT/sdcard $KALI_ROOT/dev/shm
                    printf 'nameserver 8.8.8.8\nnameserver 1.1.1.1\n' > $KALI_ROOT/etc/resolv.conf 2>/dev/null
                    echo OK
                """.trimIndent()
                val res = rootLongKali(extractScript, 1800)
                status = if (res.ok && res.out.contains("OK")) {
                    "Kali ${variant.label} terpasang di $KALI_ROOT. Pasang tools di bawah, atau buka shell dari layar Linux."
                } else {
                    "Ekstrak Kali gagal (kode ${res.code}). ${res.out.take(300)}"
                }
                dl.delete(); tarFile.delete()
            } catch (e: Exception) {
                status = "Pasang gagal: ${e.message}"
            }
            busy = false
            progress = -1
            kaliRefreshStatus()
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageIntro(
            "Kali NetHunter",
            "Rootfs Kali resmi (Generic arm64) di chroot root yang sama dengan layar Linux. " +
                "Untuk sistem milik sendiri atau yang kamu punya izin mengujinya."
        )
        if (busy) {
            if (progress in 0..100) {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                Text("Mengunduh… $progress%", style = MaterialTheme.typography.bodySmall)
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        status?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium)
        }

        MoraCard {
            Text("Status nyata", fontWeight = FontWeight.Bold)
            Text(
                when (installed) {
                    null -> "Memeriksa rootfs…"
                    true -> "Rootfs terpasang" + (sizeMb?.let { " (±$it MB)" } ?: "") +
                        if (mounted) ", mounted." else ", belum mounted."
                    false -> "Rootfs belum terpasang."
                },
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                "Lokasi: $KALI_ROOT",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontFamily = FontFamily.Monospace
            )
            Text(
                if (udc.isBlank()) "USB gadget (UDC): tidak terdeteksi, HID/BadUSB belum bisa dijanjikan."
                else "USB gadget (UDC): $udc",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(onClick = { if (!busy) thread { kaliRefreshStatus() } }, enabled = !busy) {
                Text("Periksa ulang")
            }
        }

        MoraCard {
            Text("Install rootfs resmi", fontWeight = FontWeight.Bold)
            Text(
                "Diunduh dari kali.download saat install, diverifikasi SHA256 resmi sebelum ekstrak. " +
                    "Minimal cukup untuk tools CLI; Full sudah berisi banyak tools tapi besar. " +
                    "Install ulang menghapus rootfs Kali lama di lokasi yang sama.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KALI_VARIANTS.forEach { variant ->
                    Button(onClick = { konfirmasiInstall = variant }, enabled = !busy) {
                        Text("${variant.label} (${variant.sizeLabel.substringBefore(",")})")
                    }
                }
            }
        }

        MoraCard {
            Text("Tools (apt di dalam chroot)", fontWeight = FontWeight.Bold)
            if (installed != true) {
                Text(
                    "Pasang rootfs dulu, status tools dibaca nyata dari dalam chroot.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                KALI_TOOLS.forEach { tool ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "${tool.name}: " + when (tools[tool.bin]) {
                                true -> "terpasang"
                                false -> "belum"
                                null -> "memeriksa…"
                            },
                            style = MaterialTheme.typography.bodyMedium
                        )
                        if (tools[tool.bin] != true) {
                            TextButton(onClick = { pasangTool(tool) }, enabled = !busy) {
                                Text("Pasang")
                            }
                        }
                    }
                }
                Text(
                    "Metasploit unduhannya besar dan lama. Aircrack-ng terpasang bukan berarti " +
                        "WiFi internal bisa monitor/injection.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        MoraCard {
            Text("Preset cepat", fontWeight = FontWeight.Bold)
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                KALI_PRESETS.forEach { (nama, cmd) ->
                    FilterChip(
                        selected = outputTitle == nama,
                        onClick = { if (installed == true) jalankan(nama, cmd, 120) },
                        enabled = !busy && installed == true,
                        label = { Text(nama) }
                    )
                }
            }
        }

        MoraCard {
            Text("Perintah manual (di dalam Kali)", fontWeight = FontWeight.Bold)
            OutlinedTextField(
                value = perintah,
                onValueChange = { perintah = it },
                label = { Text("Perintah shell Kali") },
                placeholder = { Text("mis. nmap -sn 192.168.1.0/24") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = false
            )
            Button(
                onClick = { if (perintah.isNotBlank()) konfirmasiPerintah = perintah },
                enabled = !busy && installed == true && perintah.isNotBlank()
            ) { Text("Jalankan…") }
            Text(
                "Berjalan sebagai root di chroot Kali. Periksa dulu sebelum menjalankan.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (output.isNotBlank()) {
            MoraCard {
                Text("Keluaran: $outputTitle", fontWeight = FontWeight.Bold)
                SelectionContainer {
                    Text(
                        output,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }
        }

        MoraCard {
            Text("Batas jujur & atribusi", fontWeight = FontWeight.Bold)
            Text(
                "Tools jaringan/web jalan native di chroot root. WiFi monitor/injection tetap butuh " +
                    "adapter USB eksternal dan driver kernel yang belum tentu ada di Mora Kernel. " +
                    "HID/BadUSB tergantung gadget configfs/UDC di atas. Kali Linux dan NetHunter " +
                    "adalah merek/proyek OffSec/Kali; rootfs resmi diunduh dari kali.download, " +
                    "Mora Shield tidak membundel atau mengubahnya. Lihat NOTICE.md.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    konfirmasiInstall?.let { variant ->
        AlertDialog(
            onDismissRequest = { konfirmasiInstall = null },
            title = { Text("Install Kali ${variant.label}?") },
            text = {
                Text(
                    "Unduhan ${variant.sizeLabel} dari kali.download, verifikasi SHA256 resmi, " +
                        "lalu ekstrak ke $KALI_ROOT. Rootfs Kali lama di lokasi itu dihapus. " +
                        "Pastikan ruang kosong cukup dan jangan tutup aplikasi selama proses."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    konfirmasiInstall = null
                    installRootfs(variant)
                }) { Text("Install") }
            },
            dismissButton = {
                TextButton(onClick = { konfirmasiInstall = null }) { Text("Batal") }
            }
        )
    }

    konfirmasiPerintah?.let { cmd ->
        AlertDialog(
            onDismissRequest = { konfirmasiPerintah = null },
            title = { Text("Jalankan di Kali sebagai root?") },
            text = { Text(cmd, fontFamily = FontFamily.Monospace) },
            confirmButton = {
                TextButton(onClick = {
                    konfirmasiPerintah = null
                    jalankan("Manual", cmd)
                }) { Text("Jalankan") }
            },
            dismissButton = {
                TextButton(onClick = { konfirmasiPerintah = null }) { Text("Batal") }
            }
        )
    }
}
