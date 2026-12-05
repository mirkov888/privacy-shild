package com.mora.shield

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

// =====================================================
// Tab Agent (Asisten AI): AI mengusulkan perintah shell
// dalam blok ```bash, pengguna menyetujui, perintah
// jalan di chroot distro terpilih, hasilnya dikembalikan
// ke AI untuk langkah berikutnya. Maks 8 langkah.
// =====================================================

private const val AGENT_BASE = "/data/local/mora-linux"
private const val AGENT_MAX_STEPS = 8

private fun agentPrompt(distro: String): String =
    "Anda adalah agent Linux yang bekerja di dalam chroot distro \"$distro\" di HP Android (akses root, direktori kerja /root). " +
        "Untuk menjalankan perintah shell, tulis SATU blok kode ```bash berisi perintahnya, lalu berhenti dan tunggu hasilnya. " +
        "Jangan menulis lebih dari satu blok bash dalam satu balasan. Pengguna menyetujui setiap perintah sebelum dijalankan. " +
        "Setelah menerima pesan diawali [Hasil perintah], lanjutkan langkah berikutnya, atau beri jawaban akhir TANPA blok bash jika tugas selesai. " +
        "Jika perintah ditolak, jangan mengulang perintah yang sama. Jawab dalam Bahasa Indonesia."

private val BASH_BLOCK = Regex("```(?:bash|sh)?\\s*\\n(.*?)```", RegexOption.DOT_MATCHES_ALL)

@Composable
fun AgentTab(mode: String, provider: AiProvider, params: GenParams) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var distros by remember { mutableStateOf<List<String>>(emptyList()) }
    var selId by remember { mutableStateOf("") }
    val agentTurns = remember { mutableStateListOf<ChatTurn>() }
    var input by remember { mutableStateOf("") }
    var thinking by remember { mutableStateOf(false) }
    var streamText by remember { mutableStateOf("") }
    var pendingCmd by remember { mutableStateOf<String?>(null) }
    var steps by remember { mutableStateOf(0) }
    var agentJob by remember { mutableStateOf<Job?>(null) }
    val listState = rememberLazyListState()

    fun loadDistros() {
        scope.launch {
            val list = withContext(Dispatchers.IO) {
                Root.sh("ls $AGENT_BASE 2>/dev/null").out.lines().map { it.trim() }.filter { it.isNotBlank() }
            }
            distros = list
            if (selId.isBlank() && list.isNotEmpty()) selId = list.first()
        }
    }

    LaunchedEffect(Unit) { loadDistros() }

    LaunchedEffect(agentTurns.size, streamText) {
        val total = agentTurns.size + if (streamText.isNotBlank()) 1 else 0
        if (total > 0) listState.animateScrollToItem(total - 1)
    }

    suspend fun runInChroot(cmd: String): String = withContext(Dispatchers.IO) {
        if (!ensureMountedTerm(selId)) return@withContext "(gagal mount chroot)"
        val r = "$AGENT_BASE/$selId"
        val inner = "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME=/root TERM=xterm; cd /root 2>/dev/null; " + cmd
        val sb = StringBuilder()
        try {
            val p = ProcessBuilder("su", "-c", "chroot $r /bin/sh -c " + Root.quote(inner))
                .redirectErrorStream(true).start()
            val reader = Thread {
                try {
                    p.inputStream.bufferedReader().forEachLine { sb.appendLine(it) }
                } catch (_: Exception) {
                }
            }
            reader.start()
            if (p.waitFor(300, TimeUnit.SECONDS)) {
                reader.join(2000)
                sb.appendLine("(kode keluar ${p.exitValue()})")
            } else {
                p.destroyForcibly()
                sb.appendLine("(perintah dihentikan: melebihi 300 detik)")
            }
        } catch (e: Exception) {
            sb.appendLine("(gagal menjalankan: ${e.message})")
        }
        sb.toString().trim().take(4000).ifBlank { "(tidak ada keluaran)" }
    }

    fun askModel() {
        thinking = true
        streamText = ""
        val agentParams = params.copy(systemPrompt = agentPrompt(selId), maxTokens = 1024)
        val history = agentTurns.toList()
        agentJob = scope.launch {
            val flow = if (mode == "LOKAL") LocalEngine.stream(history, agentParams)
            else ApiEngine.stream(ctx, provider, history, agentParams)
            val sb = StringBuilder()
            runCatching {
                flow.collect { chunk -> sb.append(chunk); streamText = sb.toString() }
            }.onFailure { sb.append("\nGagal: ${it.message ?: "error"}") }
            val answer = sb.toString().ifBlank { "(tidak ada jawaban)" }
            agentTurns.add(ChatTurn("assistant", answer))
            streamText = ""
            thinking = false
            val block = BASH_BLOCK.find(answer)?.groupValues?.getOrNull(1)?.trim()
            if (!block.isNullOrBlank() && steps < AGENT_MAX_STEPS) {
                pendingCmd = block
            } else if (!block.isNullOrBlank()) {
                agentTurns.add(ChatTurn("assistant", "(batas $AGENT_MAX_STEPS langkah tercapai — sesi dihentikan)"))
            }
        }
    }

    fun startTask() {
        val task = input.trim()
        if (task.isBlank() || thinking || pendingCmd != null || selId.isBlank()) return
        input = ""
        steps = 0
        agentTurns.add(ChatTurn("user", task))
        askModel()
    }

    fun approveCmd() {
        val cmd = pendingCmd ?: return
        pendingCmd = null
        steps++
        thinking = true
        agentJob = scope.launch {
            val out = runInChroot(cmd)
            agentTurns.add(ChatTurn("user", "[Hasil perintah]\n$ $cmd\n$out"))
            thinking = false
            askModel()
        }
    }

    fun rejectCmd() {
        val cmd = pendingCmd ?: return
        pendingCmd = null
        agentTurns.add(ChatTurn("user", "[Perintah ditolak pengguna]\n$ $cmd"))
        askModel()
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "Agent Linux: beri tugas, AI mengusulkan perintah shell di distro terpilih. Setiap perintah butuh persetujuanmu sebelum jalan. Maks $AGENT_MAX_STEPS langkah per tugas.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (distros.isEmpty()) {
            Text(
                "Belum ada distro terpasang — pasang dari Lainnya → Linux (chroot).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(onClick = { loadDistros() }) { Text("Periksa lagi") }
        } else {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                distros.forEach { id ->
                    FilterChip(selId == id, { selId = id }, { Text(id) })
                }
            }
        }

        LazyColumn(state = listState, modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(agentTurns) { turn ->
                if (turn.role == "user") {
                    MoraCard {
                        Text(
                            if (turn.text.startsWith("[Hasil perintah]") || turn.text.startsWith("[Perintah ditolak")) "Hasil" else "Kamu",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        SelectionContainer {
                            Text(
                                turn.text,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = if (turn.text.startsWith("[")) FontFamily.Monospace else FontFamily.Default
                            )
                        }
                    }
                } else {
                    SelectionContainer {
                        Text(turn.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (streamText.isNotBlank()) {
                item {
                    SelectionContainer {
                        Text(streamText, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (thinking && streamText.isBlank()) {
                item {
                    Text(
                        "AI berpikir…",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        pendingCmd?.let { cmd ->
            MoraCard {
                Text("AI mengusulkan perintah (langkah ${steps + 1}/$AGENT_MAX_STEPS):", fontWeight = FontWeight.Bold)
                SelectionContainer {
                    Text(cmd, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { approveCmd() }) { Text("Jalankan") }
                    OutlinedButton(onClick = { rejectCmd() }) { Text("Tolak") }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                label = { Text("Tugas untuk agent") },
                singleLine = true,
                enabled = !thinking && pendingCmd == null,
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = { startTask() },
                enabled = !thinking && pendingCmd == null && input.isNotBlank() && selId.isNotBlank()
            ) { Text("Mulai") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (thinking) {
                OutlinedButton(onClick = {
                    agentJob?.cancel()
                    if (mode == "LOKAL") LocalEngine.stop()
                    thinking = false
                    streamText = ""
                }) { Text("Berhenti") }
            }
            OutlinedButton(onClick = {
                agentJob?.cancel()
                agentTurns.clear()
                pendingCmd = null
                steps = 0
                thinking = false
                streamText = ""
            }) { Text("Sesi baru") }
        }
    }
}
