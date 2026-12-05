package com.mora.shield

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlin.concurrent.thread

// =====================================================
// Kartu Agent AI CLI: pasang & jalankan agent coding
// terminal (Claude Code, Antigravity, OpenCode, Codex,
// Hermes) di dalam chroot distro terpilih.
// Alur terpandu 3 langkah: 1 Pasang → 2 Login/kunci →
// 3 Beri tugas. Status semua agent diperiksa sekaligus.
// Tugas dijalankan headless lewat Shell Linux (keluaran
// tampil di log shell + tab Terminal).
// =====================================================

private const val AGENTCLI_BASE = "/data/local/mora-linux"
private const val PATH_PREFIX = "export PATH=\$HOME/.local/bin:\$HOME/.opencode/bin:\$PATH; "

private data class AgentCliDef(
    val key: String,
    val label: String,
    val desc: String,
    val bin: String,
    val installCmd: String,
    val loginCmd: String,
    val envKey: String,
    val runCmd: (String) -> String
)

private val AGENT_CLIS = listOf(
    AgentCliDef(
        "claude", "Claude Code",
        "Agent Anthropic. Login akun Claude atau kunci ANTHROPIC_API_KEY. Butuh distro glibc.",
        "claude",
        "curl -fsSL https://claude.ai/install.sh | bash",
        "claude setup-token",
        "ANTHROPIC_API_KEY"
    ) { task -> "claude -p " + Root.quote(task) + " --max-turns 20" },
    AgentCliDef(
        "agy", "Antigravity",
        "Agent Google (agy). Login akun Google. Butuh distro glibc (bukan Alpine/Void).",
        "agy",
        "curl -fsSL https://antigravity.google/cli/install.sh | bash",
        "agy",
        ""
    ) { task -> "agy -p " + Root.quote(task) },
    AgentCliDef(
        "opencode", "OpenCode",
        "Agent open-source, banyak penyedia model. Login lewat opencode auth login atau kunci API penyedia.",
        "opencode",
        "curl -fsSL https://opencode.ai/v2/install | bash",
        "opencode auth login",
        "OPENAI_API_KEY"
    ) { task -> "opencode run " + Root.quote(task) },
    AgentCliDef(
        "codex", "Codex",
        "Agent OpenAI. Login ChatGPT (Plus ke atas) atau kunci OPENAI_API_KEY.",
        "codex",
        "curl -fsSL https://chatgpt.com/codex/install.sh | sh",
        "codex login --device-auth",
        "OPENAI_API_KEY"
    ) { task -> "codex exec --skip-git-repo-check --sandbox workspace-write " + Root.quote(task) },
    AgentCliDef(
        "hermes", "Hermes",
        "Agent open-source Nous Research (belajar dari pengalaman, banyak penyedia model). Pemasang menyiapkan Python+Node. Butuh model konteks ≥64K.",
        "hermes",
        "curl -fsSL https://hermes-agent.nousresearch.com/install.sh | bash",
        "hermes setup",
        "OPENROUTER_API_KEY"
    ) { task -> "hermes chat -q " + Root.quote(task) }
)

private val TASK_TEMPLATES = listOf(
    "Jelaskan isi folder ini dan file pentingnya",
    "Buat script bash untuk backup folder ini",
    "Cari dan perbaiki error pada kode di folder ini",
    "Tulis README.md untuk proyek di folder ini",
    "Ringkas file terbesar di folder ini"
)

private val URL_REGEX = Regex("https://\\S+")

/** Pastikan biner prasyarat ada (rootfs dasar sering tanpa curl/npm); pasang via PM distro bila belum. */
private fun ensurePkgs(selId: String, checkBin: String, pkgs: String): String {
    val install = when (selId) {
        "alpine" -> "apk add --no-cache $pkgs"
        "arch" -> "pacman -Sy --noconfirm $pkgs"
        "fedora" -> "dnf install -y $pkgs"
        "void" -> "xbps-install -Sy $pkgs"
        else -> "apt-get -o DPkg::Lock::Timeout=180 update && apt-get -o DPkg::Lock::Timeout=180 install -y $pkgs"
    }
    return "command -v $checkBin >/dev/null 2>&1 || ($install)"
}

@Composable
private fun StatusDot(installed: Boolean?, modifier: Modifier = Modifier) {
    val color = when (installed) {
        true -> MaterialTheme.colorScheme.primary
        false -> MaterialTheme.colorScheme.onSurfaceVariant
        null -> MaterialTheme.colorScheme.outline
    }
    Box(modifier.size(10.dp).clip(CircleShape).background(color))
}

/** Keadaan kartu Agent CLI yang bertahan selama aplikasi hidup. */
private object AgentCliHolder {
    val agentKey = mutableStateOf("claude")
    val statuses = mutableStateMapOf<String, String>()
    val checkingAll = mutableStateOf(false)
    val checkNote = mutableStateOf("")
    val keyInput = mutableStateOf("")
    val keySaved = mutableStateOf(false)
    val task = mutableStateOf("")
    val recentTasks = mutableStateListOf<String>()
    val loginRunning = mutableStateOf(false)
    val loginProc = mutableStateOf<Process?>(null)
    val loginUrl = mutableStateOf("")
    val loginCode = mutableStateOf("")
    val loginLog = mutableStateListOf<String>()
    val routerStatusLine = mutableStateOf("")
    val routerChecking = mutableStateOf(false)
    val routerServerUp = mutableStateOf<Boolean?>(null)
    val routerInstalled = mutableStateOf(false)
}

@Composable
fun AgentCliCard(selId: String, runShell: (String, String) -> Unit, shellBusy: Boolean) {
    val context = LocalContext.current
    var agentKey by AgentCliHolder.agentKey
    val agent = AGENT_CLIS.first { it.key == agentKey }
    // status per agent: null = belum diperiksa, "" = belum terpasang, selain itu = teks versi
    val statuses = AgentCliHolder.statuses
    var checkingAll by AgentCliHolder.checkingAll
    var checkNote by AgentCliHolder.checkNote
    var keyInput by AgentCliHolder.keyInput
    var keySaved by AgentCliHolder.keySaved
    var task by AgentCliHolder.task
    var workDir by remember {
        mutableStateOf(
            context.getSharedPreferences("mora_agent_tasks", Context.MODE_PRIVATE).getString("workdir", "/root") ?: "/root"
        )
    }
    val recentTasks = AgentCliHolder.recentTasks

    // Login runner
    var loginRunning by AgentCliHolder.loginRunning
    var loginProc by AgentCliHolder.loginProc
    var loginUrl by AgentCliHolder.loginUrl
    var loginCode by AgentCliHolder.loginCode
    val loginLog = AgentCliHolder.loginLog

    fun savedKey(): String =
        context.getSharedPreferences("mora_agent_keys", Context.MODE_PRIVATE).getString(agentKey, "") ?: ""

    fun loadRecent() {
        recentTasks.clear()
        val raw = context.getSharedPreferences("mora_agent_tasks", Context.MODE_PRIVATE).getString(agentKey, "") ?: ""
        recentTasks.addAll(raw.lines().filter { it.isNotBlank() })
    }

    fun saveRecent(t: String) {
        val list = (listOf(t) + recentTasks.filter { it != t }).take(8)
        context.getSharedPreferences("mora_agent_tasks", Context.MODE_PRIVATE)
            .edit().putString(agentKey, list.joinToString("\n")).apply()
        recentTasks.clear()
        recentTasks.addAll(list)
    }

    LaunchedEffect(agentKey) {
        keySaved = savedKey().isNotBlank()
        keyInput = ""
        loadRecent()
    }

    fun checkAll() {
        if (checkingAll) return
        checkingAll = true
        checkNote = "Memeriksa semua agent di $selId…"
        thread {
            if (!ensureMountedTerm(selId)) {
                checkNote = "Gagal mount chroot."
                checkingAll = false
                return@thread
            }
            val r = "$AGENTCLI_BASE/$selId"
            val bins = AGENT_CLIS.joinToString(" ") { it.bin }
            val script = PATH_PREFIX +
                "for b in $bins; do if command -v \$b >/dev/null 2>&1; then echo \"\$b|\"\$(\$b --version 2>&1 | head -1); else echo \"\$b|BELUM\"; fi; done"
            val out = Root.sh(Root.chrootCmd(r, script)).out
            out.lines().forEach { line ->
                val parts = line.split("|", limit = 2)
                if (parts.size == 2) {
                    val bin = parts[0].trim()
                    val ver = parts[1].trim()
                    AGENT_CLIS.firstOrNull { it.bin == bin }?.let { def ->
                        statuses[def.key] = if (ver == "BELUM" || ver.isBlank()) "" else ver
                    }
                }
            }
            val installedCount = statuses.values.count { it.isNotBlank() }
            checkNote = "$installedCount dari ${AGENT_CLIS.size} agent terpasang di $selId."
            checkingAll = false
        }
    }

    LaunchedEffect(selId) { checkAll() }

    fun startLogin() {
        if (loginRunning) return
        loginRunning = true
        loginUrl = ""
        loginLog.clear()
        loginLog.add("$ ${agent.loginCmd}")
        thread {
            try {
                if (!ensureMountedTerm(selId)) {
                    loginLog.add("Gagal mount chroot.")
                } else {
                    val r = "$AGENTCLI_BASE/$selId"
                    val inner = PATH_PREFIX + "export HOME=/root TERM=xterm; cd /root 2>/dev/null; " + agent.loginCmd
                    val p = ProcessBuilder("su", "-c", Root.chrootCmd(r, inner))
                        .redirectErrorStream(true).start()
                    loginProc = p
                    p.inputStream.bufferedReader().forEachLine { line ->
                        loginLog.add(line)
                        if (loginUrl.isBlank()) {
                            URL_REGEX.find(line)?.let { loginUrl = it.value.trimEnd('.', ')', ']') }
                        }
                    }
                    p.waitFor()
                    loginLog.add("(proses login selesai)")
                }
            } catch (e: Exception) {
                loginLog.add("(gagal: ${e.message})")
            }
            loginProc = null
            loginRunning = false
        }
    }

    val installed = statuses[agentKey]?.isNotBlank() == true

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        MoraCard {
            SectionHeader("Agent AI CLI — $selId", "3 langkah: pasang → login/kunci → beri tugas")
            Text(
                "Agent bekerja sendiri di chroot (tanpa persetujuan per perintah; gunakan hanya untuk tugas yang kamu percaya). Keluaran tampil di log Shell Linux & tab Terminal.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(checkNote, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { checkAll() }, enabled = !checkingAll) { Text("Periksa semua") }
            }
            AGENT_CLIS.forEach { def ->
                val st = statuses[def.key]
                val isInstalled = st?.isNotBlank() == true
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (agentKey == def.key) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
                        )
                        .clickable { agentKey = def.key }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    StatusDot(if (st == null) null else isInstalled)
                    Column(Modifier.weight(1f)) {
                        Text(def.label, fontWeight = FontWeight.Bold)
                        Text(
                            when {
                                st == null -> "Belum diperiksa"
                                isInstalled -> st
                                else -> "Belum terpasang"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    if (isInstalled) StatusChip("Terpasang")
                }
            }
        }

        MoraCard {
            SectionHeader(agent.label, agent.desc)
            if ((agent.key == "agy" || agent.key == "claude") && (selId == "alpine" || selId == "void")) {
                Text(
                    "Peringatan: $selId memakai musl — agent ini butuh glibc. Pakai Ubuntu/Debian/Fedora/Kali/Arch.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Text("1 · Pasang", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = { runShell(selId, PATH_PREFIX + ensurePkgs(selId, "curl", "curl bash ca-certificates") + "; " + agent.installCmd) },
                    enabled = !shellBusy && !installed
                ) { Text(if (installed) "Sudah terpasang" else "Pasang ${agent.label}") }
                if (installed) {
                    OutlinedButton(onClick = { runShell(selId, PATH_PREFIX + ensurePkgs(selId, "curl", "curl bash ca-certificates") + "; " + agent.installCmd) }, enabled = !shellBusy) {
                        Text("Pasang ulang / perbarui")
                    }
                }
            }

            Text("2 · Login atau kunci API", fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { startLogin() }, enabled = !loginRunning) { Text("Login") }
                if (keySaved) StatusChip("Kunci tersimpan")
            }
            if (agent.envKey.isNotBlank()) {
                OutlinedTextField(
                    keyInput, { keyInput = it },
                    label = { Text("Kunci API ${agent.envKey} (opsional, tersimpan di HP)") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        context.getSharedPreferences("mora_agent_keys", Context.MODE_PRIVATE)
                            .edit().putString(agentKey, keyInput.trim()).apply()
                        keySaved = keyInput.isNotBlank()
                        keyInput = ""
                        Store.message = "Kunci ${agent.label} disimpan"
                    },
                    enabled = keyInput.isNotBlank()
                ) { Text("Simpan kunci") }
            }

            if (loginLog.isNotEmpty()) {
                Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                    SelectionContainer {
                        Column {
                            loginLog.forEach { line ->
                                Text(line, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                            }
                        }
                    }
                }
                if (loginUrl.isNotBlank()) {
                    Button(onClick = {
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(loginUrl))) }
                    }) { Text("Buka URL login") }
                }
                if (loginRunning) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            loginCode, { loginCode = it },
                            label = { Text("Kode login (jika diminta)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedButton(onClick = {
                            try {
                                loginProc?.outputStream?.write((loginCode.trim() + "\n").toByteArray())
                                loginProc?.outputStream?.flush()
                                loginCode = ""
                            } catch (_: Exception) {
                            }
                        }) { Text("Kirim kode") }
                        OutlinedButton(onClick = { loginProc?.destroy() }) { Text("Berhenti") }
                    }
                }
            }

            Text("3 · Beri tugas", fontWeight = FontWeight.Bold)
            OutlinedTextField(
                workDir, {
                    workDir = it
                    context.getSharedPreferences("mora_agent_tasks", Context.MODE_PRIVATE)
                        .edit().putString("workdir", it).apply()
                },
                label = { Text("Folder kerja di chroot") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TASK_TEMPLATES.forEach { tpl ->
                    FilterChip(false, { task = tpl }, { Text(tpl) })
                }
            }
            OutlinedTextField(
                task, { task = it },
                label = { Text("Tugas untuk ${agent.label}") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    val t = task.trim()
                    val key = savedKey()
                    val envPrefix = if (agent.envKey.isNotBlank() && key.isNotBlank()) "${agent.envKey}=" + Root.quote(key) + " " else ""
                    val cdPrefix = "cd " + Root.quote(workDir.ifBlank { "/root" }) + " 2>/dev/null; "
                    runShell(selId, PATH_PREFIX + cdPrefix + envPrefix + agent.runCmd(t))
                    saveRecent(t)
                    task = ""
                },
                enabled = !shellBusy && task.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("Jalankan tugas") }
            if (recentTasks.isNotEmpty()) {
                Text("Tugas terakhir (ketuk untuk pakai lagi):", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    recentTasks.forEach { rt ->
                        FilterChip(false, { task = rt }, { Text(if (rt.length > 40) rt.take(40) + "…" else rt) })
                    }
                }
            }
        }

        RouterCard(selId, runShell, shellBusy)
    }
}

// =====================================================
// Kartu 9Router: router model lokal (satu endpoint
// OpenAI-compatible http://localhost:20128/v1 untuk
// semua agent; dashboard untuk mengatur penyedia).
// =====================================================

@Composable
private fun RouterCard(selId: String, runShell: (String, String) -> Unit, shellBusy: Boolean) {
    val context = LocalContext.current
    var statusLine by AgentCliHolder.routerStatusLine
    var checking by AgentCliHolder.routerChecking
    var serverUp by AgentCliHolder.routerServerUp
    var routerInstalled by AgentCliHolder.routerInstalled

    fun checkStatus() {
        if (checking) return
        checking = true
        statusLine = "Memeriksa…"
        thread {
            val installed = if (ensureMountedTerm(selId)) {
                val r = "$AGENTCLI_BASE/$selId"
                Root.sh(Root.chrootCmd(r, PATH_PREFIX + "command -v 9router >/dev/null 2>&1 && echo ADA || echo TIDAK")).out.contains("ADA")
            } else false
            var running = false
            try {
                val conn = java.net.URL("http://127.0.0.1:20128/api/health").openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 2500
                conn.readTimeout = 2500
                running = conn.responseCode in 200..499
                conn.disconnect()
            } catch (_: Exception) {
            }
            routerInstalled = installed
            serverUp = running
            statusLine = when {
                running -> "Server berjalan di port 20128."
                installed -> "Terpasang, server belum jalan."
                else -> "Belum terpasang di $selId (butuh Node.js)."
            }
            checking = false
        }
    }

    LaunchedEffect(selId) { checkStatus() }

    MoraCard {
        SectionHeader("9Router — router model lokal", "Satu endpoint untuk semua agent: http://localhost:20128/v1")
        Text(
            "Atur penyedia & model dari dashboard-nya (termasuk penyedia gratis menurut proyeknya). Endpoint yang sama juga bisa dipakai di Asisten AI sebagai penyedia OpenAI-compatible.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            StatusDot(serverUp)
            Text(statusLine, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { checkStatus() }, enabled = !checking) { Text("Periksa") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = { runShell(selId, PATH_PREFIX + ensurePkgs(selId, "npm", "nodejs npm") + "; npm install -g @alexmai/9router") },
                enabled = !shellBusy && !routerInstalled
            ) { Text(if (routerInstalled) "Sudah terpasang" else "Pasang") }
            OutlinedButton(
                onClick = { runShell(selId, PATH_PREFIX + "nohup 9router --no-browser > /root/9router.log 2>&1 & sleep 2; echo 9Router dimulai") },
                enabled = !shellBusy
            ) { Text("Jalankan server") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { runShell(selId, "pkill -f 9router; echo 9Router dihentikan") }, enabled = !shellBusy) { Text("Hentikan") }
            OutlinedButton(onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:20128"))) }
            }) { Text("Buka dashboard") }
        }
        Text("Hubungkan agent ke 9Router:", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("claude" to "Claude", "codex" to "Codex", "opencode" to "OpenCode").forEach { (tool, label) ->
                OutlinedButton(
                    onClick = { runShell(selId, PATH_PREFIX + "9router connect http://localhost:20128 --tools $tool") },
                    enabled = !shellBusy
                ) { Text(label) }
            }
            Button(
                onClick = { runShell(selId, PATH_PREFIX + "9router connect http://localhost:20128 --tools claude,codex,opencode") },
                enabled = !shellBusy
            ) { Text("Semua") }
        }
    }
}
