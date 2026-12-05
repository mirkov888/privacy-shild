package com.mora.shield

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.concurrent.thread

// =====================================================
// TerminalHub — tab Terminal di bilah bawah.
// Dua mode:
//  1) Linux (ala Z2Term): terminal chroot dengan UI
//     monospace, prompt, riwayat perintah, Ctrl+C.
//     Log bersama (Store.terminalLog) juga menampung
//     proses pasang distro & keluaran Shell Linux.
//  2) Android: terminal bawaan Mora Shield (route 8).
// =====================================================

private const val TERM_BASE = "/data/local/mora-linux"

fun ensureMountedTerm(id: String): Boolean {
    val r = "$TERM_BASE/$id"
    val chk = Root.sh("grep -q ' $r/proc ' /proc/mounts && echo 1 || echo 0")
    if (chk.out.trim() == "1") return true
    val script = """
        mkdir -p $r/proc $r/sys $r/dev $r/dev/pts $r/dev/shm $r/sdcard
        grep -q ' $r/proc ' /proc/mounts || mount -t proc proc $r/proc 2>/dev/null
        grep -q ' $r/sys ' /proc/mounts || mount -t sysfs sysfs $r/sys 2>/dev/null
        grep -q ' $r/dev ' /proc/mounts || mount -o bind /dev $r/dev 2>/dev/null
        grep -q ' $r/dev/pts ' /proc/mounts || mount -t devpts devpts $r/dev/pts 2>/dev/null
        grep -q ' $r/dev/shm ' /proc/mounts || mount -t tmpfs tmpfs $r/dev/shm 2>/dev/null
        grep -q ' $r/sdcard ' /proc/mounts || mount -o bind /sdcard $r/sdcard 2>/dev/null
        printf 'nameserver 8.8.8.8\nnameserver 1.1.1.1\n' > $r/etc/resolv.conf 2>/dev/null
        echo done
    """.trimIndent()
    return Root.sh(script).ok
}

/** Keadaan tab Terminal yang bertahan selama aplikasi hidup. */
private object TermHolder {
    val mode = mutableStateOf(0) // 0 = Linux, 1 = Android, 2 = PTY (TUI)
    val distros = mutableStateOf<List<String>>(emptyList())
    val selId = mutableStateOf("")
    val input = mutableStateOf("")
    val cwd = mutableStateOf("/root")
    val running = mutableStateOf(false)
    val proc = mutableStateOf<Process?>(null)
    val history = mutableStateOf<List<String>>(emptyList())
    val histIdx = mutableStateOf(0)
    val ptyDistros = mutableStateOf<List<String>>(emptyList())
    val ptySelId = mutableStateOf("")
}

@Composable
fun TerminalHubScreen() {
    var mode by TermHolder.mode // 0 = Linux, 1 = Android, 2 = PTY (TUI)

    Column(
        Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(mode == 0, { mode = 0 }, { Text("Linux (Z2Term)") })
            FilterChip(mode == 2, { mode = 2 }, { Text("PTY (TUI)") })
            FilterChip(mode == 1, { mode = 1 }, { Text("Terminal Android") })
        }
        when (mode) {
            0 -> LinuxTerminal()
            2 -> PtyMode()
            else -> Box(Modifier.weight(1f)) { TerminalScreen() }
        }
    }
}

@Composable
private fun PtyMode() {
    var distros by TermHolder.ptyDistros
    var selId by TermHolder.ptySelId

    LaunchedEffect(Unit) {
        thread {
            val res = Root.sh("ls $TERM_BASE 2>/dev/null")
            val list = res.out.lines().map { it.trim() }.filter { it.isNotBlank() }
            distros = list
            if (selId.isBlank() && list.isNotEmpty()) selId = list.first()
        }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (distros.isEmpty()) {
            Text(
                "Belum ada distro terpasang — pasang dulu lewat menu Linux (chroot).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                distros.forEach { d ->
                    FilterChip(selId == d, { selId = d }, { Text(d) })
                }
            }
            if (selId.isNotBlank()) {
                Box(Modifier.weight(1f)) { PtyTerminalView(selId) }
            }
        }
    }
}

@Composable
private fun LinuxTerminal() {
    val clipboard = LocalClipboardManager.current
    var distros by TermHolder.distros
    var selId by TermHolder.selId
    var input by TermHolder.input
    var cwd by TermHolder.cwd
    var running by TermHolder.running
    var proc by TermHolder.proc
    var history by TermHolder.history
    var histIdx by TermHolder.histIdx
    val listState = rememberLazyListState()

    fun loadDistros() {
        thread {
            val res = Root.sh("ls $TERM_BASE 2>/dev/null")
            val list = res.out.lines().map { it.trim() }.filter { it.isNotBlank() }
            distros = list
            if (selId.isBlank() && list.isNotEmpty()) selId = list.first()
        }
    }

    LaunchedEffect(Unit) { loadDistros() }

    LaunchedEffect(Store.terminalLog.size) {
        if (Store.terminalLog.isNotEmpty()) {
            listState.animateScrollToItem(Store.terminalLog.size - 1)
        }
    }

    fun runCmd(cmd: String) {
        if (running || selId.isBlank() || cmd.isBlank()) return
        running = true
        history = history + cmd
        histIdx = history.size
        Store.logTerminal("root@$selId:$cwd# $cmd")
        thread {
            try {
                if (!ensureMountedTerm(selId)) {
                    Store.logTerminal("Gagal mount chroot.")
                } else {
                    val r = "$TERM_BASE/$selId"
                    val inner = "export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin HOME=/root TERM=xterm; cd " +
                        Root.quote(cwd) + " 2>/dev/null; " + cmd + "; echo __MORA_PWD__=\\$(pwd)"
                    val p = ProcessBuilder("su", "-c", Root.chrootCmd(r, inner))
                        .redirectErrorStream(true).start()
                    proc = p
                    p.inputStream.bufferedReader().forEachLine { line ->
                        if (line.startsWith("__MORA_PWD__=")) {
                            cwd = line.removePrefix("__MORA_PWD__=").trim().ifBlank { cwd }
                        } else {
                            Store.logTerminal(line)
                        }
                    }
                    p.waitFor()
                }
            } catch (e: Exception) {
                Store.logTerminal("(gagal: ${e.message})")
            }
            proc = null
            running = false
        }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (distros.isEmpty()) {
            Text(
                "Belum ada distro terpasang. Pasang dulu dari Lainnya → Linux (chroot), lalu kembali ke sini. Proses pasang akan tampil di terminal ini.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedButton(onClick = { loadDistros() }) { Text("Periksa lagi") }
        } else {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                distros.forEach { id ->
                    FilterChip(selId == id, { selId = id; cwd = "/root" }, { Text(id) })
                }
                TextButton(onClick = { loadDistros() }) { Text("Muat ulang") }
            }
        }

        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(0xFF050807), RoundedCornerShape(12.dp))
                .padding(10.dp)
        ) {
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                items(Store.terminalLog) { line ->
                    Text(
                        line,
                        color = Color(0xFFB9E7C9),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                }
            }
        }

        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = {
                    proc?.destroy()
                    Store.logTerminal("^C")
                },
                enabled = running
            ) { Text("Ctrl+C") }
            OutlinedButton(
                onClick = {
                    if (history.isNotEmpty()) {
                        histIdx = (histIdx - 1).coerceAtLeast(0)
                        input = history[histIdx]
                    }
                },
                enabled = history.isNotEmpty()
            ) { Text("↑ Riwayat") }
            OutlinedButton(
                onClick = {
                    if (history.isNotEmpty()) {
                        histIdx = (histIdx + 1).coerceAtMost(history.size)
                        input = if (histIdx < history.size) history[histIdx] else ""
                    }
                },
                enabled = history.isNotEmpty()
            ) { Text("↓") }
            OutlinedButton(onClick = { Store.terminalLog.clear() }) { Text("Bersihkan") }
            OutlinedButton(
                onClick = {
                    clipboard.setText(AnnotatedString(Store.terminalLog.joinToString("\n")))
                    Store.message = "Log terminal disalin"
                }
            ) { Text("Salin") }
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                "root@${selId.ifBlank { "?" }}:$cwd#",
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                singleLine = true,
                enabled = !running && selId.isNotBlank(),
                placeholder = { Text("perintah…", fontFamily = FontFamily.Monospace) },
                textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    val cmd = input.trim()
                    input = ""
                    runCmd(cmd)
                }),
                modifier = Modifier.weight(1f)
            )
            Button(
                onClick = {
                    val cmd = input.trim()
                    input = ""
                    runCmd(cmd)
                },
                enabled = !running && selId.isNotBlank() && input.isNotBlank()
            ) { Text(if (running) "…" else "Kirim") }
        }
    }
}
