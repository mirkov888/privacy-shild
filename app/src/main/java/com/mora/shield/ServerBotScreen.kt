package com.mora.shield

import android.content.Intent
import android.net.Uri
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

// =====================================================
// Server & Bot (rute 41) — manajer proses di chroot
// Linux: self-hosting (File Browser, Syncthing, HTTP
// server, Cloudflare Tunnel) + bot (Telegram dll.)
// dengan pidfile, log, dan autostart saat boot.
// =====================================================

private const val SB_BASE = "/data/local/mora-linux"
private const val FILEBROWSER_URL =
    "https://github.com/filebrowser/filebrowser/releases/latest/download/linux-arm64-filebrowser.tar.gz"
private const val CLOUDFLARED_URL =
    "https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-arm64"

private data class ManagedProc(
    val name: String,
    val cmd: String,
    val cwd: String,
    val env: String, // "KEY=val" per baris
    val autostart: Boolean,
    val port: Int
)

private fun sbPmFor(id: String): String = when (id) {
    "alpine" -> "apk"
    "arch" -> "pacman"
    "fedora" -> "dnf"
    "void" -> "xbps"
    else -> "apt"
}

private fun sbInstallCmd(pm: String, pkgs: String): String = when (pm) {
    "apk" -> "apk add --no-cache $pkgs"
    "pacman" -> "pacman -Sy --noconfirm $pkgs"
    "dnf" -> "dnf install -y $pkgs"
    "xbps" -> "xbps-install -Sy $pkgs"
    else -> "apt-get -o DPkg::Lock::Timeout=180 update && apt-get -o DPkg::Lock::Timeout=180 install -y $pkgs"
}

private fun sbEnsureCommunityRepo(pm: String): String =
    if (pm == "apk") {
        "grep -q community /etc/apk/repositories 2>/dev/null || echo \"https://dl-cdn.alpinelinux.org/alpine/v\$(cut -d. -f1,2 /etc/alpine-release)/community\" >> /etc/apk/repositories; "
    } else ""

private fun rootLongSb(script: String, timeoutSec: Long = 600): Pair<Int, String> {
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

private fun envPrefix(env: String): String =
    env.lines().map { it.trim() }.filter { it.contains("=") }
        .joinToString(" ") { Root.quote(it) }.let { if (it.isBlank()) "" else "$it " }

private val TELEGRAM_BOT_PY = """
import json, os, time, urllib.request

TOKEN = os.environ.get("BOT_TOKEN", "")
API = "https://api.telegram.org/bot" + TOKEN

def call(method, **params):
    data = json.dumps(params).encode()
    req = urllib.request.Request(API + "/" + method, data=data, headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=35) as r:
        return json.loads(r.read())

def main():
    print("Bot jalan...", flush=True)
    offset = 0
    while True:
        try:
            resp = call("getUpdates", offset=offset, timeout=30)
            for upd in resp.get("result", []):
                offset = upd["update_id"] + 1
                msg = upd.get("message") or {}
                chat = (msg.get("chat") or {}).get("id")
                text = msg.get("text", "")
                if not chat:
                    continue
                if text.startswith("/start"):
                    reply = "Halo! Bot Mora Shield siap. Kirim /ping atau pesan apa pun."
                elif text.startswith("/ping"):
                    reply = "pong"
                else:
                    reply = "Kamu bilang: " + text
                call("sendMessage", chat_id=chat, text=reply)
        except Exception as e:
            print("Error:", e, flush=True)
            time.sleep(5)

if __name__ == "__main__":
    main()
""".trimIndent()

/** Keadaan Server & Bot yang bertahan selama aplikasi hidup. */
private object SbHolder {
    val distros = mutableStateOf<List<String>>(emptyList())
    val selId = mutableStateOf("")
    val procs = mutableStateListOf<ManagedProc>()
    val runningNames = mutableStateOf<Set<String>>(emptySet())
    val busy = mutableStateOf(false)
    val status = mutableStateOf("")
    val tunnelUrl = mutableStateOf("")
    val customName = mutableStateOf("")
    val customCmd = mutableStateOf("")
    val customCwd = mutableStateOf("/root")
    val customEnv = mutableStateOf("")
    val customPort = mutableStateOf("")
    val tunnelPort = mutableStateOf("8080")
    val botName = mutableStateOf("bot-telegram")
}

@Composable
fun ServerBotScreen() {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val prefs = remember { context.getSharedPreferences("mora_procs", android.content.Context.MODE_PRIVATE) }

    var distros by SbHolder.distros
    var selId by SbHolder.selId
    val procs = SbHolder.procs
    var runningNames by SbHolder.runningNames
    var busy by SbHolder.busy
    var status by SbHolder.status
    var logTarget by remember { mutableStateOf<ManagedProc?>(null) }
    var logText by remember { mutableStateOf("") }
    var tunnelUrl by SbHolder.tunnelUrl

    // Dialog tambah kustom / preset
    var showCustom by remember { mutableStateOf(false) }
    var customName by SbHolder.customName
    var customCmd by SbHolder.customCmd
    var customCwd by SbHolder.customCwd
    var customEnv by SbHolder.customEnv
    var customPort by SbHolder.customPort
    var showTunnel by remember { mutableStateOf(false) }
    var tunnelPort by SbHolder.tunnelPort
    var showBot by remember { mutableStateOf(false) }
    var botName by SbHolder.botName
    var botToken by remember { mutableStateOf("") }

    fun loadProcs() {
        procs.clear()
        val raw = prefs.getString("procs_$selId", null) ?: return
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                procs.add(
                    ManagedProc(
                        o.optString("name"), o.optString("cmd"), o.optString("cwd", "/root"),
                        o.optString("env"), o.optBoolean("autostart"), o.optInt("port")
                    )
                )
            }
        } catch (_: Exception) {
        }
    }

    fun chrootWrap(inner: String): String = Root.chrootCmd("$SB_BASE/$selId", inner)

    fun startInner(p: ManagedProc): String =
        "mkdir -p /root/.mora-procs; cd ${Root.quote(p.cwd)} 2>/dev/null; " +
            "${envPrefix(p.env)}nohup ${p.cmd} > /root/.mora-procs/${p.name}.log 2>&1 & " +
            "echo \$! > /root/.mora-procs/${p.name}.pid; echo STARTED_${p.name}"

    fun refreshStatus() {
        if (selId.isBlank() || procs.isEmpty()) {
            runningNames = emptySet()
            return
        }
        thread {
            val checks = procs.joinToString("; ") { p ->
                "if [ -f /root/.mora-procs/${p.name}.pid ] && kill -0 \$(cat /root/.mora-procs/${p.name}.pid) 2>/dev/null; then echo RUN_${p.name}; fi"
            }
            val out = Root.sh(chrootWrap(checks)).out
            runningNames = procs.filter { out.contains("RUN_${it.name}") }.map { it.name }.toSet()
        }
    }

    fun writeAutostartScript() {
        if (selId.isBlank()) return
        thread {
            val autos = procs.filter { it.autostart }
            if (autos.isEmpty()) {
                Root.sh("rm -f /data/adb/service.d/mora-procs-$selId.sh; echo REMOVED")
                return@thread
            }
            val r = "$SB_BASE/$selId"
            val sb = StringBuilder()
            sb.append("#!/system/bin/sh\n")
            sb.append("sleep 20\n")
            sb.append("R=$r\n")
            sb.append("mkdir -p \$R/proc \$R/sys \$R/dev \$R/dev/pts \$R/dev/shm \$R/sdcard\n")
            sb.append("mount -t proc proc \$R/proc 2>/dev/null\n")
            sb.append("mount -t sysfs sysfs \$R/sys 2>/dev/null\n")
            sb.append("mount -o bind /dev \$R/dev 2>/dev/null\n")
            sb.append("mount -t devpts devpts \$R/dev/pts 2>/dev/null\n")
            sb.append("mount -t tmpfs tmpfs \$R/dev/shm 2>/dev/null\n")
            sb.append("mount -o bind /sdcard \$R/sdcard 2>/dev/null\n")
            autos.forEach { p ->
                sb.append("chroot \$R /bin/sh -c ").append(
                    Root.quote(
                        "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin; export TMPDIR=/tmp; export HOME=/root; " + startInner(p)
                    )
                ).append("\n")
            }
            val tmp = File(context.cacheDir, "mora-procs-$selId.sh")
            tmp.writeText(sb.toString())
            Root.sh("mkdir -p /data/adb/service.d; cp ${tmp.absolutePath} /data/adb/service.d/mora-procs-$selId.sh; chmod 755 /data/adb/service.d/mora-procs-$selId.sh; echo OK")
        }
    }

    fun saveProcs() {
        val arr = JSONArray()
        procs.forEach { p ->
            arr.put(JSONObject().apply {
                put("name", p.name); put("cmd", p.cmd); put("cwd", p.cwd)
                put("env", p.env); put("autostart", p.autostart); put("port", p.port)
            })
        }
        prefs.edit().putString("procs_$selId", arr.toString()).apply()
        writeAutostartScript()
    }

    fun startProc(p: ManagedProc) {
        if (busy) return
        busy = true
        status = "Menjalankan ${p.name}…"
        thread {
            if (!ensureMountedTerm(selId)) {
                status = "Gagal mount chroot."
                busy = false
                return@thread
            }
            val out = Root.sh(chrootWrap(startInner(p))).out
            if (out.contains("STARTED_${p.name}")) {
                Thread.sleep(2000)
                val alive = Root.sh(
                    chrootWrap("if [ -f /root/.mora-procs/${p.name}.pid ] && kill -0 \$(cat /root/.mora-procs/${p.name}.pid) 2>/dev/null; then echo ALIVE; fi")
                ).out.contains("ALIVE")
                status = if (alive) {
                    "${p.name} berjalan."
                } else {
                    val tail = Root.sh(chrootWrap("tail -3 /root/.mora-procs/${p.name}.log 2>&1")).out.trim()
                    "${p.name} langsung mati — ${tail.lines().lastOrNull { it.isNotBlank() } ?: "cek Log untuk detailnya."}"
                }
            } else {
                status = "Gagal menjalankan ${p.name}: ${out.take(200)}"
            }
            busy = false
            refreshStatus()
            if (p.name.startsWith("tunnel")) {
                Thread.sleep(6000)
                val log = Root.sh(chrootWrap("cat /root/.mora-procs/${p.name}.log 2>/dev/null")).out
                val m = Regex("https://[a-z0-9-]+\\.trycloudflare\\.com").find(log)
                tunnelUrl = m?.value ?: ""
                if (tunnelUrl.isNotBlank()) status = "Tunnel aktif: $tunnelUrl"
            }
        }
    }

    fun stopProc(p: ManagedProc) {
        thread {
            Root.sh(
                chrootWrap(
                    "kill \$(cat /root/.mora-procs/${p.name}.pid 2>/dev/null) 2>/dev/null; sleep 1; " +
                        "kill -9 \$(cat /root/.mora-procs/${p.name}.pid 2>/dev/null) 2>/dev/null; " +
                        "rm -f /root/.mora-procs/${p.name}.pid; echo STOPPED"
                )
            )
            status = "${p.name} dihentikan."
            refreshStatus()
        }
    }

    fun showLog(p: ManagedProc) {
        logTarget = p
        logText = "Memuat log…"
        thread {
            logText = Root.sh(chrootWrap("tail -60 /root/.mora-procs/${p.name}.log 2>&1")).out.ifBlank { "(log kosong)" }
        }
    }

    fun addProc(p: ManagedProc) {
        if (procs.any { it.name == p.name }) {
            status = "Nama ${p.name} sudah dipakai."
            return
        }
        procs.add(p)
        saveProcs()
        status = "${p.name} ditambahkan."
    }

    fun installAndAdd(p: ManagedProc, installCmd: String?, verifyBin: String) {
        if (installCmd == null) {
            addProc(p)
            return
        }
        if (busy) return
        busy = true
        status = "Memasang ${p.name} (unduh/paket)…"
        thread {
            if (!ensureMountedTerm(selId)) {
                status = "Gagal mount chroot."
                busy = false
                return@thread
            }
            val (_, out) = rootLongSb(
                chrootWrap("export DEBIAN_FRONTEND=noninteractive; $installCmd; command -v $verifyBin >/dev/null 2>&1 && echo INSTALL_OK || echo INSTALL_FAIL")
            )
            busy = false
            if (out.contains("INSTALL_OK")) {
                addProc(p)
                status = "${p.name} terpasang & ditambahkan. Ketuk Jalankan."
            } else {
                status = "Pemasangan ${p.name} gagal — biner $verifyBin tidak ditemukan setelah instalasi. Cek koneksi/paket distro."
            }
        }
    }

    fun addTelegramBot() {
        val name = botName.trim().ifBlank { "bot-telegram" }
        val token = botToken.trim()
        if (token.isBlank()) {
            status = "Token bot kosong — isi token dari @BotFather."
            return
        }
        if (busy) return
        busy = true
        status = "Menyiapkan bot $name…"
        thread {
            if (!ensureMountedTerm(selId)) {
                status = "Gagal mount chroot."
                busy = false
                return@thread
            }
            val (_, out) = rootLongSb(
                chrootWrap(
                    "export DEBIAN_FRONTEND=noninteractive; command -v python3 >/dev/null 2>&1 || ${sbInstallCmd(sbPmFor(selId), if (sbPmFor(selId) == "pacman") "python" else "python3")}; command -v python3 >/dev/null 2>&1 && echo PY_OK || echo PY_FAIL"
                )
            )
            if (!out.contains("PY_OK")) {
                status = "Python gagal dipasang di $selId — cek koneksi/paket distro."
                busy = false
                return@thread
            }
            val tmp = File(context.cacheDir, "bot.py")
            tmp.writeText(TELEGRAM_BOT_PY)
            Root.sh("mkdir -p $SB_BASE/$selId/root/bots/$name; cp ${tmp.absolutePath} $SB_BASE/$selId/root/bots/$name/bot.py; echo COPIED")
            busy = false
            addProc(ManagedProc(name, "python3 bot.py", "/root/bots/$name", "BOT_TOKEN=$token", false, 0))
            status = "Bot $name siap di /root/bots/$name/bot.py — ketuk Jalankan, lalu chat bot kamu /ping."
        }
    }

    LaunchedEffect(Unit) {
        thread {
            val res = Root.sh("ls $SB_BASE 2>/dev/null")
            val list = res.out.lines().map { it.trim() }.filter { it.isNotBlank() }
            distros = list
            if (selId.isBlank() && list.isNotEmpty()) selId = list.first()
        }
    }

    LaunchedEffect(selId) {
        if (selId.isNotBlank()) {
            loadProcs()
            refreshStatus()
        }
    }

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
            SectionHeader("Proses terkelola", "Server & bot yang jalan di chroot $selId — pidfile + log + autostart boot")
            if (procs.isEmpty()) {
                Text("Belum ada proses. Tambahkan dari preset di bawah atau buat kustom.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            procs.forEach { p ->
                val running = p.name in runningNames
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(p.name, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        StatusChip(if (running) "Jalan" else "Mati")
                    }
                    Text(p.cmd, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (running) {
                            OutlinedButton(onClick = { stopProc(p) }, enabled = !busy) { Text("Stop") }
                        } else {
                            Button(onClick = { startProc(p) }, enabled = !busy) { Text("Jalankan") }
                        }
                        OutlinedButton(onClick = { showLog(p) }) { Text("Log") }
                        if (p.port > 0) {
                            OutlinedButton(onClick = {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:${p.port}")))
                            }) { Text("Buka :${p.port}") }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Switch(checked = p.autostart, onCheckedChange = { on ->
                            val idx = procs.indexOf(p)
                            if (idx >= 0) {
                                procs[idx] = p.copy(autostart = on)
                                saveProcs()
                            }
                        })
                        Text("Autostart saat boot", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            if (running) stopProc(p)
                            procs.remove(p)
                            saveProcs()
                        }) { Text("Hapus") }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { refreshStatus() }) { Text("Segarkan status") }
            }
            if (tunnelUrl.isNotBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(tunnelUrl, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { clipboard.setText(AnnotatedString(tunnelUrl)) }) { Text("Salin URL") }
                }
            }
            if (status.isNotBlank()) {
                Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }

        MoraCard {
            SectionHeader("Tambah dari preset", "Sekali ketuk: pasang + daftarkan sebagai proses")
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        installAndAdd(
                            ManagedProc("filebrowser", "filebrowser -a 0.0.0.0 -p 8080 -r /sdcard -d /root/.filebrowser.db", "/root", "", false, 8080),
                            "command -v curl >/dev/null 2>&1 || ${sbInstallCmd(sbPmFor(selId), "curl")}; cd /tmp && curl -fsSL $FILEBROWSER_URL -o fb.tar.gz && tar -xzf fb.tar.gz -C /usr/local/bin filebrowser && chmod +x /usr/local/bin/filebrowser",
                            "filebrowser"
                        )
                    },
                    enabled = !busy && selId.isNotBlank()
                ) { Text("File Browser (manajer file web :8080)") }
                Button(
                    onClick = {
                        installAndAdd(
                            ManagedProc("syncthing", "syncthing serve --no-browser --gui-address=0.0.0.0:8384", "/root", "", false, 8384),
                            "${sbEnsureCommunityRepo(sbPmFor(selId))}${sbInstallCmd(sbPmFor(selId), "syncthing")}",
                            "syncthing"
                        )
                    },
                    enabled = !busy && selId.isNotBlank()
                ) { Text("Syncthing (sinkron file :8384)") }
                Button(
                    onClick = {
                        installAndAdd(
                            ManagedProc("http-server", "python3 -m http.server 8000 --directory /sdcard", "/root", "", false, 8000),
                            "command -v python3 >/dev/null 2>&1 || ${sbInstallCmd(sbPmFor(selId), if (sbPmFor(selId) == "pacman") "python" else "python3")}",
                            "python3"
                        )
                    },
                    enabled = !busy && selId.isNotBlank()
                ) { Text("HTTP Server Python (:8000)") }
                Button(onClick = { showTunnel = true }, enabled = !busy && selId.isNotBlank()) { Text("Cloudflare Tunnel (URL publik)") }
                Button(onClick = { showBot = true }, enabled = !busy && selId.isNotBlank()) { Text("Bot Telegram (Python)") }
                OutlinedButton(onClick = { showCustom = true }, enabled = !busy && selId.isNotBlank()) { Text("Proses kustom…") }
            }
            Text(
                "File Browser: login awal admin/admin — segera ganti. Tunnel memberi URL publik trycloudflare.com untuk port lokal pilihanmu. Bot Telegram memakai token dari @BotFather (disimpan hanya di HP ini).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    logTarget?.let { p ->
        AlertDialog(
            onDismissRequest = { logTarget = null },
            title = { Text("Log ${p.name}") },
            text = {
                Text(
                    logText,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    modifier = Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                Button(onClick = { showLog(p) }) { Text("Muat ulang") }
            },
            dismissButton = {
                OutlinedButton(onClick = { logTarget = null }) { Text("Tutup") }
            }
        )
    }

    if (showTunnel) {
        AlertDialog(
            onDismissRequest = { showTunnel = false },
            title = { Text("Cloudflare Tunnel") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Port lokal yang mau diekspos ke internet (mis. 8080 untuk File Browser):", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(tunnelPort, { tunnelPort = it.filter { c -> c.isDigit() } }, label = { Text("Port lokal") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    showTunnel = false
                    val port = tunnelPort.toIntOrNull() ?: 8080
                    installAndAdd(
                        ManagedProc("tunnel-$port", "cloudflared tunnel --url http://localhost:$port", "/root", "", false, 0),
                        "command -v curl >/dev/null 2>&1 || ${sbInstallCmd(sbPmFor(selId), "curl")}; curl -fsSL $CLOUDFLARED_URL -o /usr/local/bin/cloudflared && chmod +x /usr/local/bin/cloudflared",
                        "cloudflared"
                    )
                }) { Text("Pasang & tambahkan") }
            },
            dismissButton = { OutlinedButton(onClick = { showTunnel = false }) { Text("Batal") } }
        )
    }

    if (showBot) {
        AlertDialog(
            onDismissRequest = { showBot = false },
            title = { Text("Bot Telegram (Python)") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(botName, { botName = it }, label = { Text("Nama bot") }, singleLine = true)
                    OutlinedTextField(botToken, { botToken = it }, label = { Text("Token dari @BotFather") }, singleLine = true)
                    Text(
                        "Template bot long-polling (stdlib Python, tanpa dependensi): /start, /ping, echo. Kode bisa kamu ubah di /root/bots/<nama>/bot.py lewat File Browser di menu Linux.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    showBot = false
                    addTelegramBot()
                }) { Text("Buat bot") }
            },
            dismissButton = { OutlinedButton(onClick = { showBot = false }) { Text("Batal") } }
        )
    }

    if (showCustom) {
        AlertDialog(
            onDismissRequest = { showCustom = false },
            title = { Text("Proses kustom") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(customName, { customName = it }, label = { Text("Nama (tanpa spasi)") }, singleLine = true)
                    OutlinedTextField(customCmd, { customCmd = it }, label = { Text("Perintah") }, singleLine = true)
                    OutlinedTextField(customCwd, { customCwd = it }, label = { Text("Folder kerja") }, singleLine = true)
                    OutlinedTextField(customEnv, { customEnv = it }, label = { Text("Env (KEY=val per baris)") })
                    OutlinedTextField(customPort, { customPort = it.filter { c -> c.isDigit() } }, label = { Text("Port web (opsional)") }, singleLine = true)
                }
            },
            confirmButton = {
                Button(onClick = {
                    showCustom = false
                    val name = customName.trim().replace(" ", "-")
                    if (name.isNotBlank() && customCmd.isNotBlank()) {
                        addProc(
                            ManagedProc(
                                name, customCmd.trim(), customCwd.trim().ifBlank { "/root" },
                                customEnv.trim(), false, customPort.toIntOrNull() ?: 0
                            )
                        )
                    }
                }) { Text("Tambahkan") }
            },
            dismissButton = { OutlinedButton(onClick = { showCustom = false }) { Text("Batal") } }
        )
    }
}
