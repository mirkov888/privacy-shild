package com.mora.shield

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

// =====================================================
// Pengunduh (rute 42) — unduh video/audio dari
// YouTube, TikTok, Instagram, Facebook, YT Music, X,
// dan 1800+ situs lain lewat yt-dlp di chroot Linux.
// Hasil ke /sdcard/Download/MoraDownload.
// =====================================================

private const val DL_BASE = "/data/local/mora-linux"
private const val DL_OUT = "/sdcard/Download/MoraDownload"
private const val YTDLP_URL = "https://github.com/yt-dlp/yt-dlp/releases/latest/download/yt-dlp_linux_aarch64"

private val DL_MODES = listOf(
    "Terbaik" to "-f \"bv*+ba/b\"",
    "1080p" to "-f \"bv*[height<=1080]+ba/b[height<=1080]\"",
    "720p" to "-f \"bv*[height<=720]+ba/b[height<=720]\"",
    "480p" to "-f \"bv*[height<=480]+ba/b[height<=480]\"",
    "MP3" to "-x --audio-format mp3 --audio-quality 0",
    "Audio" to "-x --audio-format best"
)

private fun dlPmFor(id: String): String = when (id) {
    "alpine" -> "apk"
    "arch" -> "pacman"
    "fedora" -> "dnf"
    "void" -> "xbps"
    else -> "apt"
}

private fun dlInstallCmd(pm: String, pkgs: String): String = when (pm) {
    "apk" -> "apk add --no-cache $pkgs"
    "pacman" -> "pacman -Sy --noconfirm $pkgs"
    "dnf" -> "dnf install -y $pkgs"
    "xbps" -> "xbps-install -Sy $pkgs"
    else -> "apt-get -o DPkg::Lock::Timeout=180 update && apt-get -o DPkg::Lock::Timeout=180 install -y $pkgs"
}

private fun rootLongDl(script: String, timeoutSec: Long = 900): Pair<Int, String> {
    return try {
        val p = ProcessBuilder("su", "-c", script).redirectErrorStream(true).start()
        val out = StringBuilder()
        val t = thread { p.inputStream.bufferedReader().forEachLine { out.appendLine(it) } }
        val finished = p.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!finished) {
            p.destroy()
            t.join(1000)
            -1 to out.toString()
        } else {
            t.join(2000)
            p.exitValue() to out.toString()
        }
    } catch (e: Exception) {
        -1 to (e.message ?: "")
    }
}

private data class DlFile(val name: String, val sizeKb: Long)

/** Keadaan Pengunduh yang bertahan selama aplikasi hidup. */
private object DlHolder {
    val distros = mutableStateOf<List<String>>(emptyList())
    val selId = mutableStateOf("")
    val ready = mutableStateOf(false)
    val busy = mutableStateOf(false)
    val url = mutableStateOf("")
    val modeIdx = mutableStateOf(0)
    val playlist = mutableStateOf(false)
    val info = mutableStateOf("")
    val status = mutableStateOf("")
    val progress = mutableStateOf(-1f)
    val logLines = mutableStateListOf<String>()
    val files = mutableStateListOf<DlFile>()
    val dlProc = mutableStateOf<Process?>(null)
}

@Composable
fun DownloadScreen() {
    val clipboard = LocalClipboardManager.current
    var distros by DlHolder.distros
    var selId by DlHolder.selId
    var ready by DlHolder.ready
    var busy by DlHolder.busy
    var url by DlHolder.url
    var modeIdx by DlHolder.modeIdx
    var playlist by DlHolder.playlist
    var info by DlHolder.info
    var status by DlHolder.status
    var progress by DlHolder.progress
    val logLines = DlHolder.logLines
    val files = DlHolder.files
    var dlProc by DlHolder.dlProc

    fun chrootWrap(inner: String): String = Root.chrootCmd("$DL_BASE/$selId", inner)

    fun refreshFiles() {
        thread {
            val out = Root.sh(
                "mkdir -p $DL_OUT; for f in $DL_OUT/*; do [ -f \"\$f\" ] && echo \"\$(basename \"\$f\")|\$(stat -c %s \"\$f\")\"; done"
            ).out
            val list = out.lines().filter { it.contains("|") }.mapNotNull { line ->
                val p = line.split("|")
                if (p.size < 2) null else DlFile(p[0], (p[1].trim().toLongOrNull() ?: 0L) / 1024)
            }
            files.clear()
            files.addAll(list)
        }
    }

    fun checkReady() {
        if (selId.isBlank()) return
        thread {
            val out = Root.sh(chrootWrap("command -v yt-dlp >/dev/null 2>&1 && command -v ffmpeg >/dev/null 2>&1 && echo READY")).out
            ready = out.contains("READY")
        }
    }

    fun setup() {
        if (busy || selId.isBlank()) return
        busy = true
        status = "Memasang yt-dlp + ffmpeg…"
        thread {
            if (!ensureMountedTerm(selId)) {
                status = "Gagal mount chroot."
                busy = false
                return@thread
            }
            val pm = dlPmFor(selId)
            val installInner = if (pm == "apk") {
                // Biner yt-dlp resmi butuh glibc — di Alpine pakai paket apk (repo community).
                "grep -q community /etc/apk/repositories 2>/dev/null || echo \"https://dl-cdn.alpinelinux.org/alpine/v\$(cut -d. -f1,2 /etc/alpine-release)/community\" >> /etc/apk/repositories; " +
                    "apk add --no-cache yt-dlp ffmpeg; yt-dlp --version && echo SETUP_OK"
            } else {
                "command -v curl >/dev/null 2>&1 || ${dlInstallCmd(pm, "curl")}; " +
                    "curl -fsSL $YTDLP_URL -o /usr/local/bin/yt-dlp && chmod +x /usr/local/bin/yt-dlp; " +
                    "command -v ffmpeg >/dev/null 2>&1 || ${dlInstallCmd(pm, "ffmpeg")}; " +
                    "yt-dlp --version && echo SETUP_OK"
            }
            val (_, out) = rootLongDl(chrootWrap("export DEBIAN_FRONTEND=noninteractive; $installInner"))
            status = if (out.contains("SETUP_OK")) "yt-dlp siap dipakai." else "Pemasangan gagal: ${out.lines().lastOrNull { it.isNotBlank() } ?: ""}"
            busy = false
            checkReady()
        }
    }

    fun fetchInfo() {
        if (busy || url.isBlank() || selId.isBlank()) return
        busy = true
        info = "Mengambil info…"
        thread {
            val (_, out) = rootLongDl(chrootWrap("yt-dlp -j --no-playlist --skip-download ${Root.quote(url.trim())} 2>/dev/null"), 120)
            info = try {
                val jsonLine = out.lines().firstOrNull { it.trimStart().startsWith("{") } ?: ""
                val o = JSONObject(jsonLine)
                val dur = o.optLong("duration")
                val durText = if (dur > 0) " · ${dur / 60}:${"%02d".format(dur % 60)}" else ""
                "${o.optString("title")}\n${o.optString("uploader")}$durText · ${o.optString("extractor_key")}"
            } catch (_: Exception) {
                "Info tidak terbaca — URL mungkin butuh login/cookies atau tidak didukung."
            }
            busy = false
        }
    }

    fun startDownload() {
        if (busy || url.isBlank() || selId.isBlank()) return
        busy = true
        progress = 0f
        logLines.clear()
        status = "Mengunduh…"
        thread {
            if (!ensureMountedTerm(selId)) {
                status = "Gagal mount chroot."
                busy = false
                return@thread
            }
            val fmt = DL_MODES[modeIdx].second
            val pl = if (playlist) "--yes-playlist" else "--no-playlist"
            val inner = "mkdir -p $DL_OUT; yt-dlp --newline $pl $fmt --trim-filenames 100 " +
                "-o \"$DL_OUT/%(title)s.%(ext)s\" ${Root.quote(url.trim())}"
            try {
                val p = ProcessBuilder("su", "-c", chrootWrap(inner)).redirectErrorStream(true).start()
                dlProc = p
                val pctRegex = Regex("""\[download\]\s+(\d+(?:\.\d+)?)%""")
                p.inputStream.bufferedReader().forEachLine { line ->
                    pctRegex.find(line)?.let { m ->
                        progress = (m.groupValues[1].toFloatOrNull() ?: 0f) / 100f
                    }
                    if (line.isNotBlank()) {
                        logLines.add(line)
                        while (logLines.size > 30) logLines.removeAt(0)
                    }
                }
                val code = p.waitFor()
                status = if (code == 0) "Selesai — tersimpan di Download/MoraDownload." else "Unduhan berhenti (kode $code) — lihat log."
            } catch (e: Exception) {
                status = "Gagal: ${e.message}"
            }
            dlProc = null
            progress = -1f
            busy = false
            refreshFiles()
        }
    }

    LaunchedEffect(Unit) {
        thread {
            val res = Root.sh("ls $DL_BASE 2>/dev/null")
            val list = res.out.lines().map { it.trim() }.filter { it.isNotBlank() }
            distros = list
            if (selId.isBlank() && list.isNotEmpty()) selId = list.first()
        }
        refreshFiles()
    }

    LaunchedEffect(selId) { checkReady() }

    Column(
        Modifier.fillMaxSize().padding(12.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (distros.isEmpty()) {
            Text(
                "Belum ada distro terpasang — pasang dulu lewat menu Linux (chroot).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                distros.forEach { d -> FilterChip(selId == d, { selId = d }, { Text(d) }) }
            }
        }

        MoraCard {
            SectionHeader("Pengunduh media", "YouTube, TikTok, Instagram, Facebook, YT Music, X, Twitch, SoundCloud & 1800+ situs (yt-dlp)")
            if (!ready) {
                Text(
                    "yt-dlp/ffmpeg belum terpasang di $selId.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Button(onClick = { setup() }, enabled = !busy && selId.isNotBlank()) { Text("Pasang yt-dlp + ffmpeg") }
            }
            OutlinedTextField(
                url, { url = it },
                label = { Text("URL video / lagu / playlist") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    clipboard.getText()?.text?.let { url = it.trim() }
                }) { Text("Tempel dari clipboard") }
                OutlinedButton(onClick = { fetchInfo() }, enabled = !busy && ready && url.isNotBlank()) { Text("Cek info") }
            }
            if (info.isNotBlank()) {
                Text(info, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DL_MODES.forEachIndexed { i, (label, _) ->
                    FilterChip(modeIdx == i, { modeIdx = i }, { Text(label) })
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Switch(checked = playlist, onCheckedChange = { playlist = it })
                Text("Unduh seluruh playlist", style = MaterialTheme.typography.bodySmall)
            }
            if (progress >= 0f) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { startDownload() }, enabled = !busy && ready && url.isNotBlank()) { Text("Unduh") }
                if (busy && dlProc != null) {
                    OutlinedButton(onClick = { dlProc?.destroy() }) { Text("Batalkan") }
                }
            }
            if (status.isNotBlank()) {
                Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (logLines.isNotEmpty()) {
                Text(
                    logLines.joinToString("\n"),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())
                )
            }
            Text(
                "Hasil masuk ke Download/MoraDownload. Konten yang butuh login (sebagian IG/FB/YouTube) bisa gagal tanpa cookies. Tautan file langsung (mis. CDN Discord) juga bisa ditempel.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        MoraCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    SectionHeader("Hasil unduhan", "${files.size} berkas di Download/MoraDownload")
                }
                OutlinedButton(onClick = { refreshFiles() }) { Text("Segarkan") }
            }
            if (files.isEmpty()) {
                Text("Belum ada berkas.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            files.forEach { f ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(f.name, fontWeight = FontWeight.Normal)
                        Text(
                            if (f.sizeKb >= 1024) "%.1f MB".format(f.sizeKb / 1024f) else "${f.sizeKb} KB",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(onClick = {
                        thread {
                            Root.sh("rm -f ${Root.quote("$DL_OUT/${f.name}")}")
                            refreshFiles()
                        }
                    }) { Text("Hapus") }
                }
            }
        }
    }
}
