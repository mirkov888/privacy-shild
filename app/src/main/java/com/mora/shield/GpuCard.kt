package com.mora.shield

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream
import kotlin.concurrent.thread

// =====================================================
// Akselerasi GPU untuk desktop Linux (chroot):
//  - virgl: server virgl_test_server (paket Termux
//    virglrenderer-bin + angle-android) di sisi Android,
//    tamu memakai Mesa virpipe lewat soket /tmp/.virgl_test.
//  - Turnip: driver Vulkan Freedreno (kgsl) langsung di
//    tamu untuk GPU Adreno 6xx/7xx (distro glibc saja).
// =====================================================

private const val VIRGL_BASE = "/data/local/mora-virgl"
private const val TERMUX_USR = "/data/data/com.termux/files/usr"
private const val VIRGL_BIN_URL =
    "https://mirrors.hit.edu.cn/termux/apt/termux-main/pool/main/v/virglrenderer-bin/virglrenderer-bin_1.3.0-3_aarch64.deb"
private const val ANGLE_URL =
    "https://mirrors.hit.edu.cn/termux/apt/termux-main/pool/main/a/angle-android/angle-android_2.1.24923-f09a19ce-2_aarch64.deb"
private const val TURNIP_URL =
    "https://github.com/MatrixhKa/mesa-turnip/releases/download/24.1.0/mesa-turnip-kgsl-24.1.0-devel.zip"

private fun gpuFindTar(): String {
    val script = """
        if [ -x /data/adb/magisk/busybox ]; then echo "/data/adb/magisk/busybox tar";
        elif command -v busybox >/dev/null 2>&1; then echo "busybox tar";
        else echo "tar"; fi
    """.trimIndent()
    return Root.sh(script).out.trim().lines().lastOrNull()?.trim().orEmpty().ifBlank { "tar" }
}

private fun gpuFindXz(): String {
    val script = """
        if command -v xz >/dev/null 2>&1; then echo "xz";
        elif [ -x /data/adb/magisk/busybox ] && /data/adb/magisk/busybox --list 2>/dev/null | grep -qx xz; then echo "/data/adb/magisk/busybox xz";
        elif command -v busybox >/dev/null 2>&1 && busybox --list 2>/dev/null | grep -qx xz; then echo "busybox xz";
        else echo ""; fi
    """.trimIndent()
    return Root.sh(script).out.trim().lines().lastOrNull()?.trim().orEmpty()
}

private fun downloadTo(url: String, dest: File): Boolean {
    return try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 30000
        conn.readTimeout = 120000
        conn.setRequestProperty("User-Agent", "MoraShield/3.10")
        conn.instanceFollowRedirects = true
        conn.inputStream.use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        }
        dest.length() > 0
    } catch (_: Exception) {
        false
    }
}

/** Ambil anggota data.tar.* dari arsip .deb (format ar). */
private fun extractDebData(deb: File, out: File): Boolean {
    return try {
        val bytes = deb.readBytes()
        if (bytes.size < 8 || String(bytes, 0, 8) != "!<arch>\n") return false
        var offset = 8
        while (offset + 60 <= bytes.size) {
            val header = String(bytes, offset, 60)
            val name = header.substring(0, 16).trim()
            val size = header.substring(48, 58).trim().toIntOrNull() ?: return false
            val dataStart = offset + 60
            if (name.startsWith("data.tar")) {
                out.writeBytes(bytes.copyOfRange(dataStart, minOf(bytes.size, dataStart + size)))
                return out.length() > 0
            }
            offset = dataStart + size + (size % 2)
        }
        false
    } catch (_: Exception) {
        false
    }
}

/** Keadaan kartu GPU yang bertahan selama aplikasi hidup. */
private object GpuHolder {
    val installed = mutableStateOf(false)
    val running = mutableStateOf(false)
    val turnipInstalled = mutableStateOf(false)
    val busy = mutableStateOf(false)
    val status = mutableStateOf("")
}

@Composable
fun GpuAccelCard(selId: String, runShell: (String, String) -> Unit, shellBusy: Boolean) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("mora_gpu", Context.MODE_PRIVATE) }
    var installed by GpuHolder.installed
    var running by GpuHolder.running
    var turnipInstalled by GpuHolder.turnipInstalled
    var gpuDesktop by remember(selId) { mutableStateOf(prefs.getBoolean("desktop_$selId", false)) }
    var busy by GpuHolder.busy
    var status by GpuHolder.status

    fun refresh() {
        thread {
            val r = Root.sh(
                "test -x $VIRGL_BASE/data/data/com.termux/files/usr/libexec/virglrenderer/virgl_test_server && echo INSTALLED; " +
                    "pgrep -f virgl_test_server >/dev/null && echo RUNNING; " +
                    "test -f /data/local/mora-linux/$selId/usr/lib/libvulkan_freedreno.so && echo TURNIP; echo DONE"
            )
            installed = r.out.contains("INSTALLED")
            running = r.out.contains("RUNNING")
            turnipInstalled = r.out.contains("TURNIP")
        }
    }

    LaunchedEffect(selId) { refresh() }

    fun setupVirgl() {
        if (busy) return
        busy = true
        status = "Mengunduh paket virgl (±4 MB)…"
        thread {
            val cache = context.cacheDir
            val binDeb = File(cache, "virglrenderer-bin.deb")
            val angleDeb = File(cache, "angle-android.deb")
            if (!downloadTo(VIRGL_BIN_URL, binDeb) || !downloadTo(ANGLE_URL, angleDeb)) {
                status = "Unduhan gagal — periksa koneksi lalu coba lagi."
                busy = false
                return@thread
            }
            val binTar = File(cache, "virgl-data.tar.xz")
            val angleTar = File(cache, "angle-data.tar.xz")
            if (!extractDebData(binDeb, binTar) || !extractDebData(angleDeb, angleTar)) {
                status = "Gagal membuka paket .deb."
                busy = false
                return@thread
            }
            val tar = gpuFindTar()
            val xz = gpuFindXz()
            if (xz.isBlank()) {
                status = "xz/busybox tidak ditemukan di perangkat — tidak bisa mengekstrak paket."
                busy = false
                return@thread
            }
            val script = """
                mkdir -p $VIRGL_BASE
                $xz -dc ${binTar.absolutePath} | $tar -xf - -C $VIRGL_BASE
                $xz -dc ${angleTar.absolutePath} | $tar -xf - -C $VIRGL_BASE
                chmod 755 $VIRGL_BASE/data/data/com.termux/files/usr/libexec/virglrenderer/virgl_test_server
                test -x $VIRGL_BASE/data/data/com.termux/files/usr/libexec/virglrenderer/virgl_test_server && echo SETUP_OK
            """.trimIndent()
            val r = Root.sh(script)
            status = if (r.out.contains("SETUP_OK")) {
                "virgl siap. Jalankan server, lalu nyalakan desktop."
            } else {
                "Ekstrak gagal: ${r.out.take(200)}"
            }
            busy = false
            refresh()
        }
    }

    fun startServer() {
        if (busy) return
        busy = true
        status = "Menjalankan server virgl…"
        thread {
            val script = """
                mkdir -p /data/local/mora-linux/$selId/tmp
                if [ ! -x $TERMUX_USR/libexec/virglrenderer/virgl_test_server ]; then
                  mkdir -p $TERMUX_USR
                  grep -q ' $TERMUX_USR ' /proc/mounts || mount -o bind $VIRGL_BASE/data/data/com.termux/files/usr $TERMUX_USR
                fi
                pkill -f virgl_test_server 2>/dev/null; sleep 1
                rm -f /data/local/mora-linux/$selId/tmp/.virgl_test
                LD_LIBRARY_PATH=$TERMUX_USR/lib:$TERMUX_USR/libexec/virglrenderer nohup $TERMUX_USR/libexec/virglrenderer/virgl_test_server --socket-path /data/local/mora-linux/$selId/tmp/.virgl_test > $VIRGL_BASE/server.log 2>&1 &
                sleep 2
                ls /data/local/mora-linux/$selId/tmp/.virgl_test >/dev/null 2>&1 && echo SERVER_OK || (echo SERVER_FAIL; tail -5 $VIRGL_BASE/server.log)
            """.trimIndent()
            val r = Root.sh(script)
            status = if (r.out.contains("SERVER_OK")) {
                "Server virgl jalan — soket siap di /tmp/.virgl_test (tamu)."
            } else {
                "Server gagal jalan: ${r.out.take(250)}"
            }
            busy = false
            refresh()
        }
    }

    fun stopServer() {
        thread {
            Root.sh(
                "pkill -f virgl_test_server 2>/dev/null; " +
                    "grep -q ' $TERMUX_USR ' /proc/mounts && umount $TERMUX_USR 2>/dev/null; echo STOPPED"
            )
            status = "Server virgl dihentikan."
            refresh()
        }
    }

    fun setGpuDesktop(on: Boolean) {
        gpuDesktop = on
        prefs.edit().putBoolean("desktop_$selId", on).apply()
        thread {
            if (on) {
                Root.sh(
                    "printf 'export GALLIUM_DRIVER=virpipe\\nexport MESA_GL_VERSION_OVERRIDE=4.0\\n' " +
                        "> /data/local/mora-linux/$selId/root/.mora-gpu-env; echo OK"
                )
            } else {
                Root.sh("rm -f /data/local/mora-linux/$selId/root/.mora-gpu-env; echo OK")
            }
        }
    }

    fun installTurnip() {
        if (busy) return
        busy = true
        status = "Mengunduh Turnip (±2 MB)…"
        thread {
            val zip = File(context.cacheDir, "turnip.zip")
            if (!downloadTo(TURNIP_URL, zip)) {
                status = "Unduhan Turnip gagal — periksa koneksi."
                busy = false
                return@thread
            }
            val soFile = File(context.cacheDir, "libvulkan_freedreno.so")
            val jsonFile = File(context.cacheDir, "freedreno_icd.aarch64.json")
            try {
                ZipInputStream(zip.inputStream()).use { zis ->
                    var entry = zis.nextEntry
                    while (entry != null) {
                        when (entry.name) {
                            "libvulkan_freedreno.so" -> soFile.outputStream().use { zis.copyTo(it) }
                            "freedreno_icd.aarch64.json" -> jsonFile.outputStream().use { zis.copyTo(it) }
                        }
                        entry = zis.nextEntry
                    }
                }
            } catch (e: Exception) {
                status = "Gagal membuka zip Turnip: ${e.message}"
                busy = false
                return@thread
            }
            val r = Root.sh(
                "mkdir -p /data/local/mora-linux/$selId/usr/lib /data/local/mora-linux/$selId/usr/share/vulkan/icd.d && " +
                    "cp ${soFile.absolutePath} /data/local/mora-linux/$selId/usr/lib/libvulkan_freedreno.so && " +
                    "cp ${jsonFile.absolutePath} /data/local/mora-linux/$selId/usr/share/vulkan/icd.d/freedreno_icd.aarch64.json && echo TURNIP_OK"
            )
            status = if (r.out.contains("TURNIP_OK")) {
                "Turnip terpasang. Pasang dependensi Vulkan lewat tombol di bawah, lalu tes."
            } else {
                "Pemasangan Turnip gagal: ${r.out.take(200)}"
            }
            busy = false
            refresh()
        }
    }

    MoraCard {
        SectionHeader(
            "Akselerasi GPU (virgl / Turnip)",
            "OpenGL lewat virgl (server di Android) atau Vulkan langsung lewat Turnip — untuk desktop & game di chroot"
        )
        Text(
            when {
                running -> "Server virgl: berjalan"
                installed -> "Server virgl: terpasang, belum jalan"
                else -> "Server virgl: belum terpasang"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!installed) {
                Button(onClick = { setupVirgl() }, enabled = !busy) { Text("Siapkan virgl") }
            } else if (!running) {
                Button(onClick = { startServer() }, enabled = !busy) { Text("Jalankan server") }
            } else {
                OutlinedButton(onClick = { stopServer() }, enabled = !busy) { Text("Hentikan server") }
            }
            OutlinedButton(onClick = { refresh() }, enabled = !busy) { Text("Segarkan") }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Switch(checked = gpuDesktop, onCheckedChange = { setGpuDesktop(it) })
            Text(
                "Pakai GPU (virpipe) di sesi desktop VNC",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    runShell(
                        selId,
                        "command -v glxinfo >/dev/null 2>&1 || (apt-get update && apt-get install -y mesa-utils); " +
                            "DISPLAY=:1 GALLIUM_DRIVER=virpipe MESA_GL_VERSION_OVERRIDE=4.0 glxinfo -B 2>&1 | head -20"
                    )
                },
                enabled = !shellBusy
            ) { Text("Tes glxinfo") }
        }
        Text(
            "Turnip (Vulkan Freedreno, Adreno 6xx/7xx): " + if (turnipInstalled) "terpasang" else "belum terpasang",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!turnipInstalled) {
                Button(onClick = { installTurnip() }, enabled = !busy) { Text("Pasang Turnip") }
            }
            OutlinedButton(
                onClick = {
                    runShell(
                        selId,
                        "command -v vulkaninfo >/dev/null 2>&1 || (apt-get update && apt-get install -y libvulkan1 vulkan-tools); " +
                            "vulkaninfo --summary 2>&1 | head -30"
                    )
                },
                enabled = !shellBusy
            ) { Text("Tes vulkaninfo") }
        }
        if (status.isNotBlank()) {
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            "Catatan: virgl butuh server jalan sebelum desktop dinyalakan; tes glxinfo butuh desktop VNC aktif (DISPLAY :1). " +
                "Turnip hanya untuk distro glibc (Ubuntu/Debian/Kali) — bukan Alpine/Void. " +
                "Saat server jalan, folder Termux dipinjam sementara untuk pustaka ANGLE (Termux kembali normal setelah server dihentikan).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
