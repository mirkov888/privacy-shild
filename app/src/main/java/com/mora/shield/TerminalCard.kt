package com.mora.shield

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

private data class TerminalEntry(val command: String, val output: String, val exitCode: Int?, val root: Boolean)

private val QUICK_COMMANDS = listOf(
    "id",
    "uname -a",
    "getprop ro.build.version.release",
    "df -h",
    "ip addr",
    "cat /sys/class/net/eth0/speed",
    "dumpsys battery | head -20",
    "cat /proc/meminfo | head -5",
    "pm list packages -3 | wc -l",
    "logcat -d -t 20"
)

@Composable
fun TerminalCard() {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var command by remember { mutableStateOf("") }
    var rootMode by remember { mutableStateOf(false) }
    var running by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf("") }
    var cwd by remember { mutableStateOf("/sdcard") }
    var timeoutSec by remember { mutableStateOf(15L) }
    var fontScale by remember { mutableStateOf(1) } // 0 kecil, 1 normal, 2 besar
    var showExitCode by remember { mutableStateOf(true) }
    var searchQuery by remember { mutableStateOf("") }
    var activeProcess by remember { mutableStateOf<Process?>(null) }
    val history = remember { mutableStateListOf<TerminalEntry>() }
    val tint = MaterialTheme.colorScheme.primaryContainer
    val ink = MaterialTheme.colorScheme.onPrimaryContainer

    fun execute() {
        val requested = command.trim()
        if (requested.isEmpty() || running) return
        val useRoot = rootMode
        val startCwd = cwd
        val timeout = timeoutSec
        command = ""
        running = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runTerminalCommand(requested, useRoot, timeout, startCwd) { proc -> activeProcess = proc }
            }
            cwd = result.third
            history.add(0, TerminalEntry(requested, result.first, result.second, useRoot))
            if (history.size > 30) history.removeAt(history.lastIndex)
            activeProcess = null
            running = false
        }
    }

    fun stop() {
        activeProcess?.let { proc ->
            proc.destroy()
            if (proc.isAlive) proc.destroyForcibly()
        }
    }

    val visibleHistory = if (panel == "search" && searchQuery.isNotBlank()) {
        history.filter {
            it.command.contains(searchQuery, ignoreCase = true) ||
                it.output.contains(searchQuery, ignoreCase = true)
        }
    } else {
        history
    }

    val outputStyle = when (fontScale) {
        0 -> MaterialTheme.typography.bodySmall
        2 -> MaterialTheme.typography.bodyLarge
        else -> MaterialTheme.typography.bodyMedium
    }

    Column(
        modifier = Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Spacer(Modifier.heightIn(min = 12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val actions = listOf("search", "saved", "history", "device", "settings")
            actions.forEach { action ->
                Surface(
                    modifier = Modifier.size(48.dp),
                    shape = CircleShape, color = tint
                ) {
                    IconButton(onClick = { panel = if (panel == action) "" else action }) {
                        when (action) {
                            "search" -> Icon(Icons.Default.Search, contentDescription = "Cari output", tint = ink)
                            "saved" -> Icon(Icons.Default.Star, contentDescription = "Perintah cepat", tint = ink)
                            "history" -> Icon(Icons.Default.List, contentDescription = "Riwayat", tint = ink)
                            "device" -> Icon(Icons.Default.Info, contentDescription = "Info perangkat", tint = ink)
                            else -> Icon(Icons.Default.Settings, contentDescription = "Pengaturan terminal", tint = ink)
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Terminal Mora", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold)
            Surface(shape = RoundedCornerShape(28.dp), color = if (rootMode) MaterialTheme.colorScheme.primary else tint,
                modifier = Modifier.clickable { rootMode = !rootMode }) {
                Text(if (rootMode) "Root aktif" else "Root", modifier = Modifier.padding(horizontal = 25.dp, vertical = 15.dp),
                    color = if (rootMode) MaterialTheme.colorScheme.onPrimary else ink,
                    fontWeight = FontWeight.SemiBold)
            }
        }
        Text(
            "Direktori: $cwd",
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            OutlinedTextField(
                value = command, onValueChange = { command = it.take(2000) },
                modifier = Modifier.weight(1f), placeholder = { Text("Masukkan perintah shell") },
                singleLine = false, minLines = 1, maxLines = 3,
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { execute() })
            )
            if (running) {
                Box(contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(40.dp))
                    FilledIconButton(onClick = { stop() }, modifier = Modifier.size(56.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Hentikan perintah")
                    }
                }
            } else {
                FilledIconButton(
                    onClick = { execute() },
                    enabled = command.isNotBlank(),
                    modifier = Modifier.size(56.dp)
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = "Jalankan perintah", modifier = Modifier.size(28.dp))
                }
            }
        }
        if (panel.isNotEmpty()) {
            Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(when(panel) {
                            "search" -> "Cari output"
                            "saved" -> "Perintah cepat"
                            "history" -> "Riwayat"
                            "device" -> "Info perangkat"
                            else -> "Pengaturan terminal"
                        }, modifier = Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        TextButton(onClick = { panel = "" }) { Text("Tutup") }
                    }
                    when(panel) {
                        "saved" -> QUICK_COMMANDS.forEach { item ->
                            TextButton(onClick = { command = item; panel = "" }) { Text(item, fontFamily = FontFamily.Monospace) }
                        }
                        "device" -> {
                            InfoList(listOf(
                                "Model" to (Build.MODEL ?: "-"),
                                "Android" to (Build.VERSION.RELEASE ?: "-"),
                                "SDK" to Build.VERSION.SDK_INT.toString(),
                                "Root" to if (Store.rootOk == true) "Tersedia" else "Tidak terdeteksi",
                                "Direktori kerja" to cwd
                            ))
                            TextButton(onClick = { command = "getprop ro.product.model; getprop ro.build.version.release"; panel = "" }) {
                                Text("Isi perintah info perangkat")
                            }
                        }
                        "settings" -> {
                            Text("Batas waktu perintah", style = MaterialTheme.typography.labelLarge)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(15L, 30L, 60L, 120L).forEach { option ->
                                    if (timeoutSec == option) {
                                        Button(onClick = { timeoutSec = option }) { Text("${option}s") }
                                    } else {
                                        OutlinedButton(onClick = { timeoutSec = option }) { Text("${option}s") }
                                    }
                                }
                            }
                            Text("Ukuran teks output", style = MaterialTheme.typography.labelLarge)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(0 to "Kecil", 1 to "Normal", 2 to "Besar").forEach { (value, label) ->
                                    if (fontScale == value) {
                                        Button(onClick = { fontScale = value }) { Text(label) }
                                    } else {
                                        OutlinedButton(onClick = { fontScale = value }) { Text(label) }
                                    }
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Tampilkan kode keluar", modifier = Modifier.weight(1f))
                                Switch(checked = showExitCode, onCheckedChange = { showExitCode = it })
                            }
                            Text("Root hanya digunakan jika tombol Root aktif menyala. Perintah dijalankan secara lokal. Direktori kerja (cd) diteruskan antarperintah.")
                        }
                        "search" -> {
                            OutlinedTextField(
                                value = searchQuery,
                                onValueChange = { searchQuery = it },
                                label = { Text("Kata kunci") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                if (searchQuery.isBlank()) "Ketik untuk menyaring riwayat di bawah."
                                else "${visibleHistory.size} dari ${history.size} entri cocok.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        "history" -> {
                            val pastCommands = history.map { it.command }.distinct()
                            if (pastCommands.isEmpty()) {
                                Text("Belum ada perintah yang dijalankan.")
                            } else {
                                pastCommands.forEach { past ->
                                    TextButton(onClick = { command = past; panel = "" }) {
                                        Text(past, fontFamily = FontFamily.Monospace)
                                    }
                                }
                            }
                            TextButton(onClick = { history.clear() }, enabled = history.isNotEmpty()) {
                                Icon(Icons.Default.Delete, contentDescription = null)
                                Text(" Hapus riwayat")
                            }
                        }
                    }
                }
            }
        }
        Column(modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (visibleHistory.isEmpty()) {
                Text(
                    if (history.isEmpty()) "Belum ada output. Jalankan perintah untuk mulai."
                    else "Tidak ada entri yang cocok dengan pencarian.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            visibleHistory.forEach { entry ->
                Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text((if (entry.root) "# " else "$ ") + entry.command,
                            fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                        if (showExitCode) {
                            Text("Kode keluar: ${entry.exitCode ?: "timeout/error"}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (entry.exitCode == 0) MaterialTheme.colorScheme.onSurfaceVariant
                                else MaterialTheme.colorScheme.error)
                        }
                        SelectionContainer {
                            Text(entry.output.ifBlank { "(tidak ada output)" },
                                fontFamily = FontFamily.Monospace,
                                style = outputStyle)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = { clipboard.setText(AnnotatedString(entry.output)) }) { Text("Salin") }
                            TextButton(onClick = { command = entry.command }) { Text("Pakai lagi") }
                            TextButton(onClick = {
                                Store.pendingExplain = "Perintah shell: ${entry.command}\n\nOutput:\n${entry.output.take(4000)}"
                                Store.requestedTab = 18
                            }) { Text("Jelaskan AI") }
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), horizontalArrangement = Arrangement.End) {
            FilledTonalButton(
                onClick = { history.clear() },
                enabled = history.isNotEmpty(),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Bersihkan")
            }
            Spacer(Modifier.width(10.dp))
            FilledTonalButton(
                onClick = { scope.launch { clipboard.getText()?.text?.let { command += it } } },
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Tempel")
            }
        }
    }
}

/**
 * Jalankan perintah shell dengan direktori kerja yang diteruskan antarperintah:
 * perintah dibungkus agar `cd` bertahan dan `pwd` terakhir dibaca kembali.
 * Mengembalikan Triple(output, exitCode, direktoriBaru).
 */
private fun runTerminalCommand(
    command: String,
    root: Boolean,
    timeoutSec: Long,
    cwd: String,
    onProcess: (Process) -> Unit
): Triple<String, Int?, String> {
    val quotedCwd = "'" + cwd.replace("'", "'\\''") + "'"
    val wrapped = "cd $quotedCwd; $command; __ec=${'$'}?; echo __MORA_CWD__; pwd; exit ${'$'}__ec"
    return try {
        val process = if (root) {
            ProcessBuilder("su", "-c", wrapped)
        } else {
            ProcessBuilder("/system/bin/sh", "-c", wrapped)
        }.redirectErrorStream(true).start()
        onProcess(process)

        val output = StringBuilder()
        var truncated = false
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        synchronized(output) {
                            if (output.length < 24_000) output.append(line).append('\n') else truncated = true
                        }
                    }
                }
            }
        }
        reader.isDaemon = true
        reader.start()

        val finished = process.waitFor(timeoutSec, TimeUnit.SECONDS)
        val exit: Int?
        if (!finished) {
            process.destroy()
            if (process.isAlive) process.destroyForcibly()
            reader.join(500)
            exit = null
        } else {
            reader.join(1000)
            exit = process.exitValue()
        }

        val raw = synchronized(output) { output.toString() }
        val marker = "\n__MORA_CWD__\n"
        val idx = raw.lastIndexOf(marker)
        var cleanOutput: String
        var newCwd = cwd
        when {
            idx >= 0 -> {
                cleanOutput = raw.substring(0, idx).trimEnd('\n')
                newCwd = raw.substring(idx + marker.length).lineSequence().firstOrNull()?.trim()?.ifBlank { cwd } ?: cwd
            }
            raw.startsWith("__MORA_CWD__\n") -> {
                cleanOutput = ""
                newCwd = raw.removePrefix("__MORA_CWD__\n").lineSequence().firstOrNull()?.trim()?.ifBlank { cwd } ?: cwd
            }
            else -> cleanOutput = raw.trimEnd('\n')
        }
        if (!finished) cleanOutput += "\n[WAKTU HABIS: $timeoutSec detik]"
        if (truncated) cleanOutput += "\n[output dipotong pada 24.000 karakter]"
        Triple(cleanOutput.take(24_500), exit, newCwd)
    } catch (error: Exception) {
        Triple(error.message ?: error.javaClass.simpleName, null, cwd)
    }
}
