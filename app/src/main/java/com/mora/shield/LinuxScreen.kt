package com.mora.shield

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread

// =====================================================
// Linux (chroot) — jalankan distro Linux sungguhan di
// atas kernel Android lewat chroot (butuh root). Bukan
// VM: berbagi kernel, jadi kecepatannya native. Rootfs
// disimpan di /data/local/mora-linux/<distro>.
// =====================================================

private const val LINUX_BASE = "/data/local/mora-linux"

private fun rootLongLinux(script: String, timeoutSec: Long = 900): Root.Result = try {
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

private data class DesktopEnv(val id: String, val label: String, val startCmd: String, val apt: String, val apk: String, val pacman: String)

private val DESKTOPS = listOf(
    DesktopEnv("xfce", "XFCE4", "startxfce4", "xfce4 xfce4-terminal", "xfce4", "xfce4"),
    DesktopEnv("lxqt", "LXQt", "startlxqt", "lxqt", "lxqt-desktop", "lxqt"),
    DesktopEnv("mate", "MATE", "mate-session", "mate-desktop-environment", "mate-desktop-environment", "mate"),
    DesktopEnv("openbox", "Openbox", "openbox-session", "openbox", "openbox", "openbox")
)

private data class DistroCatalog(val id: String, val name: String, val desc: String, val url: String, val xz: Boolean, val withDesktop: Boolean = false)

private val CATALOG = listOf(
    DistroCatalog(
        "alpine", "Alpine Linux 3.24",
        "Sangat ringan (±4 MB), cocok untuk server & tools CLI",
        "https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/aarch64/alpine-minirootfs-3.24.4-aarch64.tar.gz", false
    ),
    DistroCatalog(
        "ubuntu", "Ubuntu 24.04 LTS",
        "Ubuntu Base resmi (±29 MB), apt lengkap",
        "https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/ubuntu-base-24.04.5-base-arm64.tar.gz", false
    ),
    DistroCatalog(
        "debian", "Debian 12 (bookworm)",
        "Rootfs proot-distro (.tar.xz — butuh xz/busybox di perangkat)",
        "https://github.com/termux/proot-distro/releases/download/v4.17.3/debian-bookworm-aarch64-pd-v4.17.3.tar.xz", true
    ),
    DistroCatalog(
        "arch", "Arch Linux ARM",
        "Rolling release (±790 MB — unduhan besar)",
        "http://os.archlinuxarm.org/os/ArchLinuxARM-aarch64-latest.tar.gz", false
    ),
    DistroCatalog(
        "fedora", "Fedora",
        "Rootfs proot-distro (.tar.xz — butuh xz/busybox di perangkat), dnf",
        "https://github.com/termux/proot-distro/releases/download/v4.17.3/fedora-aarch64-pd-v4.17.3.tar.xz", true
    ),
    DistroCatalog(
        "kali", "Kali Linux (minimal)",
        "Rootfs NetHunter resmi (±132 MB, .tar.xz), apt — basis tools keamanan",
        "https://kali" + ".download/nethunter-images/current/rootfs/kali-nethunter-rootfs-minimal-arm64.tar.xz", true
    ),
    DistroCatalog(
        "void", "Void Linux",
        "Rootfs resmi Void (.tar.xz), xbps — ringan & cepat",
        "https://repo-default.voidlinux.org/live/current/void-aarch64-ROOTFS-20250202.tar.xz", true
    ),
    DistroCatalog(
        "debian-desktop", "Debian Desktop (XFCE siap pakai)",
        "Debian 12 + desktop XFCE + VNC terpasang otomatis setelah rootfs — selesai pasang langsung ketuk Jalankan VNC",
        "https://github.com/termux/proot-distro/releases/download/v4.17.3/debian-bookworm-aarch64-pd-v4.17.3.tar.xz", true, true
    )
)

// ---------- Software Center (preset 1-klik, dibangun ulang dari nol) ----------

// ---------- Perintah Kustom ----------

private data class CustomCmd(val name: String, val command: String)

private fun loadCustomCmds(context: Context): List<CustomCmd> {
    val raw = context.getSharedPreferences("mora_custom_cmds", Context.MODE_PRIVATE).getString("cmds", "[]") ?: "[]"
    val out = ArrayList<CustomCmd>()
    try {
        val arr = org.json.JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            out.add(CustomCmd(o.optString("name"), o.optString("command")))
        }
    } catch (_: Exception) {
    }
    return out
}

private fun saveCustomCmds(context: Context, cmds: List<CustomCmd>) {
    val arr = org.json.JSONArray()
    cmds.forEach { c -> arr.put(org.json.JSONObject().put("name", c.name).put("command", c.command)) }
    context.getSharedPreferences("mora_custom_cmds", Context.MODE_PRIVATE).edit().putString("cmds", arr.toString()).apply()
}

// ---------- Panel layanan ----------

private data class SvcDef(val key: String, val label: String, val start: String, val stop: String, val check: String)

private val SVC_DEFS = listOf(
    SvcDef(
        "nginx", "Nginx (web)",
        "nginx 2>&1 || service nginx start 2>&1 || rc-service nginx start 2>&1",
        "nginx -s stop 2>&1 || service nginx stop 2>&1 || rc-service nginx stop 2>&1 || pkill -x nginx",
        "pgrep -x nginx"
    ),
    SvcDef(
        "apache", "Apache (web)",
        "apache2ctl start 2>&1 || httpd -k start 2>&1 || service apache2 start 2>&1 || rc-service apache2 start 2>&1",
        "apache2ctl stop 2>&1 || httpd -k stop 2>&1 || service apache2 stop 2>&1 || rc-service apache2 stop 2>&1 || pkill -x apache2 || pkill -x httpd",
        "pgrep -x apache2 || pgrep -x httpd"
    ),
    SvcDef(
        "postgresql", "PostgreSQL",
        "service postgresql start 2>&1 || rc-service postgresql start 2>&1 || su postgres -c 'pg_ctl start' 2>&1",
        "service postgresql stop 2>&1 || rc-service postgresql stop 2>&1 || su postgres -c 'pg_ctl stop' 2>&1 || pkill -x postgres",
        "pgrep -x postgres"
    ),
    SvcDef(
        "mariadb", "MariaDB / MySQL",
        "service mariadb start 2>&1 || service mysql start 2>&1 || rc-service mariadb start 2>&1 || (mysqld_safe >/dev/null 2>&1 &)",
        "service mariadb stop 2>&1 || service mysql stop 2>&1 || rc-service mariadb stop 2>&1 || pkill -x mariadbd || pkill -x mysqld",
        "pgrep -x mariadbd || pgrep -x mysqld"
    ),
    SvcDef(
        "redis", "Redis",
        "redis-server --daemonize yes 2>&1 || service redis-server start 2>&1 || rc-service redis start 2>&1",
        "redis-cli shutdown 2>&1 || service redis-server stop 2>&1 || rc-service redis stop 2>&1 || pkill -x redis-server",
        "pgrep -x redis-server"
    ),
    SvcDef(
        "cron", "Cron (penjadwal)",
        "service cron start 2>&1 || rc-service crond start 2>&1 || crond 2>&1",
        "service cron stop 2>&1 || rc-service crond stop 2>&1 || pkill -x cron || pkill -x crond",
        "pgrep -x cron || pgrep -x crond"
    )
)

private fun pmFor(id: String): String = when (id) {
    "alpine" -> "apk"
    "arch" -> "pacman"
    "fedora" -> "dnf"
    "void" -> "xbps"
    else -> "apt" // debian, ubuntu, kali, impor kustom (diasumsikan apt)
}

private fun installCmd(pm: String, pkgs: String): String = when (pm) {
    "apk" -> "apk add --no-cache $pkgs"
    "pacman" -> "pacman -Sy --noconfirm $pkgs"
    "dnf" -> "dnf install -y $pkgs"
    "xbps" -> "xbps-install -Sy $pkgs"
    else -> "apt-get -o DPkg::Lock::Timeout=180 update && DEBIAN_FRONTEND=noninteractive apt-get -o DPkg::Lock::Timeout=180 install -y $pkgs"
}

private data class SoftPreset(
    val name: String, val desc: String,
    val apt: String, val apk: String, val pacman: String, val dnf: String, val xbps: String
) {
    fun pkgs(pm: String): String = when (pm) {
        "apk" -> apk
        "pacman" -> pacman
        "dnf" -> dnf
        "xbps" -> xbps
        else -> apt
    }
}

private val SOFT_PRESETS = listOf(
    SoftPreset("Python 3", "Bahasa pemrograman Python 3 + pip", "python3 python3-pip", "python3 py3-pip", "python python-pip", "python3 python3-pip", "python3 python3-pip"),
    SoftPreset("Node.js", "Runtime JavaScript + npm", "nodejs npm", "nodejs npm", "nodejs npm", "nodejs npm", "nodejs"),
    SoftPreset("Git", "Version control", "git", "git", "git", "git", "git"),
    SoftPreset("OpenSSH Server", "Server SSH untuk kartu Layanan", "openssh-server", "openssh", "openssh", "openssh-server", "openssh"),
    SoftPreset("nginx", "Web server", "nginx", "nginx", "nginx", "nginx", "nginx"),
    SoftPreset("tmux + htop", "Terminal multiplexer & monitor proses", "tmux htop", "tmux htop", "tmux htop", "tmux htop", "tmux htop"),
    SoftPreset("FFmpeg", "Konversi audio/video", "ffmpeg", "ffmpeg", "ffmpeg", "ffmpeg-free", "ffmpeg"),
    SoftPreset("Nmap", "Pemindai jaringan untuk kartu Nmap", "nmap", "nmap", "nmap", "nmap", "nmap"),
    SoftPreset("Alat dasar", "curl, wget, nano, unzip", "curl wget nano unzip", "curl wget nano unzip", "curl wget nano unzip", "curl wget nano unzip", "curl wget nano unzip")
)

/** Id distro dari nama berkas backup linux-<id>-<yyyyMMdd-HHmm>.tar.gz */
private fun backupIdOf(path: String): String? {
    val name = path.substringAfterLast('/')
    val m = Regex("linux-(.+)-\\d{8}-\\d{4}\\.tar\\.gz").matchEntire(name) ?: return null
    return m.groupValues[1]
}

private fun scanBackups(): List<String> =
    Root.sh("ls /sdcard/MoraBackup/linux-*.tar.gz 2>/dev/null").out.lines().map { it.trim() }.filter { it.isNotBlank() }

private data class InstalledDistro(val id: String, val name: String, val sizeKb: Long, val mounted: Boolean)

private fun scanInstalled(): List<InstalledDistro> {
    val script = """
        for d in $LINUX_BASE/*/; do
          [ -d "${'$'}d" ] || continue
          n=${'$'}(basename "${'$'}d")
          s=${'$'}(du -s "${'$'}d" 2>/dev/null | cut -f1)
          nm=${'$'}(cat "${'$'}d.mora-distro-name" 2>/dev/null)
          echo "D|${'$'}n|${'$'}s|${'$'}nm"
        done
        grep ' $LINUX_BASE/' /proc/mounts 2>/dev/null | awk '{print "M|" ${'$'}2}'
    """.trimIndent()
    val r = Root.sh(script)
    val mounts = mutableListOf<String>()
    val distros = mutableListOf<Triple<String, Long, String>>()
    r.out.lines().forEach { line ->
        val p = line.trim().split("|")
        when (p.getOrNull(0)) {
            "D" -> if (p.size >= 3) distros.add(Triple(p[1], p[2].toLongOrNull() ?: 0L, p.getOrElse(3) { "" }))
            "M" -> if (p.size >= 2) mounts.add(p[1])
        }
    }
    return distros.map { (id, kb, nm) ->
        InstalledDistro(
            id = id,
            name = nm.ifBlank { id },
            sizeKb = kb,
            mounted = mounts.any { it.startsWith("$LINUX_BASE/$id/") }
        )
    }
}

private fun findTar(): String {
    val script = """
        if [ -x /data/adb/magisk/busybox ]; then echo "/data/adb/magisk/busybox tar";
        elif command -v busybox >/dev/null 2>&1; then echo "busybox tar";
        else echo "tar"; fi
    """.trimIndent()
    return Root.sh(script).out.trim().lines().lastOrNull()?.trim().orEmpty().ifBlank { "tar" }
}

private fun findXz(): String {
    val script = """
        if command -v xz >/dev/null 2>&1; then echo "xz";
        elif [ -x /data/adb/magisk/busybox ] && /data/adb/magisk/busybox --list 2>/dev/null | grep -qx xz; then echo "/data/adb/magisk/busybox xz";
        elif command -v busybox >/dev/null 2>&1 && busybox --list 2>/dev/null | grep -qx xz; then echo "busybox xz";
        else echo ""; fi
    """.trimIndent()
    return Root.sh(script).out.trim().lines().lastOrNull()?.trim().orEmpty()
}

private fun mountScript(r: String): String = """
    mkdir -p $r/proc $r/sys $r/dev $r/dev/pts $r/dev/shm $r/sdcard
    grep -q ' $r/proc ' /proc/mounts || mount -t proc proc $r/proc 2>/dev/null
    grep -q ' $r/sys ' /proc/mounts || mount -t sysfs sysfs $r/sys 2>/dev/null
    grep -q ' $r/dev ' /proc/mounts || mount -o bind /dev $r/dev 2>/dev/null
    grep -q ' $r/dev/pts ' /proc/mounts || mount -t devpts devpts $r/dev/pts 2>/dev/null
    grep -q ' $r/dev/shm ' /proc/mounts || mount -t tmpfs tmpfs $r/dev/shm 2>/dev/null
    grep -q ' $r/sdcard ' /proc/mounts || mount -o bind /sdcard $r/sdcard 2>/dev/null
    printf 'nameserver 8.8.8.8\nnameserver 1.1.1.1\n' > $r/etc/resolv.conf 2>/dev/null
    grep -q '^127.0.0.1' $r/etc/hosts 2>/dev/null || echo '127.0.0.1 localhost' >> $r/etc/hosts 2>/dev/null
    echo done
""".trimIndent()

private fun unmountScript(r: String): String = """
    for m in $r/sdcard $r/dev/shm $r/dev/pts $r/dev $r/sys $r/proc; do
      umount ${'$'}m 2>/dev/null || umount -l ${'$'}m 2>/dev/null
    done
    echo done
""".trimIndent()

private fun downloadFile(url: String, dest: File, progress: (Int) -> Unit): Boolean {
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

/**
 * Keadaan layar Linux yang bertahan selama aplikasi hidup — tidak kereset
 * saat pindah tab/menu, hanya hilang saat aplikasi ditutup/dimatikan.
 */
private object LinuxHolder {
    val installed = mutableStateOf<List<InstalledDistro>>(emptyList())
    val busy = mutableStateOf(false)
    val status = mutableStateOf<String?>(null)
    val progress = mutableStateOf(-1)
    val selected = mutableStateOf<String?>(null)
    val cwd = mutableStateOf("/root")
    val cmdInput = mutableStateOf("")
    val shellLog = mutableStateListOf<String>()
    val sshOn = mutableStateOf(false)
    val vncOn = mutableStateOf(false)
    val desktop = mutableStateOf(DESKTOPS[0])
    val desktopInstalled = mutableStateOf(false)
    val vncLog = mutableStateListOf<String>()
    val deviceIp = mutableStateOf("")
    val backups = mutableStateOf<List<String>>(emptyList())
    val monitorText = mutableStateOf("")
    val monitorPorts = mutableStateOf<List<Int>>(emptyList())
    val busyMonitor = mutableStateOf(false)
    val ruleName = mutableStateOf("")
    val ruleTrigger = mutableStateOf("charge:start")
    val ruleParam = mutableStateOf("")
    val ruleCommand = mutableStateOf("")
    val autoLog = mutableStateOf("")
    val cmdName = mutableStateOf("")
    val cmdText = mutableStateOf("")
    val svcStatus = mutableStateOf<Map<String, Boolean>>(emptyMap())
    val busySvc = mutableStateOf(false)
    val nmapTarget = mutableStateOf("")
    val nmapPreset = mutableStateOf("-F")
    val webPort = mutableStateOf("80")
    val webOpen = mutableStateOf(false)
    val fbPath = mutableStateOf("/root")
    val fbEntries = mutableStateOf<List<String>>(emptyList())
    val fbBusy = mutableStateOf(false)
}

@Composable
fun LinuxScreen() {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val rootOk by produceState<Boolean?>(initialValue = null) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { Root.available() }
    }
    var installed by LinuxHolder.installed
    var busy by LinuxHolder.busy
    var status by LinuxHolder.status
    var progress by LinuxHolder.progress
    var selected by LinuxHolder.selected // id distro terpilih untuk shell
    var cwd by LinuxHolder.cwd
    var cmdInput by LinuxHolder.cmdInput
    val shellLog = LinuxHolder.shellLog
    var sshOn by LinuxHolder.sshOn
    var vncOn by LinuxHolder.vncOn
    var desktop by LinuxHolder.desktop
    var desktopInstalled by LinuxHolder.desktopInstalled
    var vncPassword by remember {
        mutableStateOf(
            context.getSharedPreferences("mora_linux", Context.MODE_PRIVATE).getString("vnc_password", null)
                ?: (1..8).map { "abcdefghjkmnpqrstuvwxyz23456789".random() }.joinToString("").also { generated ->
                    context.getSharedPreferences("mora_linux", Context.MODE_PRIVATE).edit().putString("vnc_password", generated).apply()
                }
        )
    }
    val vncLog = LinuxHolder.vncLog
    var deviceIp by LinuxHolder.deviceIp
    var confirm by remember { mutableStateOf<String?>(null) } // delete:<id>
    var importUri by remember { mutableStateOf<Uri?>(null) }
    var importName by remember { mutableStateOf("") }
    var importId by remember { mutableStateOf("") }
    var backups by LinuxHolder.backups
    var confirmRestore by remember { mutableStateOf<String?>(null) }
    var monitorText by LinuxHolder.monitorText
    var monitorPorts by LinuxHolder.monitorPorts
    var busyMonitor by LinuxHolder.busyMonitor
    var autoRules by remember { mutableStateOf(Automation.load(context)) }
    var ruleName by LinuxHolder.ruleName
    var ruleTrigger by LinuxHolder.ruleTrigger
    var ruleParam by LinuxHolder.ruleParam
    var ruleCommand by LinuxHolder.ruleCommand
    var autoLog by LinuxHolder.autoLog
    var customCmds by remember { mutableStateOf(loadCustomCmds(context)) }
    var cmdName by LinuxHolder.cmdName
    var cmdText by LinuxHolder.cmdText
    var svcStatus by LinuxHolder.svcStatus
    var busySvc by LinuxHolder.busySvc
    var nmapTarget by LinuxHolder.nmapTarget
    var nmapPreset by LinuxHolder.nmapPreset
    var webPort by LinuxHolder.webPort
    var webOpen by LinuxHolder.webOpen
    var fbPath by LinuxHolder.fbPath
    var fbEntries by LinuxHolder.fbEntries
    var fbBusy by LinuxHolder.fbBusy
    var fbEditPath by remember { mutableStateOf<String?>(null) }
    var fbEditText by remember { mutableStateOf("") }

    fun refresh() {
        if (busy) return
        busy = true
        thread {
            installed = scanInstalled()
            backups = scanBackups()
            deviceIp = Root.sh("ip -4 -o addr show scope global 2>/dev/null | awk '{print \$4}' | cut -d/ -f1 | head -n1")
                .out.trim().lines().lastOrNull()?.trim().orEmpty()
            sshOn = Root.sh("ss -tln 2>/dev/null | grep -q ':8022 ' && echo 1 || echo 0").out.trim() == "1"
            vncOn = Root.sh("ss -tln 2>/dev/null | grep -q ':5901 ' && echo 1 || echo 0").out.trim() == "1"
            selected?.let { id ->
                desktopInstalled = Root.sh("test -x $LINUX_BASE/$id/usr/bin/${desktop.startCmd} && echo 1 || echo 0").out.trim() == "1"
            }
            busy = false
        }
    }

    LaunchedEffect(rootOk) { if (rootOk == true) refresh() }

    LaunchedEffect(selected, desktop) {
        val id = selected ?: return@LaunchedEffect
        thread {
            desktopInstalled = Root.sh("test -x $LINUX_BASE/$id/usr/bin/${desktop.startCmd} && echo 1 || echo 0").out.trim() == "1"
            vncOn = Root.sh("ss -tln 2>/dev/null | grep -q ':5901 ' && echo 1 || echo 0").out.trim() == "1"
        }
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            importUri = uri
            val nm = uri.lastPathSegment?.substringAfterLast('/') ?: "rootfs.tar.gz"
            importName = nm
            importId = nm.substringBefore('.').replace(Regex("[^A-Za-z0-9_-]"), "-").lowercase().ifBlank { "custom" }
            status = "Rootfs dipilih: $nm"
        }
    }

    fun ensureMounted(id: String): Boolean {
        val r = "$LINUX_BASE/$id"
        val chk = Root.sh("grep -q ' $r/proc ' /proc/mounts && echo 1 || echo 0")
        if (chk.out.trim() == "1") return true
        return Root.sh(mountScript(r)).ok
    }

    fun runShell(id: String, cmd: String) {
        if (busy) return
        busy = true
        shellLog.add("$ $cmd")
        Store.logTerminal("$ $cmd")
        thread {
            if (!ensureMounted(id)) {
                shellLog.add("Gagal mount chroot.")
                Store.logTerminal("Gagal mount chroot.")
                busy = false
                return@thread
            }
            val r = "$LINUX_BASE/$id"
            val inner = "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME=/root TERM=xterm; cd " +
                Root.quote(cwd) + " 2>/dev/null; " + cmd + "; echo __MORA_PWD__=\$(pwd)"
            val res = rootLongLinux(Root.chrootCmd(r, inner), 600)
            res.out.lines().forEach { line ->
                if (line.startsWith("__MORA_PWD__=")) {
                    cwd = line.removePrefix("__MORA_PWD__=").trim().ifBlank { cwd }
                } else if (line.isNotBlank()) {
                    shellLog.add(line)
                    Store.logTerminal(line)
                }
            }
            if (!res.ok && res.out.isBlank()) {
                shellLog.add("(perintah gagal, kode ${res.code})")
                Store.logTerminal("(perintah gagal, kode ${res.code})")
            }
            while (shellLog.size > 300) shellLog.removeAt(0)
            busy = false
        }
    }

    fun backupDistro(id: String) {
        if (busy) return
        busy = true
        status = "Membuat backup $id…"
        thread {
            Root.sh(unmountScript("$LINUX_BASE/$id"))
            val ts = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
            val dest = "/sdcard/MoraBackup/linux-$id-$ts.tar.gz"
            val tarCmd = findTar()
            val res = rootLongLinux(
                "mkdir -p /sdcard/MoraBackup && $tarCmd -czf " + Root.quote(dest) + " -C $LINUX_BASE " + Root.quote(id) + " && echo OK", 900
            )
            status = if (res.ok && res.out.contains("OK")) "Backup selesai: $dest" else "Backup gagal: ${res.out.take(200)}"
            backups = scanBackups()
            installed = scanInstalled()
            busy = false
        }
    }

    fun restoreBackup(path: String) {
        val id = backupIdOf(path) ?: return
        if (busy) return
        busy = true
        status = "Memulihkan $id dari backup…"
        thread {
            Root.sh(unmountScript("$LINUX_BASE/$id"))
            val tarCmd = findTar()
            val res = rootLongLinux(
                "rm -rf $LINUX_BASE/$id && $tarCmd -xzf " + Root.quote(path) + " -C $LINUX_BASE && echo OK", 900
            )
            status = if (res.ok && res.out.contains("OK")) "Restore $id selesai." else "Restore gagal: ${res.out.take(200)}"
            installed = scanInstalled()
            busy = false
        }
    }

    fun refreshMonitor(id: String) {
        if (busyMonitor) return
        busyMonitor = true
        thread {
            if (!ensureMounted(id)) {
                monitorText = "Gagal mount chroot."
                busyMonitor = false
                return@thread
            }
            val r = "$LINUX_BASE/$id"
            val inner = "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME=/root; " +
                "echo '== PROSES =='; (ps aux 2>/dev/null || ps -ef 2>/dev/null || ps) | head -40; " +
                "echo '== PORT =='; (ss -tln 2>/dev/null || netstat -tln 2>/dev/null || echo '(ss/netstat tidak tersedia)')"
            val res = rootLongLinux(Root.chrootCmd(r, inner), 120)
            monitorText = res.out
            val portSection = res.out.substringAfter("== PORT ==", "")
            monitorPorts = Regex(":(\\d+)\\s").findAll(portSection)
                .mapNotNull { it.groupValues[1].toIntOrNull() }.distinct().sorted().toList()
            busyMonitor = false
        }
    }

    fun installBridgeScripts(id: String) {
        if (busy) return
        busy = true
        status = "Memasang perintah mora-* ke $id…"
        thread {
            try {
                val dir = File(context.cacheDir, "mora-bridge-scripts")
                dir.mkdirs()
                fun template(name: String): String = """
                    #!/bin/sh
                    # mora-$name — jembatan ke Android lewat Mora Shield
                    D=/sdcard/MoraBridge
                    mkdir -p "${'$'}D/req" "${'$'}D/res"
                    ID="${'$'}(date +%s)-${'$'}${'$'}"
                    printf '%s %s' "$name" "${'$'}*" > "${'$'}D/req/${'$'}ID.tmp"
                    mv "${'$'}D/req/${'$'}ID.tmp" "${'$'}D/req/${'$'}ID"
                    i=0
                    while [ ! -f "${'$'}D/res/${'$'}ID" ] && [ ${'$'}i -lt 50 ]; do sleep 0.1; i=${'$'}((i+1)); done
                    if [ -f "${'$'}D/res/${'$'}ID" ]; then cat "${'$'}D/res/${'$'}ID"; echo; rm -f "${'$'}D/res/${'$'}ID"; else echo "mora-bridge: tidak ada balasan (Mora Shield berjalan?)"; exit 1; fi
                """.trimIndent()
                listOf("notify", "torch", "battery", "clip", "say").forEach { name ->
                    File(dir, "mora-$name").writeText(template(name) + "\n")
                }
                File(dir, "mora-help").writeText(
                    "#!/bin/sh\n" +
                        "echo 'Perintah mora-* (jembatan ke Android):'\n" +
                        "echo '  mora-notify \"teks\"     kirim notifikasi'\n" +
                        "echo '  mora-torch on|off      senter'\n" +
                        "echo '  mora-battery           status baterai'\n" +
                        "echo '  mora-clip set \"teks\"   isi clipboard'\n" +
                        "echo '  mora-clip get          baca clipboard'\n" +
                        "echo '  mora-say \"teks\"        ucapkan teks (TTS)'\n"
                )
                val bin = "$LINUX_BASE/$id/usr/local/bin"
                val res = Root.sh("mkdir -p $bin && cp " + Root.quote(dir.absolutePath) + "/mora-* $bin/ && chmod 755 $bin/mora-* && echo OK")
                status = if (res.ok && res.out.contains("OK")) {
                    "Perintah mora-* terpasang di $id. Coba di Shell Linux: mora-battery"
                } else {
                    "Pasang perintah gagal: ${res.out.take(200)}"
                }
            } catch (e: Exception) {
                status = "Pasang perintah gagal: ${e.message}"
            }
            busy = false
        }
    }

    fun refreshSvcStatus(id: String) {
        if (busySvc) return
        busySvc = true
        thread {
            if (ensureMounted(id)) {
                val r = "$LINUX_BASE/$id"
                val script = SVC_DEFS.joinToString("; ") { "echo ${it.key}=${'$'}(${it.check} >/dev/null 2>&1 && echo 1 || echo 0)" }
                val res = Root.sh(Root.chrootCmd(r, script))
                val map = HashMap<String, Boolean>()
                res.out.lines().forEach { line ->
                    val parts = line.trim().split("=", limit = 2)
                    if (parts.size == 2) map[parts[0]] = parts[1] == "1"
                }
                svcStatus = map
            }
            busySvc = false
        }
    }

    fun svcAction(id: String, svc: SvcDef, start: Boolean) {
        if (busySvc) return
        busySvc = true
        thread {
            if (ensureMounted(id)) {
                val r = "$LINUX_BASE/$id"
                val res = Root.sh(Root.chrootCmd(r, if (start) svc.start else svc.stop))
                status = (if (start) "Menyalakan " else "Mematikan ") + svc.label + ": " + res.out.trim().take(300).ifBlank { "selesai" }
            }
            busySvc = false
            refreshSvcStatus(id)
        }
    }

    fun fbList(id: String, path: String) {
        if (fbBusy) return
        fbBusy = true
        thread {
            if (ensureMounted(id)) {
                val r = "$LINUX_BASE/$id"
                val res = Root.sh(Root.chrootCmd(r, "cd " + Root.quote(path) + " 2>/dev/null && ls -1Ap"))
                if (res.ok) {
                    fbPath = path
                    fbEntries = res.out.lines().map { it.trim() }.filter { it.isNotBlank() }
                } else {
                    status = "Tidak bisa membuka $path: ${res.out.take(200)}"
                }
            }
            fbBusy = false
        }
    }

    fun fbOpenFile(id: String, path: String) {
        if (fbBusy) return
        fbBusy = true
        thread {
            if (ensureMounted(id)) {
                val r = "$LINUX_BASE/$id"
                val sizeRes = Root.sh(Root.chrootCmd(r, "stat -c %s " + Root.quote(path) + " 2>/dev/null || wc -c < " + Root.quote(path)))
                val size = sizeRes.out.trim().lines().firstOrNull()?.trim()?.toLongOrNull() ?: -1L
                if (size in 0..262144) {
                    val res = Root.sh(Root.chrootCmd(r, "cat " + Root.quote(path)))
                    fbEditText = res.out
                    fbEditPath = path
                } else {
                    status = "Berkas terlalu besar untuk diedit (${if (size >= 0) "${size / 1024} KB" else "ukuran tidak diketahui"}; batas 256 KB)."
                }
            }
            fbBusy = false
        }
    }

    fun fbSaveFile(id: String) {
        val path = fbEditPath ?: return
        if (fbBusy) return
        fbBusy = true
        thread {
            try {
                val tmp = File(context.cacheDir, "mora-fb-edit.txt")
                tmp.writeText(fbEditText)
                val dest = "$LINUX_BASE/$id$path"
                val res = Root.sh("cp " + Root.quote(tmp.absolutePath) + " " + Root.quote(dest) + " && echo OK")
                status = if (res.ok && res.out.contains("OK")) "Tersimpan: $path" else "Simpan gagal: ${res.out.take(200)}"
                if (res.ok) fbEditPath = null
            } catch (e: Exception) {
                status = "Simpan gagal: ${e.message}"
            }
            fbBusy = false
        }
    }

    fun vncPasswordClean(): String = vncPassword.filter { it.isLetterOrDigit() }.ifBlank { "mora2026" }.take(8)

    fun vncSetupInner(pw: String, startCmd: String): String =
        "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME=/root; " +
            "H=\$(hostname 2>/dev/null); [ -z \"\$H\" ] && H=localhost; " +
            "grep -q \"\$H\" /etc/hosts 2>/dev/null || echo \"127.0.0.1 \$H\" >> /etc/hosts; " +
            "grep -q localhost /etc/hosts 2>/dev/null || echo \"127.0.0.1 localhost\" >> /etc/hosts; " +
            "mkdir -p /tmp/.X11-unix; chmod 1777 /tmp/.X11-unix; " +
            "mkdir -p /root/.vnc /root/.config/tigervnc; " +
            "printf '%s' " + Root.quote(pw) + " | vncpasswd -f > /root/.config/tigervnc/passwd 2>/dev/null; " +
            "cp /root/.config/tigervnc/passwd /root/.vnc/passwd 2>/dev/null; " +
            "chmod 600 /root/.config/tigervnc/passwd /root/.vnc/passwd; " +
            "printf '%s\\n' 'geometry=1280x720' 'depth=24' 'localhost=no' > /root/.config/tigervnc/config; " +
            "printf '%s\\n' '#!/bin/sh' 'unset SESSION_MANAGER' 'unset DBUS_SESSION_BUS_ADDRESS' " +
            "'export XDG_RUNTIME_DIR=/tmp/runtime-root' 'mkdir -p \"\$XDG_RUNTIME_DIR\"' 'chmod 700 \"\$XDG_RUNTIME_DIR\"' " +
            "'export TMPDIR=/tmp' " +
            "'[ -f /root/.mora-gpu-env ] && . /root/.mora-gpu-env' " +
            "'exec dbus-launch --exit-with-session sh -c \"xfconf-query -c xfwm4 -p /general/use_compositing -s false 2>/dev/null; exec $startCmd\"' > /root/.config/tigervnc/xstartup; " +
            "cp /root/.config/tigervnc/xstartup /root/.vnc/xstartup; " +
            "chmod +x /root/.config/tigervnc/xstartup /root/.vnc/xstartup; echo SETUP_OK"

    fun desktopInstallInner(de: DesktopEnv): String =
        "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME=/root DEBIAN_FRONTEND=noninteractive; " +
            "if command -v apt-get >/dev/null 2>&1; then " +
            "apt-get -o DPkg::Lock::Timeout=180 update && apt-get -o DPkg::Lock::Timeout=180 install -y --no-install-recommends ${de.apt} tigervnc-standalone-server dbus-x11 fonts-dejavu-core xauth; " +
            "elif command -v apk >/dev/null 2>&1; then " +
            "grep -q community /etc/apk/repositories || echo https://dl-cdn.alpinelinux.org/alpine/latest-stable/community >> /etc/apk/repositories; " +
            "apk update && apk add ${de.apk} tigervnc dbus-x11 xauth && (apk add font-dejavu || true); " +
            "elif command -v pacman >/dev/null 2>&1; then " +
            "pacman -Syu --noconfirm && pacman -S --noconfirm --needed ${de.pacman} tigervnc dbus ttf-dejavu xorg-xauth; " +
            "else echo NOPKG; exit 1; fi; " +
            "command -v ${de.startCmd} >/dev/null 2>&1 && command -v vncserver >/dev/null 2>&1 && echo INSTALL_OK || echo INSTALL_FAIL"

    fun installDesktopVnc(id: String) {
        if (busy) return
        busy = true
        vncLog.clear()
        val de = desktop
        status = "Memasang ${de.label} + VNC di $id… (unduhan ±300 MB, bisa 5–15 menit — jangan tutup aplikasi)"
        thread {
            if (!ensureMounted(id)) {
                status = "Gagal mount chroot."
                busy = false
                return@thread
            }
            val r = "$LINUX_BASE/$id"
            val res = rootLongLinux(Root.chrootCmd(r, desktopInstallInner(de)), 900)
            res.out.lines().filter { it.isNotBlank() }.takeLast(60).forEach { vncLog.add(it) }
            if (!res.out.contains("INSTALL_OK")) {
                status = if (res.out.contains("NOPKG")) "Manajer paket distro ini tidak dikenali (butuh apt/apk/pacman)."
                else "Pemasangan ${de.label}+VNC gagal — lihat log di kartu Desktop."
                busy = false
                refresh()
                return@thread
            }
            val setup = Root.sh(Root.chrootCmd(r, vncSetupInner(vncPasswordClean(), de.startCmd)))
            desktopInstalled = true
            status = if (setup.out.contains("SETUP_OK")) "${de.label} + VNC terpasang. Ketuk \"Jalankan VNC\" untuk memulai desktop."
            else "${de.label} terpasang, tetapi pengaturan VNC gagal.\n${setup.out.take(300)}"
            busy = false
            refresh()
        }
    }

    /** Ambil diagnostik + log sesi TigerVNC dari dalam chroot ke area log (bisa disalin). */
    fun fetchVncDiag(id: String) {
        val r = "$LINUX_BASE/$id"
        val inner = "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME=/root; " +
            "echo '=== Diagnostik VNC ==='; " +
            "echo -n 'hostname: '; hostname 2>&1; " +
            "echo '--- /etc/hosts ---'; cat /etc/hosts 2>&1; " +
            "echo '--- biner ---'; for b in vncserver vncsession Xvnc xauth ${desktop.startCmd}; do command -v \$b || echo \"\$b: TIDAK ADA\"; done; " +
            "echo '--- /root/.config/tigervnc ---'; ls -la /root/.config/tigervnc 2>&1; " +
            "echo '--- /root/.vnc ---'; ls -la /root/.vnc 2>&1; " +
            "echo '--- log sesi (80 baris terakhir) ---'; tail -n 80 /root/.config/tigervnc/*.log /root/.vnc/*.log 2>&1; " +
            "echo '--- /tmp/xvnc.log ---'; cat /tmp/xvnc.log 2>&1; " +
            "echo '--- /tmp/xstartup.log ---'; cat /tmp/xstartup.log 2>&1; " +
            "echo '--- proses Xvnc ---'; ps aux 2>/dev/null | grep -i xvnc | grep -v grep || echo '(tidak ada Xvnc berjalan)'"
        val res = Root.sh(Root.chrootCmd(r, inner))
        res.out.lines().filter { it.isNotBlank() }.forEach { vncLog.add(it) }
        while (vncLog.size > 400) vncLog.removeAt(0)
    }

    fun startVnc(id: String) {
        if (busy) return
        busy = true
        thread {
            if (!ensureMounted(id)) {
                status = "Gagal mount chroot."
                busy = false
                return@thread
            }
            val r = "$LINUX_BASE/$id"
            Root.sh(Root.chrootCmd(r, vncSetupInner(vncPasswordClean(), desktop.startCmd)))
            val inner = "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME=/root DISPLAY=:1; " +
                "vncsession -kill :1 >/dev/null 2>&1; vncserver -kill :1 >/dev/null 2>&1; pkill -x Xvnc >/dev/null 2>&1; " +
                "pkill -x xfce4-session >/dev/null 2>&1; pkill -x xfwm4 >/dev/null 2>&1; pkill -x xfdesktop >/dev/null 2>&1; pkill -x xfce4-panel >/dev/null 2>&1; " +
                "pkill -x lxqt-session >/dev/null 2>&1; pkill -x mate-session >/dev/null 2>&1; pkill -x openbox >/dev/null 2>&1; sleep 1; " +
                "rm -f /tmp/.X1-lock /tmp/.X11-unix/X1; " +
                "if command -v Xvnc >/dev/null 2>&1; then " +
                "nohup Xvnc :1 -geometry 1280x720 -depth 24 -rfbauth /root/.config/tigervnc/passwd -localhost no >/tmp/xvnc.log 2>&1 & " +
                "sleep 2; nohup /root/.config/tigervnc/xstartup >/tmp/xstartup.log 2>&1 & sleep 1; echo XVNC_STARTED; " +
                "elif command -v vncsession >/dev/null 2>&1; then vncsession root :1; " +
                "else vncserver :1 -geometry 1280x720 -depth 24 -localhost no; fi"
            val res = Root.sh(Root.chrootCmd(r, inner))
            res.out.lines().filter { it.isNotBlank() }.takeLast(20).forEach { vncLog.add(it) }
            Thread.sleep(2000)
            vncOn = Root.sh("ss -tln 2>/dev/null | grep -q ':5901 ' && echo 1 || echo 0").out.trim() == "1"
            if (!vncOn) fetchVncDiag(id)
            status = if (vncOn) "VNC berjalan di port 5901. Sambungkan aplikasi VNC Viewer ke ${deviceIp.ifBlank { "<IP HP>" }}:5901 dengan kata sandi \"${vncPasswordClean()}\"."
            else "VNC gagal dimulai — penyebabnya ada di log di bawah (bisa disalin)."
            busy = false
        }
    }

    fun stopVnc(id: String) {
        if (busy) return
        busy = true
        thread {
            val r = "$LINUX_BASE/$id"
            Root.sh(Root.chrootCmd(r, "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME=/root; vncsession -kill :1 >/dev/null 2>&1; vncserver -kill :1 >/dev/null 2>&1; pkill -x Xvnc 2>/dev/null; pkill -x xfce4-session 2>/dev/null; pkill -x xfwm4 2>/dev/null; pkill -x xfdesktop 2>/dev/null; pkill -x xfce4-panel 2>/dev/null; pkill -x lxqt-session 2>/dev/null; pkill -x mate-session 2>/dev/null; pkill -x openbox 2>/dev/null; echo ok"))
            vncOn = Root.sh("ss -tln 2>/dev/null | grep -q ':5901 ' && echo 1 || echo 0").out.trim() == "1"
            status = "VNC dihentikan."
            busy = false
        }
    }

    fun extractAndSetup(id: String, displayName: String, tarFile: File, xz: Boolean): Boolean {
        val r = "$LINUX_BASE/$id"
        val tarCmd = findTar()
        val extractScript = """
            mkdir -p $r
            $tarCmd -xf ${Root.quote(tarFile.absolutePath)} -C $r || exit 1
            if [ ! -d $r/bin ] && [ ! -d $r/usr ]; then
              D=${'$'}(ls $r | head -n1)
              if [ -n "${'$'}D" ] && [ -d "$r/${'$'}D" ]; then
                mv $r/${'$'}D/* $r/ 2>/dev/null
                mv $r/${'$'}D/.[!.]* $r/ 2>/dev/null
                rmdir $r/${'$'}D 2>/dev/null
              fi
            fi
            printf '%s' ${Root.quote(displayName)} > $r/.mora-distro-name
            mkdir -p $r/sdcard $r/dev/shm
            printf 'nameserver 8.8.8.8\nnameserver 1.1.1.1\n' > $r/etc/resolv.conf 2>/dev/null
            echo OK
        """.trimIndent()
        val res = rootLongLinux(extractScript, 900)
        return res.ok && res.out.contains("OK")
    }

    fun installCatalog(cat: DistroCatalog) {
        if (busy) return
        busy = true
        progress = 0
        status = "Mengunduh ${cat.name}…"
        Store.logTerminal("$ pasang distro ${cat.name} (${cat.id})")
        Store.logTerminal("Mengunduh rootfs dari ${cat.url} …")
        thread {
            try {
                val dir = context.getExternalFilesDir(null) ?: context.filesDir
                val dl = File(dir, "mora_rootfs_${cat.id}.tar" + if (cat.xz) ".xz" else ".gz")
                if (!downloadFile(cat.url, dl) { p -> progress = p }) {
                    status = "Unduhan ${cat.name} gagal."
                    Store.logTerminal("Unduhan ${cat.name} gagal.")
                    busy = false; progress = -1
                    return@thread
                }
                status = "Mengekstrak ${cat.name}…"
                Store.logTerminal("Unduhan selesai (${dl.length() / (1024 * 1024)} MB). Mengekstrak…")
                progress = -1
                val tarFile: File
                if (cat.xz) {
                    val xzBin = findXz()
                    if (xzBin.isBlank()) {
                        status = "Alat xz tidak ditemukan di perangkat (butuh busybox dengan xz). Pasang modul busybox, atau pilih distro .tar.gz."
                        busy = false
                        return@thread
                    }
                    tarFile = File(dir, "mora_rootfs_${cat.id}.tar")
                    val dr = rootLongLinux("$xzBin -dc " + Root.quote(dl.absolutePath) + " > " + Root.quote(tarFile.absolutePath), 900)
                    if (!dr.ok) {
                        status = "Dekompresi xz gagal (kode ${dr.code})."
                        busy = false
                        return@thread
                    }
                } else {
                    tarFile = File(dir, "mora_rootfs_${cat.id}.tar")
                    GZIPInputStream(FileInputStream(dl)).use { input ->
                        FileOutputStream(tarFile).use { out -> input.copyTo(out, 1 shl 16) }
                    }
                }
                if (extractAndSetup(cat.id, cat.name, tarFile, cat.xz)) {
                    selected = cat.id
                    if (cat.withDesktop) {
                        status = "${cat.name}: rootfs terpasang. Memasang desktop XFCE + VNC… (unduhan ±300 MB, bisa 5–15 menit — jangan tutup aplikasi)"
                        Store.logTerminal("Memasang desktop XFCE + VNC di ${cat.id}…")
                        if (ensureMounted(cat.id)) {
                            val r = "$LINUX_BASE/${cat.id}"
                            val de = DESKTOPS[0]
                            val res = rootLongLinux(Root.chrootCmd(r, desktopInstallInner(de)), 900)
                            res.out.lines().filter { it.isNotBlank() }.takeLast(40).forEach { Store.logTerminal(it) }
                            if (res.out.contains("INSTALL_OK")) {
                                val setup = Root.sh(Root.chrootCmd(r, vncSetupInner(vncPasswordClean(), de.startCmd)))
                                desktopInstalled = true
                                status = if (setup.out.contains("SETUP_OK")) "${cat.name} siap pakai. Ketuk \"Jalankan VNC\" di kartu Desktop untuk membuka XFCE."
                                else "${cat.name}: desktop terpasang, pengaturan VNC gagal.\n${setup.out.take(300)}"
                                Store.logTerminal("${cat.name} siap pakai (XFCE + VNC).")
                            } else {
                                status = "${cat.name}: rootfs terpasang, tetapi pemasangan desktop gagal — coba lagi dari kartu Desktop + VNC."
                                Store.logTerminal("Pemasangan desktop ${cat.id} gagal.")
                            }
                        } else {
                            status = "${cat.name}: rootfs terpasang, gagal mount untuk pemasangan desktop."
                        }
                    } else {
                        status = "${cat.name} terpasang. Pilih distro lalu jalankan perintah di Shell Linux."
                        Store.logTerminal("${cat.name} terpasang di /data/local/mora-linux/${cat.id}.")
                    }
                } else {
                    status = "Ekstrak ${cat.name} gagal."
                    Store.logTerminal("Ekstrak ${cat.name} gagal.")
                }
                dl.delete(); tarFile.delete()
            } catch (e: Exception) {
                status = "Pasang gagal: ${e.message}"
            }
            busy = false
            progress = -1
            installed = scanInstalled()
        }
    }

    fun installImport() {
        val uri = importUri ?: return
        val id = importId.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "-").ifBlank { "custom" }
        if (busy) return
        busy = true
        status = "Menyiapkan rootfs impor…"
        thread {
            try {
                val dir = context.getExternalFilesDir(null) ?: context.filesDir
                val isXz = importName.endsWith(".xz", ignoreCase = true)
                val src = File(dir, "mora_import_src")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(src).use { out -> input.copyTo(out, 1 shl 16) }
                } ?: throw IllegalStateException("Berkas tidak bisa dibaca")
                val tarFile = File(dir, "mora_import.tar")
                if (isXz) {
                    val xzBin = findXz()
                    if (xzBin.isBlank()) {
                        status = "Alat xz tidak ditemukan di perangkat (butuh busybox dengan xz)."
                        busy = false
                        return@thread
                    }
                    val dr = rootLongLinux("$xzBin -dc " + Root.quote(src.absolutePath) + " > " + Root.quote(tarFile.absolutePath), 900)
                    if (!dr.ok) { status = "Dekompresi xz gagal."; busy = false; return@thread }
                } else if (importName.endsWith(".gz", ignoreCase = true) || importName.endsWith(".tgz", ignoreCase = true)) {
                    GZIPInputStream(FileInputStream(src)).use { input ->
                        FileOutputStream(tarFile).use { out -> input.copyTo(out, 1 shl 16) }
                    }
                } else {
                    src.copyTo(tarFile, overwrite = true)
                }
                status = "Mengekstrak rootfs \"$id\"…"
                if (extractAndSetup(id, id, tarFile, isXz)) {
                    status = "Rootfs \"$id\" terpasang."
                    selected = id
                } else {
                    status = "Ekstrak rootfs impor gagal."
                }
                src.delete(); tarFile.delete()
            } catch (e: Exception) {
                status = "Impor gagal: ${e.message}"
            }
            busy = false
            installed = scanInstalled()
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        PageIntro(
            "Linux (chroot)",
            "Jalankan distro Linux sungguhan di atas kernel Android lewat chroot — kecepatan native, bukan emulasi. systemd umumnya tidak jalan; layanan dijalankan manual."
        )

        if (rootOk == false) {
            MoraCard {
                Text("Root tidak tersedia", fontWeight = FontWeight.Bold)
                Text(
                    "Chroot butuh root (KernelSU/Magisk) untuk mount dan masuk ke rootfs Linux.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            return@Column
        }

        // ---------- Distro terpasang ----------
        MoraCard {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Distro terpasang", fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { refresh() }, enabled = !busy) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Muat ulang")
                }
            }
            if (installed.isEmpty()) {
                Text(
                    "Belum ada distro. Pasang dari katalog di bawah atau impor rootfs sendiri.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            installed.forEach { d ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(d.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(
                            "%.0f MB · %s".format(d.sizeKb / 1024.0, if (d.mounted) "ter-mount" else "belum mount"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = { selected = d.id; cwd = "/root" }, enabled = !busy) {
                        Text(if (selected == d.id) "Terpilih" else "Pilih")
                    }
                    TextButton(onClick = { confirm = "delete:${d.id}" }, enabled = !busy) { Text("Hapus") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        busy = true
                        thread {
                            Root.sh(mountScript("$LINUX_BASE/${d.id}"))
                            busy = false
                            installed = scanInstalled()
                        }
                    }, enabled = !busy && !d.mounted) { Text("Mount") }
                    OutlinedButton(onClick = {
                        busy = true
                        thread {
                            Root.sh(unmountScript("$LINUX_BASE/${d.id}"))
                            busy = false
                            installed = scanInstalled()
                        }
                    }, enabled = !busy && d.mounted) { Text("Unmount") }
                }
            }
        }

        // ---------- Shell ----------
        selected?.let { selId ->
            MoraCard {
                Text("Shell Linux — $selId", fontWeight = FontWeight.Bold)
                Text(
                    "Direktori: $cwd · /sdcard HP terhubung di dalam chroot sebagai /sdcard.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (shellLog.isNotEmpty()) {
                    SelectionContainer {
                        Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                            shellLog.forEach { line ->
                                Text(line, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("uname -a", "cat /etc/os-release", "df -h", "ls /").forEach { q ->
                        FilterChip(selected = false, onClick = { runShell(selId, q) }, label = { Text(q) }, enabled = !busy)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = cmdInput,
                        onValueChange = { cmdInput = it },
                        label = { Text("Perintah Linux") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        if (cmdInput.isNotBlank()) {
                            val c = cmdInput.trim()
                            cmdInput = ""
                            runShell(selId, c)
                        }
                    }, enabled = !busy && cmdInput.isNotBlank()) { Text("Jalankan") }
                }
                if (shellLog.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString(shellLog.joinToString("\n")))
                            Store.message = "Log shell disalin"
                        }) { Text("Salin log") }
                        TextButton(onClick = { shellLog.clear() }) { Text("Bersihkan") }
                    }
                }
            }

            // ---------- Software Center ----------
            MoraCard {
                Text("Software Center — $selId", fontWeight = FontWeight.Bold)
                Text(
                    "Pasang paket populer 1-klik lewat ${pmFor(selId)}. Output tampil di log Shell di atas.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SOFT_PRESETS.forEach { p ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(p.desc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(
                            onClick = { runShell(selId, installCmd(pmFor(selId), p.pkgs(pmFor(selId)))) },
                            enabled = !busy
                        ) { Text("Pasang") }
                    }
                }
            }

            // ---------- Layanan ----------
            MoraCard {
                Text("Layanan — $selId", fontWeight = FontWeight.Bold)
                StatusChip(
                    text = if (sshOn) "SSH aktif (port 8022)" else "SSH mati",
                    container = if (sshOn) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                    content = if (sshOn) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer
                )
                if (sshOn && deviceIp.isNotBlank()) {
                    Text("Sambungkan dari PC: ssh root@$deviceIp -p 8022", style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                }
                Text(
                    "SSH memakai sshd/dropbear di dalam distro. Jika belum terpasang: Debian/Ubuntu \"apt install openssh-server\", Alpine \"apk add openssh\", Arch \"pacman -S openssh\". Atur kata sandi root dulu dengan perintah passwd di shell.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        busy = true
                        thread {
                            if (ensureMounted(selId)) {
                                val r = "$LINUX_BASE/$selId"
                                val res = Root.sh(
                                    Root.chrootCmd(r, 
                                        "mkdir -p /run/sshd /var/run/sshd; ssh-keygen -A 2>/dev/null; " +
                                            "if [ -x /usr/sbin/sshd ]; then /usr/sbin/sshd -p 8022; echo SSHD_OK; " +
                                            "elif command -v dropbear >/dev/null 2>&1; then dropbear -p 8022 -R; echo DROPBEAR_OK; " +
                                            "else echo NOSSHD; fi"
                                    )
                                )
                                status = when {
                                    res.out.contains("SSHD_OK") || res.out.contains("DROPBEAR_OK") -> "SSH dinyalakan di port 8022."
                                    res.out.contains("NOSSHD") -> "sshd/dropbear tidak ditemukan di distro ini — pasang dulu lewat shell."
                                    else -> "Gagal menyalakan SSH.\n${res.out.take(300)}"
                                }
                            }
                            busy = false
                            refresh()
                        }
                    }, enabled = !busy && !sshOn) { Text("Nyalakan SSH") }
                    OutlinedButton(onClick = {
                        busy = true
                        thread {
                            val r = "$LINUX_BASE/$selId"
                            Root.sh(Root.chrootCmd(r, "pkill -x sshd; pkill -x dropbear; killall sshd dropbear 2>/dev/null; echo ok"))
                            busy = false
                            refresh()
                        }
                    }, enabled = !busy && sshOn) { Text("Matikan SSH") }
                }
            }

            // ---------- Monitor Kontainer ----------
            MoraCard {
                Text("Monitor Kontainer — $selId", fontWeight = FontWeight.Bold)
                val dist = installed.firstOrNull { it.id == selId }
                Text(
                    "Storage: ${"%.0f MB".format((dist?.sizeKb ?: 0) / 1024.0)} · ${if (dist?.mounted == true) "ter-mount" else "belum mount"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = { refreshMonitor(selId) },
                    enabled = !busyMonitor,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (busyMonitor) "Memuat…" else "Muat proses & port") }
                if (monitorPorts.isNotEmpty()) {
                    Text("Port TCP yang mendengarkan:", style = MaterialTheme.typography.bodySmall)
                    monitorPorts.forEach { port ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "127.0.0.1:$port",
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:$port"))) }
                            }) { Text("Buka di browser") }
                        }
                    }
                }
                if (monitorText.isNotBlank()) {
                    SelectionContainer {
                        Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                            monitorText.lines().forEach { line ->
                                Text(line, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            }

            // ---------- Perintah mora-* ----------
            MoraCard {
                Text("Perintah mora-* — $selId", fontWeight = FontWeight.Bold)
                Text(
                    "Perintah shell di dalam distro yang mengendalikan Android lewat Mora Shield (jembatan berkas /sdcard/MoraBridge). Pasang sekali, lalu pakai dari Shell Linux atau skrip otomatisasi.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    "mora-notify \"teks\" · mora-torch on|off · mora-battery · mora-clip set \"teks\" / get · mora-say \"teks\" · mora-help",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace
                )
                Button(onClick = { installBridgeScripts(selId) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text("Pasang perintah mora-*")
                }
            }

            // ---------- Otomatisasi ----------
            MoraCard {
                Text("Otomatisasi", fontWeight = FontWeight.Bold)
                Text(
                    "Jalankan perintah shell di distro terpilih saat kejadian perangkat terjadi. Aturan jam memakai alarm (bisa terlambat saat Doze). Pemicu notifikasi butuh akses notifikasi Mora Shield aktif.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (autoRules.isEmpty()) {
                    Text(
                        "Belum ada aturan.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                autoRules.forEach { rule ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(rule.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${Automation.triggerLabel(rule.trigger)}${if (rule.param.isNotBlank()) " (${rule.param})" else ""} · ${rule.distro}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                rule.command,
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(rule.enabled, { on ->
                            autoRules = autoRules.map { if (it.id == rule.id) it.copy(enabled = on) else it }
                            Automation.save(context, autoRules)
                            Automation.rescheduleAlarms(context)
                        })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            Automation.runRule(rule)
                            status = "Aturan \"${rule.name}\" dijalankan."
                        }) { Text("Jalankan sekarang") }
                        TextButton(onClick = {
                            autoRules = autoRules.filter { it.id != rule.id }
                            Automation.save(context, autoRules)
                            Automation.rescheduleAlarms(context)
                        }) { Text("Hapus") }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Text("Tambah aturan (distro: $selId)", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(ruleName, { ruleName = it }, label = { Text("Nama aturan") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Automation.TRIGGERS.forEach { (id, label) ->
                        FilterChip(ruleTrigger == id, { ruleTrigger = id }, { Text(label) })
                    }
                }
                if (ruleTrigger == "time") {
                    OutlinedTextField(ruleParam, { ruleParam = it }, label = { Text("Jam (HH:MM)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                } else if (ruleTrigger == "notif") {
                    OutlinedTextField(ruleParam, { ruleParam = it }, label = { Text("Paket mengandung (opsional, mis. whatsapp)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                OutlinedTextField(ruleCommand, { ruleCommand = it }, label = { Text("Perintah shell Linux") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(
                    onClick = {
                        val rule = AutoRule(
                            id = System.currentTimeMillis().toString(),
                            name = ruleName.ifBlank { "Aturan" },
                            trigger = ruleTrigger,
                            param = if (ruleTrigger == "time" || ruleTrigger == "notif") ruleParam.trim() else "",
                            distro = selId,
                            command = ruleCommand.trim(),
                            enabled = true
                        )
                        autoRules = autoRules + rule
                        Automation.save(context, autoRules)
                        Automation.rescheduleAlarms(context)
                        ruleName = ""
                        ruleParam = ""
                        ruleCommand = ""
                        status = "Aturan \"${rule.name}\" ditambahkan."
                    },
                    enabled = ruleCommand.isNotBlank() && (ruleTrigger != "time" || ruleParam.matches(Regex("\\d{1,2}:\\d{2}"))),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Tambah aturan") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { autoLog = Automation.readLog() }) { Text("Muat log otomatisasi") }
                    if (autoLog.isNotBlank()) {
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString(autoLog))
                            Store.message = "Log otomatisasi disalin"
                        }) { Text("Salin log") }
                    }
                }
                if (autoLog.isNotBlank()) {
                    SelectionContainer {
                        Column(Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState())) {
                            autoLog.lines().forEach { line ->
                                Text(line, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            }

            // ---------- Perintah Kustom ----------
            MoraCard {
                Text("Perintah Kustom — $selId", fontWeight = FontWeight.Bold)
                Text(
                    "Tombol perintah buatanmu sendiri yang jalan di distro terpilih. Hasilnya muncul di log Shell Linux di atas.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (customCmds.isEmpty()) {
                    Text(
                        "Belum ada perintah kustom.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                customCmds.forEach { cmd ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Button(onClick = { runShell(selId, cmd.command) }, enabled = !busy, modifier = Modifier.weight(1f)) {
                            Text(cmd.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = {
                            customCmds = customCmds.filter { it !== cmd }
                            saveCustomCmds(context, customCmds)
                        }) { Text("Hapus") }
                    }
                    Text(
                        cmd.command,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                OutlinedTextField(cmdName, { cmdName = it }, label = { Text("Nama tombol") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(cmdText, { cmdText = it }, label = { Text("Perintah shell") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Button(
                    onClick = {
                        customCmds = customCmds + CustomCmd(cmdName.ifBlank { "Perintah" }, cmdText.trim())
                        saveCustomCmds(context, customCmds)
                        cmdName = ""
                        cmdText = ""
                    },
                    enabled = cmdText.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Tambah perintah") }
            }

            // ---------- Agent AI CLI ----------
            AgentCliCard(selId, { id, cmd -> runShell(id, cmd) }, busy)

            // ---------- Layanan umum ----------
            MoraCard {
                Text("Layanan umum — $selId", fontWeight = FontWeight.Bold)
                Text(
                    "Nyalakan/matikan layanan di dalam distro (harus sudah terpasang — lihat Software Center). Status diperiksa dari proses yang berjalan.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SVC_DEFS.forEach { svc ->
                    val on = svcStatus[svc.key]
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(svc.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            StatusChip(
                                text = when (on) {
                                    true -> "Aktif"
                                    false -> "Mati"
                                    null -> "Belum diperiksa"
                                },
                                container = if (on == true) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                                content = if (on == true) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        if (on == true) {
                            OutlinedButton(onClick = { svcAction(selId, svc, false) }, enabled = !busySvc) { Text("Matikan") }
                        } else {
                            Button(onClick = { svcAction(selId, svc, true) }, enabled = !busySvc) { Text("Nyalakan") }
                        }
                    }
                }
                OutlinedButton(onClick = { refreshSvcStatus(selId) }, enabled = !busySvc, modifier = Modifier.fillMaxWidth()) {
                    Text(if (busySvc) "Memeriksa…" else "Periksa status layanan")
                }
            }

            // ---------- Nmap ----------
            MoraCard {
                Text("Nmap — $selId", fontWeight = FontWeight.Bold)
                Text(
                    "Pemindai jaringan di dalam distro. Butuh nmap terpasang (Software Center → Nmap). Hasilnya muncul di log Shell Linux di atas.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    nmapTarget, { nmapTarget = it },
                    label = { Text("Target (IP / hostname / rentang, mis. 192.168.1.0/24)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "-sn" to "Ping scan",
                        "-F" to "Port umum",
                        "-sV" to "Layanan+versi",
                        "-O" to "Deteksi OS",
                        "-p-" to "Semua port"
                    ).forEach { (flag, label) ->
                        FilterChip(nmapPreset == flag, { nmapPreset = flag }, { Text(label) })
                    }
                }
                Button(
                    onClick = { runShell(selId, "nmap $nmapPreset ${nmapTarget.trim()}") },
                    enabled = !busy && nmapTarget.isNotBlank(),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Pindai") }
            }

            // ---------- Pratinjau Web ----------
            MoraCard {
                Text("Pratinjau Web — $selId", fontWeight = FontWeight.Bold)
                Text(
                    "Buka server web yang berjalan di distro (nginx, Node, Python http.server, dll.) langsung di aplikasi.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("80", "8080", "3000", "8000", "5000").forEach { p ->
                        FilterChip(webPort == p, { webPort = p }, { Text(p) })
                    }
                }
                OutlinedTextField(
                    webPort, { webPort = it.filter { c -> c.isDigit() } },
                    label = { Text("Port") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { webOpen = true }, enabled = webPort.isNotBlank()) { Text("Buka pratinjau") }
                    if (webOpen) {
                        OutlinedButton(onClick = { webOpen = false }) { Text("Tutup") }
                    }
                }
                if (webOpen) {
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                webViewClient = WebViewClient()
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                loadUrl("http://127.0.0.1:${webPort}/")
                            }
                        },
                        update = { wv ->
                            val url = "http://127.0.0.1:${webPort}/"
                            if (wv.url != url) wv.loadUrl(url)
                        },
                        modifier = Modifier.fillMaxWidth().height(420.dp)
                    )
                }
            }

            // ---------- File Browser ----------
            MoraCard {
                Text("File Browser — $selId", fontWeight = FontWeight.Bold)
                Text(
                    "Jelajahi berkas di dalam distro. Ketuk folder untuk masuk, ketuk berkas teks untuk mengedit (maks 256 KB).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        fbPath,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedButton(onClick = { fbList(selId, fbPath) }, enabled = !fbBusy) { Text("Muat") }
                }
                if (fbPath != "/") {
                    TextButton(
                        onClick = {
                            val parent = fbPath.trimEnd('/').substringBeforeLast('/').ifBlank { "/" }
                            fbList(selId, parent)
                        },
                        enabled = !fbBusy
                    ) { Text("Folder induk (..)") }
                }
                if (fbEntries.isEmpty()) {
                    Text(
                        "Ketuk Muat untuk menampilkan isi folder.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    fbEntries.forEach { entry ->
                        val isDir = entry.endsWith("/")
                        val name = entry.trimEnd('/')
                        TextButton(
                            onClick = {
                                val full = if (fbPath == "/") "/$name" else "$fbPath/$name"
                                if (isDir) fbList(selId, full) else fbOpenFile(selId, full)
                            },
                            enabled = !fbBusy,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                entry,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
            }

            fbEditPath?.let { path ->
                AlertDialog(
                    onDismissRequest = { fbEditPath = null },
                    title = { Text(path, style = MaterialTheme.typography.titleSmall, fontFamily = FontFamily.Monospace) },
                    text = {
                        OutlinedTextField(
                            fbEditText, { fbEditText = it },
                            modifier = Modifier.fillMaxWidth().height(320.dp),
                            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = { fbSaveFile(selId) }, enabled = !fbBusy) { Text("Simpan") }
                    },
                    dismissButton = {
                        TextButton(onClick = { fbEditPath = null }) { Text("Batal") }
                    }
                )
            }

            // ---------- Akselerasi GPU ----------
            GpuAccelCard(selId, ::runShell, busy)

            // ---------- Desktop + VNC ----------
            MoraCard {
                Text("Desktop + VNC — $selId", fontWeight = FontWeight.Bold)
                StatusChip(
                    text = if (vncOn) "VNC aktif (port 5901)" else if (desktopInstalled) "${desktop.label} terpasang, VNC mati" else "${desktop.label} belum terpasang",
                    container = if (vncOn) MaterialTheme.colorScheme.primaryContainer else if (desktopInstalled) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.errorContainer,
                    content = if (vncOn) MaterialTheme.colorScheme.onPrimaryContainer else if (desktopInstalled) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onErrorContainer
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    DESKTOPS.forEach { de ->
                        FilterChip(
                            selected = desktop.id == de.id,
                            onClick = { desktop = de },
                            label = { Text(de.label) },
                            enabled = !busy && !vncOn
                        )
                    }
                }
                if (vncOn && deviceIp.isNotBlank()) {
                    Text("Sambungkan VNC Viewer ke $deviceIp:5901 · kata sandi: ${vncPasswordClean()}", style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace)
                }
                OutlinedTextField(
                    value = vncPassword,
                    onValueChange = {
                        vncPassword = it
                        context.getSharedPreferences("mora_linux", Context.MODE_PRIVATE).edit().putString("vnc_password", it).apply()
                    },
                    label = { Text("Kata sandi VNC (huruf/angka, maks 8)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (busy) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!desktopInstalled) {
                        Button(onClick = { installDesktopVnc(selId) }, enabled = !busy) { Text("Pasang ${desktop.label} + VNC otomatis") }
                    } else if (!vncOn) {
                        Button(onClick = { startVnc(selId) }, enabled = !busy) { Text("Jalankan VNC") }
                    } else {
                        OutlinedButton(onClick = { stopVnc(selId) }, enabled = !busy) { Text("Hentikan VNC") }
                    }
                    if (desktopInstalled && !vncOn) {
                        TextButton(onClick = { installDesktopVnc(selId) }, enabled = !busy) { Text("Pasang ulang") }
                    }
                }
                Text(
                    "Pilih desktop: XFCE4 (seimbang), LXQt (ringan), MATE (klasik), atau Openbox (paling ringan, window manager saja). Pemasangan otomatis mengunduh desktop pilihan + TigerVNC sesuai distro (apt/apk/pacman), lalu mengatur kata sandi dan xstartup. Setelah VNC jalan, lihat desktopnya langsung di kartu Desktop Viewer di bawah ini, atau sambungkan aplikasi VNC Viewer dari perangkat lain di WiFi yang sama ke ${deviceIp.ifBlank { "<IP HP>" }}:5901.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = {
                        busy = true
                        thread { if (ensureMounted(selId)) fetchVncDiag(selId); busy = false }
                    }, enabled = !busy) { Text("Diagnostik + log sesi") }
                    if (vncLog.isNotEmpty()) {
                        TextButton(onClick = {
                            clipboard.setText(AnnotatedString(vncLog.joinToString("\n")))
                            Store.message = "Log disalin"
                        }) { Text("Salin log") }
                        TextButton(onClick = { vncLog.clear() }) { Text("Bersihkan") }
                    }
                }
                if (vncLog.isNotEmpty()) {
                    SelectionContainer {
                        Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                            vncLog.takeLast(80).forEach { line ->
                                Text(line, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
            }

            // ---------- Desktop Viewer bawaan ----------
            EmbeddedVncViewerCard()
        }

        // ---------- Katalog ----------
        MoraCard {
            Text("Pasang distro", fontWeight = FontWeight.Bold)
            if (progress >= 0) {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
                Text("Mengunduh… $progress%", style = MaterialTheme.typography.labelSmall)
            }
            CATALOG.forEach { cat ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(cat.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(cat.desc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    val already = installed.any { it.id == cat.id }
                    TextButton(onClick = { installCatalog(cat) }, enabled = !busy && !already) {
                        Text(if (already) "Terpasang" else "Pasang")
                    }
                }
            }
        }

        // ---------- Impor ----------
        MoraCard {
            Text("Impor rootfs sendiri", fontWeight = FontWeight.Bold)
            Text(
                "Berkas .tar.gz/.tgz/.tar.xz/.tar berisi rootfs Linux ARM64 (bin/, etc/, usr/ di akar arsip).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (importName.isNotBlank()) {
                Text("Berkas: $importName", style = MaterialTheme.typography.labelMedium)
            }
            OutlinedTextField(
                value = importId,
                onValueChange = { importId = it },
                label = { Text("Nama distro (id)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { importPicker.launch(arrayOf("*/*")) }, enabled = !busy) { Text("Pilih rootfs") }
                Button(onClick = { installImport() }, enabled = !busy && importUri != null) { Text("Impor & pasang") }
            }
        }

        // ---------- Backup & Restore ----------
        MoraCard {
            Text("Backup & Restore rootfs", fontWeight = FontWeight.Bold)
            Text(
                "Backup membuat arsip .tar.gz distro terpilih ke /sdcard/MoraBackup (distro di-unmount dulu). Restore menimpa distro dengan id yang sama.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Button(
                onClick = { selected?.let { backupDistro(it) } },
                enabled = !busy && selected != null,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(if (selected != null) "Backup distro \"$selected\"" else "Pilih distro untuk backup")
            }
            if (backups.isEmpty()) {
                Text(
                    "Belum ada backup.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            backups.forEach { path ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        path.substringAfterLast('/'),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { confirmRestore = path }, enabled = !busy) { Text("Restore") }
                    TextButton(onClick = {
                        busy = true
                        thread { Root.sh("rm -f " + Root.quote(path)); backups = scanBackups(); busy = false }
                    }, enabled = !busy) { Text("Hapus") }
                }
            }
        }

        status?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = { Store.requestedTab = 34 }) { Text("Lihat proses di tab Terminal") }
        Spacer(Modifier.height(8.dp))
    }

    // ---------- Dialog hapus ----------
    confirm?.let { action ->
        if (action.startsWith("delete:")) {
            val id = action.removePrefix("delete:")
            AlertDialog(
                onDismissRequest = { confirm = null },
                title = { Text("Hapus distro \"$id\"?") },
                text = { Text("Seluruh rootfs $LINUX_BASE/$id beserta isinya akan dihapus permanen. Proses di dalamnya (SSH dll.) akan berhenti.") },
                confirmButton = {
                    TextButton(onClick = {
                        confirm = null
                        busy = true
                        thread {
                            Root.sh(unmountScript("$LINUX_BASE/$id"))
                            Root.sh("rm -rf $LINUX_BASE/$id")
                            if (selected == id) selected = null
                            busy = false
                            installed = scanInstalled()
                        }
                    }) { Text("Hapus") }
                },
                dismissButton = { TextButton(onClick = { confirm = null }) { Text("Batal") } }
            )
        }
    }

    // ---------- Dialog restore ----------
    confirmRestore?.let { path ->
        val id = backupIdOf(path)
        AlertDialog(
            onDismissRequest = { confirmRestore = null },
            title = { Text("Restore distro \"$id\"?") },
            text = { Text("Isi $LINUX_BASE/$id saat ini akan dihapus dan diganti isi backup ${path.substringAfterLast('/')}. Proses di dalamnya akan berhenti.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = null
                    restoreBackup(path)
                }) { Text("Restore") }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = null }) { Text("Batal") } }
        )
    }
}
