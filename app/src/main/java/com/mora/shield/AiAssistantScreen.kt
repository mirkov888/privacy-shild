package com.mora.shield

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * Layar Asisten AI (Gemini): terjemah, penjelasan, dan chat.
 * Memakai kunci API milik pengguna sendiri yang disimpan lokal di perangkat.
 */
@Composable
fun AiAssistantScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var keySaved by remember { mutableStateOf(GeminiAi.hasKey(context)) }
    var showKeyForm by remember { mutableStateOf(!keySaved) }
    var keyInput by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(0) } // 0 Terjemah, 1 Jelaskan, 2 Chat

    var trInput by remember { mutableStateOf("") }
    var trLang by remember { mutableStateOf("") }
    var trOutput by remember { mutableStateOf("") }

    var exInput by remember { mutableStateOf("") }
    var exOutput by remember { mutableStateOf("") }

    val chatTurns = remember { mutableStateListOf<GeminiAi.Turn>() }
    var chatInput by remember { mutableStateOf("") }

    // Teks yang dikirim dari layar lain (mis. output Terminal) untuk dijelaskan.
    LaunchedEffect(Unit) {
        Store.pendingExplain?.let { text ->
            exInput = text
            mode = 1
            Store.pendingExplain = null
        }
    }

    fun run(block: suspend () -> Result<String>, onOk: (String) -> Unit) {
        if (busy) return
        busy = true
        status = ""
        scope.launch {
            val result = block()
            busy = false
            result.onSuccess { onOk(it) }
                .onFailure { status = it.message ?: "Permintaan gagal." }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Asisten AI", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "Terjemah, penjelasan, dan chat memakai Google Gemini dengan kunci API milikmu sendiri.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // --- Pengaturan kunci API ---
        item {
            MoraCard {
                SectionHeader("Kunci API Gemini", if (keySaved) "Kunci tersimpan di perangkat ini" else "Belum ada kunci tersimpan")
                if (showKeyForm) {
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        label = { Text("Kunci API") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "Ambil kunci gratis di aistudio.google.com/apikey. Kunci hanya disimpan lokal di HP ini dan tidak pernah ditanam di aplikasi.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = !busy && keyInput.isNotBlank(),
                            onClick = {
                                GeminiAi.saveApiKey(context, keyInput)
                                keySaved = true
                                showKeyForm = false
                                keyInput = ""
                                run({ GeminiAi.testKey(context) }) { status = "Kunci tersimpan dan koneksi berhasil." }
                            }
                        ) { Text("Simpan & tes") }
                        if (keySaved) {
                            OutlinedButton(enabled = !busy, onClick = { showKeyForm = false }) { Text("Batal") }
                        }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(enabled = !busy, onClick = { showKeyForm = true }) { Text("Ganti kunci") }
                        OutlinedButton(
                            enabled = !busy,
                            onClick = {
                                GeminiAi.clearApiKey(context)
                                keySaved = false
                                showKeyForm = true
                                status = "Kunci dihapus dari perangkat."
                            }
                        ) { Text("Hapus kunci") }
                    }
                }
            }
        }

        if (status.isNotBlank()) {
            item {
                Text(
                    status,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (keySaved) {
            // --- Pilihan mode ---
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val labels = listOf("Terjemah", "Jelaskan", "Chat")
                    labels.forEachIndexed { index, label ->
                        if (mode == index) {
                            Button(onClick = { mode = index }, modifier = Modifier.weight(1f)) { Text(label) }
                        } else {
                            OutlinedButton(onClick = { mode = index }, modifier = Modifier.weight(1f)) { Text(label) }
                        }
                    }
                }
            }

            when (mode) {
                0 -> {
                    item {
                        MoraCard {
                            SectionHeader("Terjemah", "Kosongkan bahasa tujuan untuk mode otomatis (ID <-> EN)")
                            OutlinedTextField(
                                value = trInput,
                                onValueChange = { trInput = it },
                                label = { Text("Teks") },
                                modifier = Modifier.fillMaxWidth().height(120.dp)
                            )
                            OutlinedTextField(
                                value = trLang,
                                onValueChange = { trLang = it },
                                label = { Text("Bahasa tujuan (opsional, mis. Jepang)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = !busy && trInput.isNotBlank(),
                                    onClick = { run({ GeminiAi.translate(context, trInput, trLang.trim()) }) { trOutput = it } }
                                ) { Text("Terjemahkan") }
                                OutlinedButton(
                                    enabled = !busy,
                                    onClick = { clipboard.getText()?.text?.let { trInput = it } }
                                ) { Text("Tempel") }
                            }
                            if (busy) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator()
                                    Spacer(Modifier.width(10.dp))
                                    Text("Menerjemahkan…")
                                }
                            }
                            if (trOutput.isNotBlank()) {
                                Text(trOutput, style = MaterialTheme.typography.bodyLarge)
                                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(trOutput)) }) { Text("Salin hasil") }
                            }
                        }
                    }
                }
                1 -> {
                    item {
                        MoraCard {
                            SectionHeader("Jelaskan dengan AI", "Izin, host, sinyal keamanan, pesan error, atau apa pun")
                            OutlinedTextField(
                                value = exInput,
                                onValueChange = { exInput = it },
                                label = { Text("Yang ingin dijelaskan") },
                                modifier = Modifier.fillMaxWidth().height(100.dp)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = !busy && exInput.isNotBlank(),
                                    onClick = { run({ GeminiAi.explain(context, exInput) }) { exOutput = it } }
                                ) { Text("Jelaskan") }
                                OutlinedButton(
                                    enabled = !busy,
                                    onClick = { clipboard.getText()?.text?.let { exInput = it } }
                                ) { Text("Tempel") }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("Izin lokasi", "Pelacak iklan", "DNS pribadi").forEach { contoh ->
                                    OutlinedButton(onClick = { exInput = contoh }) { Text(contoh) }
                                }
                            }
                            if (busy) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator()
                                    Spacer(Modifier.width(10.dp))
                                    Text("Meminta penjelasan…")
                                }
                            }
                            if (exOutput.isNotBlank()) {
                                Text(exOutput, style = MaterialTheme.typography.bodyLarge)
                                OutlinedButton(onClick = { clipboard.setText(AnnotatedString(exOutput)) }) { Text("Salin hasil") }
                            }
                        }
                    }
                }
                else -> {
                    items(chatTurns) { turn ->
                        MoraCard {
                            Text(
                                if (turn.role == "user") "Kamu" else "AI",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(turn.text, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    item {
                        MoraCard {
                            OutlinedTextField(
                                value = chatInput,
                                onValueChange = { chatInput = it },
                                label = { Text("Pesan") },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = !busy && chatInput.isNotBlank(),
                                    onClick = {
                                        val message = chatInput.trim()
                                        chatInput = ""
                                        val history = chatTurns.toList()
                                        chatTurns.add(GeminiAi.Turn("user", message))
                                        run({ GeminiAi.chat(context, history, message) }) { reply ->
                                            chatTurns.add(GeminiAi.Turn("model", reply))
                                        }
                                    }
                                ) { Text("Kirim") }
                                OutlinedButton(
                                    enabled = !busy && chatTurns.isNotEmpty(),
                                    onClick = { chatTurns.clear() }
                                ) { Text("Bersihkan") }
                            }
                            if (busy) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator()
                                    Spacer(Modifier.width(10.dp))
                                    Text("AI sedang menjawab…")
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Text(
                "Privasi: teks yang kamu kirim diteruskan ke Google Gemini untuk diproses. " +
                    "Fitur ini tidak mengirim data perangkat apa pun selain teks yang kamu ketik atau tempel sendiri. " +
                    "Riwayat chat tidak disimpan setelah layar ditutup.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
