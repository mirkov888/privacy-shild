package com.mora.shield

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlin.concurrent.thread

// =====================================================
// Kartu Agent AI CLI: pasang & jalankan agent coding
// terminal (Claude Code, Antigravity, OpenCode, Codex)
// di dalam chroot distro terpilih. Tugas dijalankan
// headless lewat Shell Linux (keluaran tampil di log
// shell + tab Terminal). Login memakai alur resmi
// masing-masing CLI (URL OAuth ditangkap dari keluaran).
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

private val URL_REGEX = Regex("https://\\S+")

@Composable
fun AgentCliCard(selId: String, runShell: (String, String) -> Unit, shellBusy: Boolean) {
    val context = LocalContext.current
    var agentKey by remember { mutableStateOf("claude") }
    val agent = AGENT_CLIS.first { it.key == agentKey }
    var statusLine by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var keyInput by remember { mutableStateOf("") }
    var keySaved by remember { mutableStateOf(false) }
    var task by remember { mutableStateOf("") }

    // Login runner
    var loginRunning by remember { mutableStateOf(false) }
    var loginProc by remember { mutableStateOf<Process?>(null) }
    var loginUrl by remember { mutableStateOf("") }
    var loginCode by remember { mutableStateOf("") }
    val loginLog = remember { mutableStateListOf<String>() }

    fun savedKey(): String =
        context.getSharedPreferences("mora_agent_keys", Context.MODE_PRIVATE).getString(agentKey, "") ?: ""

    LaunchedEffect(agentKey) {
        keySaved = savedKey().isNotBlank()
        keyInput = ""
    }

    fun checkStatus() {
        if (checking) return
        checking = true
        statusLine = "Memeriksa…"
        thread {
            val out = if (ensureMountedTerm(selId)) {
                val r = "$AGENTCLI_BASE/$selId"
                Root.sh("chroot $r /bin/sh -c " + Root.quote(PATH_PREFIX + "command -v ${agent.bin} >/dev/null 2>&1 && ${agent.bin} --version 2>&1 | head -1 || echo BELUM")).out.trim()
            } else "(gagal mount)"
            statusLine = if (out.contains("BELUM") || out.isBlank()) "Belum terpasang di $selId." else "Terpasang: ${out.lines().lastOrNull()?.trim()}"
            checking = false
        }
    }

    LaunchedEffect(selId, agentKey) { checkStatus() }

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
                    val p = ProcessBuilder("su", "-c", "chroot $r /bin/sh -c " + Root.quote(inner))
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

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    MoraCard {
        Text("Agent AI CLI — $selId", fontWeight = FontWeight.Bold)
        Text(
            "Agent coding terminal di dalam distro. Pasang, login sekali, lalu beri tugas — agent bekerja sendiri di chroot (tanpa persetujuan per perintah; gunakan hanya untuk tugas yang kamu percaya). Keluaran tampil di log Shell Linux & tab Terminal.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AGENT_CLIS.forEach { def ->
                FilterChip(agentKey == def.key, { agentKey = def.key }, { Text(def.label) })
            }
        }
        Text(agent.desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if ((agent.key == "agy" || agent.key == "claude") && (selId == "alpine" || selId == "void")) {
            Text(
                "Peringatan: $selId memakai musl — agent ini butuh glibc. Pakai Ubuntu/Debian/Fedora/Kali/Arch.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(statusLine, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { checkStatus() }, enabled = !checking) { Text("Periksa") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { runShell(selId, PATH_PREFIX + agent.installCmd) }, enabled = !shellBusy) { Text("Pasang") }
            OutlinedButton(onClick = { startLogin() }, enabled = !loginRunning) { Text("Login") }
        }
        if (agent.envKey.isNotBlank()) {
            OutlinedTextField(
                keyInput, { keyInput = it },
                label = { Text("Kunci API ${agent.envKey} (opsional, tersimpan di HP)") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                if (keySaved) {
                    Text("Kunci tersimpan.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        OutlinedTextField(
            task, { task = it },
            label = { Text("Tugas untuk ${agent.label}") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = {
                val key = savedKey()
                val envPrefix = if (agent.envKey.isNotBlank() && key.isNotBlank()) "${agent.envKey}=" + Root.quote(key) + " " else ""
                runShell(selId, PATH_PREFIX + envPrefix + agent.runCmd(task.trim()))
                task = ""
            },
            enabled = !shellBusy && task.isNotBlank(),
            modifier = Modifier.fillMaxWidth()
        ) { Text("Jalankan tugas") }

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
    var statusLine by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }

    fun checkStatus() {
        if (checking) return
        checking = true
        statusLine = "Memeriksa…"
        thread {
            val installed = if (ensureMountedTerm(selId)) {
                val r = "$AGENTCLI_BASE/$selId"
                Root.sh("chroot $r /bin/sh -c " + Root.quote(PATH_PREFIX + "command -v 9router >/dev/null 2>&1 && echo ADA || echo TIDAK")).out.contains("ADA")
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
        Text("9Router — router model lokal", fontWeight = FontWeight.Bold)
        Text(
            "Satu endpoint OpenAI-compatible (http://localhost:20128/v1) untuk semua agent di atas — atur penyedia & model dari dashboard-nya (termasuk penyedia gratis menurut proyeknya). Endpoint yang sama juga bisa dipakai di Asisten AI sebagai penyedia OpenAI-compatible.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(statusLine, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = { checkStatus() }, enabled = !checking) { Text("Periksa") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { runShell(selId, PATH_PREFIX + "npm install -g @alexmai/9router") }, enabled = !shellBusy) { Text("Pasang") }
            OutlinedButton(onClick = { runShell(selId, PATH_PREFIX + "nohup 9router --no-browser > /root/9router.log 2>&1 & sleep 2; echo 9Router dimulai") }, enabled = !shellBusy) { Text("Jalankan server") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { runShell(selId, "pkill -f 9router; echo 9Router dihentikan") }, enabled = !shellBusy) { Text("Hentikan") }
            OutlinedButton(onClick = {
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:20128"))) }
            }) { Text("Buka dashboard") }
        }
        OutlinedButton(
            onClick = { runShell(selId, PATH_PREFIX + "9router connect http://localhost:20128 --tools claude,codex,opencode") },
            enabled = !shellBusy,
            modifier = Modifier.fillMaxWidth()
        ) { Text("Hubungkan Claude/Codex/OpenCode ke 9Router") }
    }
}
