package com.mora.shield

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// =====================================================
// Log Sistem — penampil logcat & dmesg (root), dengan
// filter teks, salin, dan simpan ke /sdcard/MoraBackup.
// =====================================================

private enum class LogMode(val label: String, val cmd: String) {
    LOGCAT("Logcat", "logcat -d -t 800"),
    LOGCAT_WARN("Logcat (peringatan+)", "logcat -d -t 800 *:W"),
    DMESG("Dmesg (kernel)", "dmesg | tail -n 800")
}

@Composable
fun LogViewerScreen() {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(LogMode.LOGCAT) }
    var text by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    fun load(m: LogMode) {
        scope.launch {
            loading = true
            text = withContext(Dispatchers.IO) {
                val r = Root.sh(m.cmd)
                r.out.ifBlank { "(kosong — ${humanizeError(r.out)})" }
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) { load(mode) }

    val shown = remember(text, filter) {
        if (filter.isBlank()) text else text.lines().filter { it.contains(filter, true) }.joinToString("\n")
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PageIntro("Log Sistem", "Logcat dan log kernel (dmesg) untuk diagnosis. Butuh root untuk dmesg dan logcat penuh.")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LogMode.entries.forEach { m ->
                FilterChip(mode == m, { mode = m; load(m) }, { Text(m.label) })
            }
            IconButton(onClick = { load(mode) }) { Icon(Icons.Filled.Refresh, "Muat ulang") }
        }
        OutlinedTextField(filter, { filter = it }, label = { Text("Saring baris (kata kunci)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ clipboard.setText(AnnotatedString(shown)); Store.message = "Log disalin" }, enabled = shown.isNotBlank()) { Text("Salin") }
            OutlinedButton({
                scope.launch {
                    val name = "log-${mode.name.lowercase()}-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.txt"
                    val ok = withContext(Dispatchers.IO) {
                        val dir = File(ctx.getExternalFilesDir(null), "logs"); dir.mkdirs()
                        val f = File(dir, name); f.writeText(shown)
                        Root.sh("mkdir -p /sdcard/MoraBackup && cp '${f.absolutePath}' '/sdcard/MoraBackup/$name'").ok
                    }
                    Store.message = if (ok) "Disimpan ke /sdcard/MoraBackup/$name" else "Gagal menyimpan log"
                }
            }, enabled = shown.isNotBlank()) { Text("Simpan") }
            if (mode != LogMode.DMESG) {
                OutlinedButton({ confirmClear = true }) { Text("Bersihkan logcat") }
            }
        }
        if (loading) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.size(18.dp)); Text("Memuat log…")
            }
        }
        MoraCard(Modifier.weight(1f)) {
            Text("${shown.lines().size} baris", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            SelectionContainer {
                Text(
                    shown.ifBlank { "(tidak ada baris yang cocok)" },
                    fontFamily = FontFamily.Monospace, fontSize = 11.sp,
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())
                )
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Bersihkan logcat?") },
            text = { Text("Seluruh buffer logcat akan dihapus (logcat -c).") },
            confirmButton = {
                TextButton({
                    confirmClear = false
                    scope.launch {
                        withContext(Dispatchers.IO) { Root.sh("logcat -c") }
                        Store.message = "Logcat dibersihkan"; load(mode)
                    }
                }) { Text("Bersihkan") }
            },
            dismissButton = { TextButton({ confirmClear = false }) { Text("Batal") } }
        )
    }
}
