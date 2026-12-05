package com.mora.shield

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// =====================================================
// Asisten AI — Lokal Chat, tata letak ala Claude:
// pesan pengguna = gelembung lembut kanan, jawaban AI =
// teks polos selebar layar, kotak input membulat di
// bawah, pengaturan di dialog agar area chat lega.
// Dua mode: API (Gemini/Claude/OpenAI-compatible) dan
// Lokal (GGUF on-device via Llamatik, 100% offline).
// =====================================================

private data class Segment(val isCode: Boolean, val lang: String, val text: String)

private fun parseSegments(text: String): List<Segment> {
    val out = mutableListOf<Segment>()
    var rest = text
    while (true) {
        val start = rest.indexOf("```")
        if (start < 0) { if (rest.isNotEmpty()) out += Segment(false, "", rest); break }
        if (start > 0) out += Segment(false, "", rest.substring(0, start))
        val after = rest.substring(start + 3)
        val nl = after.indexOf('\n')
        val lang = if (nl >= 0) after.substring(0, nl).trim() else ""
        val bodyStart = if (nl >= 0) nl + 1 else after.length
        val end = after.indexOf("```", bodyStart)
        if (end < 0) { out += Segment(true, lang, after.substring(bodyStart)); break }
        out += Segment(true, lang, after.substring(bodyStart, end).trimEnd('\n'))
        rest = after.substring(end + 3)
    }
    return out
}

private fun estTokens(text: String): Int = (text.length / 4).coerceAtLeast(if (text.isEmpty()) 0 else 1)

private fun dayLabel(ts: Long): String {
    val cal = Calendar.getInstance()
    val today = cal.get(Calendar.DAY_OF_YEAR) to cal.get(Calendar.YEAR)
    cal.timeInMillis = ts
    val d = cal.get(Calendar.DAY_OF_YEAR) to cal.get(Calendar.YEAR)
    val yCal = Calendar.getInstance(); yCal.add(Calendar.DAY_OF_YEAR, -1)
    val yesterday = yCal.get(Calendar.DAY_OF_YEAR) to yCal.get(Calendar.YEAR)
    return when (d) {
        today -> "Hari ini"
        yesterday -> "Kemarin"
        else -> SimpleDateFormat("EEEE, d MMM yyyy", Locale("in", "ID")).format(Date(ts))
    }
}

@Composable
private fun BlinkingCursor() {
    val transition = rememberInfiniteTransition(label = "cursor")
    val alpha by transition.animateFloat(1f, 0f, infiniteRepeatable(tween(500), RepeatMode.Reverse), label = "cursorAlpha")
    Text("▍", modifier = Modifier.alpha(alpha), color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun CodeBlock(lang: String, code: String) {
    val clipboard = LocalClipboardManager.current
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(lang.ifBlank { "kode" }, style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                TextButton({ clipboard.setText(AnnotatedString(code)); Store.message = "Kode disalin" }) { Text("Salin") }
            }
            SelectionContainer {
                Text(code, fontFamily = FontFamily.Monospace, fontSize = 12.sp, modifier = Modifier.horizontalScroll(rememberScrollState()))
            }
        }
    }
}

@Composable
private fun MessageBody(text: String, streaming: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        parseSegments(text).forEach { seg ->
            if (seg.isCode) CodeBlock(seg.lang, seg.text)
            else SelectionContainer { Text(seg.text, style = MaterialTheme.typography.bodyLarge) }
        }
        if (streaming) BlinkingCursor()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiAssistantScreen() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var mode by remember { mutableStateOf(AiSettings.mode(ctx)) } // API | LOKAL
    var tab by remember { mutableStateOf(0) } // 0 Chat, 1 Terjemah, 2 Jelaskan
    var provider by remember { mutableStateOf(AiSettings.provider(ctx)) }
    var params by remember { mutableStateOf(AiSettings.params(ctx)) }
    var showParams by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var historyQuery by remember { mutableStateOf("") }

    // API settings
    var keyInput by remember { mutableStateOf("") }
    var keySaved by remember { mutableStateOf(AiSettings.apiKey(ctx, provider).isNotBlank()) }
    var baseUrl by remember { mutableStateOf(AiSettings.baseUrl(ctx)) }
    var modelInput by remember { mutableStateOf(AiSettings.modelName(ctx, provider)) }

    // Local model
    var installed by remember { mutableStateOf(LocalModelStore.installed(ctx)) }
    var loadedName by remember { mutableStateOf(File(LocalEngine.loadedPath).name) }
    var loadingModel by remember { mutableStateOf(false) }
    var downloadId by remember { mutableStateOf<String?>(null) }
    var downloadPct by remember { mutableStateOf(0f) }
    var downloadText by remember { mutableStateOf("") }

    // Chat
    var conversations by remember { mutableStateOf(ChatHistoryStore.load(ctx)) }
    var currentId by remember { mutableStateOf<Long?>(null) }
    val turns = remember { mutableStateListOf<ChatTurn>() }
    val stats = remember { mutableStateListOf<String>() }
    var input by remember { mutableStateOf("") }
    var generating by remember { mutableStateOf(false) }
    var streamText by remember { mutableStateOf("") }
    var genJob by remember { mutableStateOf<Job?>(null) }
    val listState = rememberLazyListState()

    // Terjemah/Jelaskan (Gemini, perilaku lama)
    var geminiKeySaved by remember { mutableStateOf(GeminiAi.hasKey(ctx)) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var trInput by remember { mutableStateOf("") }
    var trLang by remember { mutableStateOf("") }
    var trOutput by remember { mutableStateOf("") }
    var exInput by remember { mutableStateOf("") }
    var exOutput by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        Store.pendingExplain?.let { text -> exInput = text; tab = 2; Store.pendingExplain = null }
    }

    fun persist() {
        val id = currentId ?: return
        val idx = conversations.indexOfFirst { it.id == id }
        val title = turns.firstOrNull { it.role == "user" }?.text?.take(48) ?: "Chat"
        val conv = Conversation(id, title, conversations.getOrNull(idx)?.createdAt ?: System.currentTimeMillis(), turns.toMutableList())
        conversations = if (idx >= 0) conversations.toMutableList().also { it[idx] = conv } else (listOf(conv) + conversations).toMutableList()
        ChatHistoryStore.save(ctx, conversations)
    }

    fun newChat() {
        genJob?.cancel(); generating = false; streamText = ""
        turns.clear(); stats.clear()
        currentId = System.currentTimeMillis()
        if (mode == "LOKAL") scope.launch { runCatching { com.llamatik.library.platform.LlamaBridge.sessionReset() } }
    }

    fun openConversation(c: Conversation) {
        genJob?.cancel(); generating = false; streamText = ""
        turns.clear(); turns.addAll(c.messages); stats.clear()
        currentId = c.id
        showHistory = false
    }

    fun send(text: String) {
        val msg = text.trim()
        if (msg.isBlank() || generating) return
        if (currentId == null) currentId = System.currentTimeMillis()
        turns.add(ChatTurn("user", msg))
        input = ""
        generating = true; streamText = ""
        val history = turns.toList()
        val started = System.currentTimeMillis()
        genJob = scope.launch {
            val flow = if (mode == "LOKAL") LocalEngine.stream(history, params)
            else ApiEngine.stream(ctx, provider, history, params)
            val sb = StringBuilder()
            runCatching {
                flow.collect { chunk -> sb.append(chunk); streamText = sb.toString() }
            }.onFailure { sb.append("\nGagal: ${it.message ?: "error"}") }
            val answer = sb.toString().ifBlank { "(tidak ada jawaban)" }
            val secs = (System.currentTimeMillis() - started) / 1000.0
            val toks = estTokens(answer)
            val modelLabel = if (mode == "LOKAL") loadedName.ifBlank { "lokal" } else AiSettings.modelName(ctx, provider)
            turns.add(ChatTurn("assistant", answer))
            stats.add("$modelLabel · ±$toks token · ${if (secs > 0) "%.1f".format(toks / secs) else "—"} tok/dtk · ${"%.1f".format(secs)} dtk")
            streamText = ""; generating = false
            persist()
        }
    }

    fun regenerate() {
        if (generating) return
        val lastUser = turns.lastOrNull { it.role == "user" } ?: return
        if (turns.lastOrNull()?.role == "assistant") { turns.removeAt(turns.lastIndex); if (stats.isNotEmpty()) stats.removeAt(stats.lastIndex) }
        if (turns.lastOrNull()?.role == "user") turns.removeAt(turns.lastIndex)
        send(lastUser.text)
    }

    fun runGemini(block: suspend () -> Result<String>, onOk: (String) -> Unit) {
        if (busy) return
        busy = true; status = ""
        scope.launch {
            val r = block(); busy = false
            r.onSuccess { onOk(it) }.onFailure { status = it.message ?: "Permintaan gagal." }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            LocalModelStore.importFromUri(ctx, uri).onSuccess { f ->
                installed = LocalModelStore.installed(ctx)
                Store.message = "Model diimpor: ${f.name}"
            }.onFailure { Store.message = "Impor gagal: ${it.message}" }
        }
    }

    val ramAvail = remember(mode, loadedName) { LocalModelStore.availRam(ctx) }
    val ramTotal = remember { LocalModelStore.totalRam(ctx) }
    val ctxUsed = remember(turns.size, streamText) { turns.sumOf { estTokens(it.text) } + estTokens(streamText) }
    val activeModelLabel = if (mode == "LOKAL") loadedName.ifBlank { "belum ada model" } else AiSettings.modelName(ctx, provider)

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // ---------- Kepala ----------
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Asisten AI", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(activeModelLabel, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton({ showSettings = true }) { Text("Pengaturan") }
            TextButton({ showParams = true }) { Text("Parameter") }
            TextButton({ showHistory = true }) { Text("Riwayat") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(mode == "API", { mode = "API"; AiSettings.setMode(ctx, "API") }, { Text("API") })
            FilterChip(mode == "LOKAL", { mode = "LOKAL"; AiSettings.setMode(ctx, "LOKAL") }, { Text("Lokal") })
            Spacer(Modifier.weight(1f))
            listOf("Chat", "Terjemah", "Jelaskan", "Agent").forEachIndexed { i, label ->
                FilterChip(tab == i, { tab = i }, { Text(label) })
            }
        }

        when (tab) {
            1 -> { // Terjemah (Gemini)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MoraCard {
                        SectionHeader("Terjemah (Gemini)", if (geminiKeySaved) "Kosongkan bahasa tujuan untuk otomatis ID <-> EN" else "Butuh kunci API Gemini — isi lewat Pengaturan, Mode API, penyedia Gemini")
                        OutlinedTextField(trInput, { trInput = it }, label = { Text("Teks") }, modifier = Modifier.fillMaxWidth().height(120.dp))
                        OutlinedTextField(trLang, { trLang = it }, label = { Text("Bahasa tujuan (opsional, mis. Jepang)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ runGemini({ GeminiAi.translate(ctx, trInput, trLang.trim()) }) { trOutput = it } }, enabled = !busy && geminiKeySaved && trInput.isNotBlank()) { Text("Terjemahkan") }
                            OutlinedButton({ clipboard.getText()?.text?.let { trInput = it } }) { Text("Tempel") }
                        }
                        if (busy) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Menerjemahkan…") }
                        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
                        if (trOutput.isNotBlank()) {
                            SelectionContainer { Text(trOutput, style = MaterialTheme.typography.bodyLarge) }
                            OutlinedButton({ clipboard.setText(AnnotatedString(trOutput)) }) { Text("Salin hasil") }
                        }
                    }
                }
            }
            2 -> { // Jelaskan (Gemini)
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MoraCard {
                        SectionHeader("Jelaskan dengan AI (Gemini)", "Izin, host, sinyal keamanan, pesan error, atau apa pun")
                        OutlinedTextField(exInput, { exInput = it }, label = { Text("Yang ingin dijelaskan") }, modifier = Modifier.fillMaxWidth().height(100.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ runGemini({ GeminiAi.explain(ctx, exInput) }) { exOutput = it } }, enabled = !busy && geminiKeySaved && exInput.isNotBlank()) { Text("Jelaskan") }
                            OutlinedButton({ clipboard.getText()?.text?.let { exInput = it } }) { Text("Tempel") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("Izin lokasi", "Pelacak iklan", "DNS pribadi").forEach { contoh ->
                                OutlinedButton({ exInput = contoh }) { Text(contoh) }
                            }
                        }
                        if (busy) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Meminta penjelasan…") }
                        if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodySmall)
                        if (exOutput.isNotBlank()) {
                            SelectionContainer { Text(exOutput, style = MaterialTheme.typography.bodyLarge) }
                            OutlinedButton({ clipboard.setText(AnnotatedString(exOutput)) }) { Text("Salin hasil") }
                        }
                    }
                }
            }
            3 -> { // Agent Linux
                Box(Modifier.weight(1f)) { AgentTab(mode, provider, params) }
            }
            else -> { // ---------- Chat ala Claude ----------
                Text(
                    "RAM bebas ${"%.1f".format(ramAvail / 1073741824.0)} / ${"%.1f".format(ramTotal / 1073741824.0)} GB" +
                        (if (mode == "LOKAL") " · proses ${LocalEngine.processRssKb() / 1024} MB" else "") +
                        " · konteks ±$ctxUsed/${params.contextLength} token",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                LazyColumn(state = listState, modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    if (turns.isEmpty() && !generating) {
                        item {
                            Column(
                                Modifier.fillMaxWidth().padding(top = 48.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                Text("Ada yang bisa dibantu?", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                                Text(
                                    if (mode == "LOKAL") "Mode Lokal: jawaban dibuat model di HP ini, tanpa internet."
                                    else "Mode API: jawaban dibuat ${provider.label} lewat internet.",
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("Jelaskan apa itu root Android", "Buatkan contoh kode Kotlin", "Ringkas: apa itu KernelSU?", "Terjemahkan 'selamat pagi' ke Jepang").forEach { s ->
                                        OutlinedButton({ send(s) }, shape = RoundedCornerShape(16.dp)) { Text(s) }
                                    }
                                }
                            }
                        }
                    }
                    items(turns.withIndex().toList(), key = { it.index }) { (idx, turn) ->
                        if (turn.role == "user") {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                Surface(
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    shape = RoundedCornerShape(20.dp),
                                    modifier = Modifier.fillMaxWidth(0.85f)
                                ) {
                                    SelectionContainer {
                                        Text(turn.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                                    }
                                }
                            }
                        } else {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                MessageBody(turn.text, streaming = false)
                                val sIdx = turns.take(idx + 1).count { it.role == "assistant" } - 1
                                stats.getOrNull(sIdx)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextButton({ clipboard.setText(AnnotatedString(turn.text)); Store.message = "Jawaban disalin" }) { Text("Salin") }
                                    if (idx == turns.lastIndex) TextButton({ regenerate() }, enabled = !generating) { Icon(Icons.Filled.Refresh, null); Spacer(Modifier.width(4.dp)); Text("Ulangi") }
                                }
                            }
                        }
                    }
                    if (generating) {
                        item {
                            Column(Modifier.fillMaxWidth()) {
                                MessageBody(streamText, streaming = true)
                            }
                        }
                    }
                }
                LaunchedEffect(turns.size, streamText) {
                    val target = turns.size + if (generating) 1 else 0
                    if (target > 0) listState.animateScrollToItem(target - 1)
                }

                // ---------- Kotak input ala Claude ----------
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(start = 16.dp, end = 6.dp, top = 2.dp, bottom = 2.dp)) {
                        TextField(
                            value = input, onValueChange = { input = it },
                            placeholder = { Text(if (mode == "LOKAL" && loadedName.isBlank()) "Muat model dulu (Pengaturan)" else "Kirim pesan…") },
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Color.Transparent,
                                unfocusedContainerColor = Color.Transparent,
                                focusedIndicatorColor = Color.Transparent,
                                unfocusedIndicatorColor = Color.Transparent
                            ),
                            maxLines = 5,
                            modifier = Modifier.weight(1f)
                        )
                        if (generating) {
                            FilledTonalButton({
                                if (mode == "LOKAL") LocalEngine.stop()
                                genJob?.cancel(); generating = false
                                if (streamText.isNotBlank()) {
                                    turns.add(ChatTurn("assistant", streamText)); stats.add("dihentikan")
                                }
                                streamText = ""; persist()
                            }, shape = RoundedCornerShape(18.dp)) { Text("Stop") }
                        } else {
                            Button({ send(input) }, enabled = input.isNotBlank(), shape = RoundedCornerShape(18.dp)) { Text("Kirim") }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton({ newChat() }) { Text("Chat baru") }
                }
            }
        }
    }

    // ---------- Dialog Pengaturan (API / Lokal) ----------
    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            title = { Text(if (mode == "API") "Pengaturan API" else "Model lokal (GGUF)") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (mode == "API") {
                        Text("Kunci hanya disimpan lokal di HP ini.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AiProvider.entries.forEach { p ->
                                FilterChip(provider == p, {
                                    provider = p; AiSettings.setProvider(ctx, p)
                                    keySaved = AiSettings.apiKey(ctx, p).isNotBlank()
                                    modelInput = AiSettings.modelName(ctx, p); keyInput = ""
                                }, { Text(p.label) })
                            }
                        }
                        if (provider == AiProvider.OPENAI_COMPAT) {
                            OutlinedTextField(baseUrl, { baseUrl = it }, label = { Text("Base URL (mis. https://openrouter.ai/api/v1)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        }
                        OutlinedTextField(modelInput, { modelInput = it }, label = { Text("Nama model") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(
                            keyInput, { keyInput = it },
                            label = { Text(if (keySaved) "Kunci API (tersimpan — isi untuk mengganti)" else "Kunci API") },
                            singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({
                                if (provider == AiProvider.OPENAI_COMPAT) AiSettings.setBaseUrl(ctx, baseUrl)
                                AiSettings.setModelName(ctx, provider, modelInput)
                                if (keyInput.isNotBlank()) {
                                    AiSettings.setApiKey(ctx, provider, keyInput)
                                    keySaved = true; keyInput = ""
                                    if (provider == AiProvider.GEMINI) geminiKeySaved = true
                                }
                                Store.message = "Pengaturan API disimpan"
                            }) { Text("Simpan") }
                            if (keySaved) OutlinedButton({
                                AiSettings.clearApiKey(ctx, provider); keySaved = false
                                if (provider == AiProvider.GEMINI) geminiKeySaved = false
                                Store.message = "Kunci dihapus"
                            }) { Text("Hapus kunci") }
                        }
                        Text(
                            when (provider) {
                                AiProvider.GEMINI -> "Kunci gratis: aistudio.google.com/apikey"
                                AiProvider.OPENAI_COMPAT -> "Untuk OpenAI, OpenRouter, DeepSeek, dll. — sesuaikan Base URL + nama model."
                                AiProvider.ANTHROPIC -> "Kunci dari console.anthropic.com (berbayar)."
                            },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(if (loadedName.isNotBlank()) "Aktif: $loadedName" else "Belum ada model dimuat", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (loadingModel) Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Memuat model…") }
                        ModelCatalog.MODELS.forEach { m ->
                            val f = LocalModelStore.file(ctx, m.fileName)
                            val isInstalled = f.exists()
                            val fits = LocalModelStore.fitsRam(ctx, m.sizeBytes, params.contextLength)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Column(Modifier.weight(1f)) {
                                    Text(m.name, fontWeight = FontWeight.SemiBold)
                                    Text("${m.quant} · ${"%.0f".format(m.sizeBytes / 1048576.0)} MB · ${m.note}", style = MaterialTheme.typography.bodySmall)
                                }
                                StatusChip(
                                    if (!fits) "RAM kurang" else if (isInstalled) "Terpasang" else "Muat RAM",
                                    if (!fits) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                                    if (!fits) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!isInstalled) {
                                    Button({
                                        downloadId = m.id; downloadPct = 0f; downloadText = "Mengunduh ${m.name}…"
                                        scope.launch {
                                            LocalModelStore.download(m, f) { done, total ->
                                                downloadPct = if (total > 0) done.toFloat() / total else 0f
                                                downloadText = "Mengunduh ${m.name}: ${done / 1048576} / ${total / 1048576} MB"
                                            }.onSuccess {
                                                installed = LocalModelStore.installed(ctx); Store.message = "${m.name} terunduh"
                                            }.onFailure { Store.message = "Unduhan gagal: ${it.message}" }
                                            downloadId = null
                                        }
                                    }, enabled = downloadId == null) { Text("Unduh") }
                                } else {
                                    Button({
                                        loadingModel = true
                                        scope.launch {
                                            LocalEngine.load(f.absolutePath, params).onSuccess {
                                                loadedName = f.name; AiSettings.setLocalModelFile(ctx, f.name)
                                                Store.message = "Model dimuat: ${f.name}"
                                            }.onFailure { Store.message = "Gagal memuat: ${it.message}" }
                                            loadingModel = false
                                        }
                                    }, enabled = !loadingModel && loadedName != f.name) { Text(if (loadedName == f.name) "Aktif" else "Muat") }
                                    OutlinedButton({
                                        scope.launch {
                                            if (loadedName == f.name) { LocalEngine.unload(); loadedName = "" }
                                            f.delete(); installed = LocalModelStore.installed(ctx)
                                            Store.message = "Model dihapus"
                                        }
                                    }) { Text("Hapus") }
                                }
                            }
                        }
                        if (downloadId != null) {
                            LinearProgressIndicator(downloadPct, Modifier.fillMaxWidth())
                            Text(downloadText, style = MaterialTheme.typography.bodySmall)
                        }
                        installed.filter { f -> ModelCatalog.MODELS.none { it.fileName == f.name } }.forEach { f ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("${f.name} (impor)", modifier = Modifier.weight(1f))
                                Button({
                                    loadingModel = true
                                    scope.launch {
                                        LocalEngine.load(f.absolutePath, params).onSuccess {
                                            loadedName = f.name; AiSettings.setLocalModelFile(ctx, f.name)
                                        }.onFailure { Store.message = "Gagal memuat: ${it.message}" }
                                        loadingModel = false
                                    }
                                }, enabled = !loadingModel && loadedName != f.name) { Text(if (loadedName == f.name) "Aktif" else "Muat") }
                                OutlinedButton({
                                    scope.launch {
                                        if (loadedName == f.name) { LocalEngine.unload(); loadedName = "" }
                                        f.delete(); installed = LocalModelStore.installed(ctx)
                                    }
                                }) { Text("Hapus") }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton({ importLauncher.launch(arrayOf("*/*")) }) { Icon(Icons.Filled.Add, null); Spacer(Modifier.width(4.dp)); Text("Impor .gguf") }
                            if (loadedName.isNotBlank()) OutlinedButton({
                                scope.launch { LocalEngine.unload(); loadedName = ""; Store.message = "Model dikeluarkan dari RAM" }
                            }) { Text("Keluarkan model") }
                        }
                        Text(
                            "Model berjalan 100% offline di HP. Di Snapdragon 732G, model 0.5–1.5B berjalan ±5–15 token/detik dan membuat HP hangat.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton({ showSettings = false }) { Text("Tutup") } }
        )
    }

    // ---------- Dialog Parameter ----------
    if (showParams) {
        var temp by remember { mutableFloatStateOf(params.temperature) }
        var topP by remember { mutableFloatStateOf(params.topP) }
        var topK by remember { mutableFloatStateOf(params.topK.toFloat()) }
        var repeat by remember { mutableFloatStateOf(params.repeatPenalty) }
        var maxTok by remember { mutableFloatStateOf(params.maxTokens.toFloat()) }
        var sysPrompt by remember { mutableStateOf(params.systemPrompt) }
        var ctxLen by remember { mutableFloatStateOf(params.contextLength.toFloat()) }
        AlertDialog(
            onDismissRequest = { showParams = false },
            title = { Text("Parameter generasi") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Suhu: ${"%.2f".format(temp)}", style = MaterialTheme.typography.bodySmall)
                    Slider(temp, { temp = it }, valueRange = 0f..2f)
                    Text("Top-p: ${"%.2f".format(topP)}", style = MaterialTheme.typography.bodySmall)
                    Slider(topP, { topP = it }, valueRange = 0.1f..1f)
                    Text("Top-k: ${topK.toInt()}", style = MaterialTheme.typography.bodySmall)
                    Slider(topK, { topK = it }, valueRange = 1f..100f)
                    Text("Penalti ulang: ${"%.2f".format(repeat)} (lokal)", style = MaterialTheme.typography.bodySmall)
                    Slider(repeat, { repeat = it }, valueRange = 1f..1.5f)
                    Text("Token maks: ${maxTok.toInt()}", style = MaterialTheme.typography.bodySmall)
                    Slider(maxTok, { maxTok = it }, valueRange = 64f..2048f)
                    Text("Konteks: ${ctxLen.toInt()} token (lokal, perlu muat ulang model)", style = MaterialTheme.typography.bodySmall)
                    Slider(ctxLen, { ctxLen = it }, valueRange = 1024f..8192f)
                    Text("Akselerasi: CPU (GPU/NPU belum didukung build ini)", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(sysPrompt, { sysPrompt = it }, label = { Text("Prompt sistem") }, modifier = Modifier.fillMaxWidth().height(100.dp))
                }
            },
            confirmButton = {
                TextButton({
                    params = params.copy(
                        temperature = temp, topP = topP, topK = topK.toInt(),
                        repeatPenalty = repeat, maxTokens = maxTok.toInt(),
                        systemPrompt = sysPrompt, contextLength = ctxLen.toInt()
                    )
                    AiSettings.saveParams(ctx, params)
                    if (mode == "LOKAL") LocalEngine.applyParams(params)
                    showParams = false
                    Store.message = "Parameter disimpan"
                }) { Text("Simpan") }
            },
            dismissButton = { TextButton({ showParams = false }) { Text("Batal") } }
        )
    }

    // ---------- Dialog Riwayat ----------
    if (showHistory) {
        AlertDialog(
            onDismissRequest = { showHistory = false },
            title = { Text("Riwayat chat") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(historyQuery, { historyQuery = it }, label = { Text("Cari riwayat") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    val filtered = conversations.filter { c ->
                        historyQuery.isBlank() || c.title.contains(historyQuery, true) || c.messages.any { it.text.contains(historyQuery, true) }
                    }
                    if (filtered.isEmpty()) Text("Belum ada riwayat.", style = MaterialTheme.typography.bodySmall)
                    LazyColumn(Modifier.heightIn(max = 380.dp)) {
                        filtered.groupBy { dayLabel(it.createdAt) }.forEach { (day, list) ->
                            item { Text(day, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge) }
                            items(list, key = { it.id }) { c ->
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton({ openConversation(c) }, modifier = Modifier.weight(1f)) {
                                        Text(c.title.ifBlank { "Chat" }, modifier = Modifier.fillMaxWidth())
                                    }
                                    TextButton({
                                        conversations = conversations.filter { it.id != c.id }.toMutableList()
                                        ChatHistoryStore.save(ctx, conversations)
                                        if (currentId == c.id) newChat()
                                    }) { Text("Hapus") }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton({ showHistory = false }) { Text("Tutup") } }
        )
    }
}
