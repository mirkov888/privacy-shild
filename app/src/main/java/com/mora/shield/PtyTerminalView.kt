package com.mora.shield

import android.graphics.Paint
import android.graphics.Typeface
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.FileInputStream
import java.io.FileOutputStream
import kotlin.concurrent.thread

// =====================================================
// Tampilan terminal PTY: render Canvas monospace dari
// TerminalEmulator, masukan keyboard lunak + tombol
// khusus (Esc/Tab/Ctrl/panah), sesi chroot via su.
// =====================================================

private class PtySession(val fd: Int, val pid: Int) {
    val pfd: ParcelFileDescriptor = ParcelFileDescriptor.adoptFd(fd)
    val input: FileInputStream = FileInputStream(pfd.fileDescriptor)
    val output: FileOutputStream = FileOutputStream(pfd.fileDescriptor)
    @Volatile var alive = true
    @Volatile var stoppedByUser = false

    fun write(bytes: ByteArray) {
        try {
            output.write(bytes)
            output.flush()
        } catch (_: Exception) {
        }
    }

    fun writeText(text: String) = write(text.toByteArray(Charsets.UTF_8))

    fun close() {
        stoppedByUser = true
        alive = false
        try {
            PtyNative.killPid(pid, 9)
        } catch (_: Exception) {
        }
        try {
            pfd.close()
        } catch (_: Exception) {
        }
    }
}

/**
 * Sesi PTY per distro yang bertahan selama aplikasi hidup — pindah tab/menu
 * tidak mematikan shell; sesi hanya berakhir lewat tombol Hentikan, proses
 * selesai sendiri, atau aplikasi ditutup.
 */
private object PtyHolder {
    class State {
        val emulator = TerminalEmulator(80, 24)
        val session = mutableStateOf<PtySession?>(null)
        val tick = mutableStateOf(0)
        val status = mutableStateOf("PTY belum dimulai.")
        val scrollOffset = mutableStateOf(0)
        val ctrlMode = mutableStateOf(false)
    }

    private val states = mutableMapOf<String, State>()

    @Synchronized
    fun stateFor(id: String): State = states.getOrPut(id) { State() }
}

@Composable
fun PtyTerminalView(selId: String) {
    val st = remember(selId) { PtyHolder.stateFor(selId) }
    val emulator = st.emulator
    var session by st.session
    var tick by st.tick
    var status by st.status
    var ctrlMode by st.ctrlMode
    var scrollOffset by st.scrollOffset
    var inputText by remember { mutableStateOf(" ") }
    val focusRequester = remember { FocusRequester() }
    val density = LocalDensity.current

    val textSizePx = with(density) { 13.sp.toPx() }
    val paint = remember {
        Paint().apply {
            typeface = Typeface.MONOSPACE
            textSize = textSizePx
            isAntiAlias = true
        }
    }
    val charWidth = remember { paint.measureText("M") }
    val lineHeight = remember {
        val fm = paint.fontMetrics
        fm.descent - fm.ascent
    }

    fun sendText(text: String) {
        val s = session ?: return
        scrollOffset = 0
        if (ctrlMode && text.length == 1) {
            val c = text[0].uppercaseChar()
            if (c in 'A'..'Z') {
                s.write(byteArrayOf((c - 'A' + 1).toByte()))
                ctrlMode = false
                return
            }
            ctrlMode = false
        }
        s.writeText(text)
    }

    fun sendBytes(bytes: ByteArray) {
        scrollOffset = 0
        session?.write(bytes)
    }

    fun stopSession() {
        session?.close()
        session = null
        status = "Sesi PTY dihentikan."
    }

    fun startSession(cols: Int, rows: Int) {
        if (session != null) return
        emulator.clear()
        scrollOffset = 0
        tick++
        status = "Memulai PTY di $selId…"
        thread {
            if (!ensureMountedTerm(selId)) {
                status = "Gagal mount chroot $selId."
                return@thread
            }
            val cmd = "su -c \"chroot /data/local/mora-linux/$selId /bin/sh -l\""
            val created = try {
                PtyNative.create(cmd, rows, cols)
            } catch (e: Exception) {
                null
            }
            if (created == null) {
                status = "Gagal membuat PTY (native)."
                return@thread
            }
            val s = PtySession(created[0], created[1])
            session = s
            status = "PTY berjalan di $selId (ketuk layar untuk keyboard)."
            thread {
                val buf = ByteArray(8192)
                try {
                    while (s.alive) {
                        val n = s.input.read(buf)
                        if (n < 0) break
                        if (n > 0) {
                            emulator.feed(buf.copyOf(n))
                            tick++
                        }
                    }
                } catch (_: Exception) {
                }
                val code = try {
                    PtyNative.waitPid(s.pid)
                } catch (_: Exception) {
                    -1
                }
                if (session === s) {
                    session = null
                    status = if (s.stoppedByUser) {
                        "Sesi PTY dihentikan."
                    } else {
                        "Proses selesai (kode $code). Ketuk Mulai untuk sesi baru."
                    }
                }
            }
        }
    }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (session == null) {
                Button(onClick = { startSession(emulator.cols, emulator.rows) }) { Text("Mulai PTY") }
            } else {
                OutlinedButton(onClick = { stopSession() }) { Text("Hentikan") }
            }
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        BoxWithConstraints(
            Modifier.fillMaxWidth().weight(1f)
                .background(Color(TermCell.DEFAULT_BG))
        ) {
            val cols = maxOf(20, (maxWidth.value * density.density / charWidth).toInt())
            val rows = maxOf(8, (maxHeight.value * density.density / lineHeight).toInt())

            // Sesuaikan ukuran emulator + PTY dengan ukuran tampilan
            if (cols != emulator.cols || rows != emulator.rows) {
                emulator.resize(cols, rows)
                session?.let { PtyNative.resize(it.fd, rows, cols) }
            }

            Canvas(
                Modifier.fillMaxSize()
                    .pointerInput(Unit) {
                        detectTapGestures { focusRequester.requestFocus() }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { _, dragAmount ->
                            val lines = (dragAmount.y / lineHeight).toInt()
                            if (lines != 0) {
                                synchronized(emulator.lock) {
                                    scrollOffset = (scrollOffset + lines).coerceIn(0, emulator.scrollback.size)
                                }
                            }
                        }
                    }
            ) {
                // Baca tick di fase gambar agar Canvas selalu digambar ulang saat data masuk
                @Suppress("UNUSED_EXPRESSION") tick
                synchronized(emulator.lock) {
                    val totalLines = emulator.scrollback.size + emulator.rows
                    val endLine = totalLines - scrollOffset
                    val startLine = maxOf(0, endLine - emulator.rows)
                    var screenRow = 0
                    for (lineIdx in startLine until endLine) {
                        val y = screenRow * lineHeight
                        val cells: Array<TermCell> = if (lineIdx < emulator.scrollback.size) {
                            emulator.scrollback[lineIdx]
                        } else {
                            Array(emulator.cols) { x -> emulator.cellAt(x, lineIdx - emulator.scrollback.size) }
                        }
                        var runStart = 0
                        while (runStart < emulator.cols) {
                            val first = cells.getOrNull(runStart) ?: break
                            var runEnd = runStart + 1
                            while (runEnd < emulator.cols) {
                                val c = cells.getOrNull(runEnd) ?: break
                                if (c.fg != first.fg || c.bg != first.bg || c.bold != first.bold || c.inverse != first.inverse) break
                                runEnd++
                            }
                            val fg = if (first.inverse) first.bg else first.fg
                            val bg = if (first.inverse) first.fg else first.bg
                            if (bg != TermCell.DEFAULT_BG) {
                                drawRect(
                                    color = Color(bg),
                                    topLeft = androidx.compose.ui.geometry.Offset(runStart * charWidth, y),
                                    size = androidx.compose.ui.geometry.Size((runEnd - runStart) * charWidth, lineHeight)
                                )
                            }
                            val text = buildString {
                                for (x in runStart until runEnd) append(cells[x].ch)
                            }
                            if (text.isNotBlank()) {
                                paint.color = fg
                                paint.isFakeBoldText = first.bold
                                drawContext.canvas.nativeCanvas.drawText(
                                    text, runStart * charWidth, y - paint.fontMetrics.ascent, paint
                                )
                            }
                            runStart = runEnd
                        }
                        screenRow++
                    }
                    // Kursor
                    if (emulator.cursorVisible && scrollOffset == 0) {
                        val cx = emulator.cursorX * charWidth
                        val cy = emulator.cursorY * lineHeight
                        drawRect(
                            color = Color(TermCell.DEFAULT_FG),
                            topLeft = androidx.compose.ui.geometry.Offset(cx, cy),
                            size = androidx.compose.ui.geometry.Size(charWidth, lineHeight)
                        )
                        val cell = emulator.cellAt(emulator.cursorX, emulator.cursorY)
                        if (cell.ch != ' ') {
                            paint.color = TermCell.DEFAULT_BG
                            paint.isFakeBoldText = cell.bold
                            drawContext.canvas.nativeCanvas.drawText(
                                cell.ch.toString(), cx, cy - paint.fontMetrics.ascent, paint
                            )
                        }
                    }
                }
            }

            // Lapisan masukan keyboard (tak terlihat, kecil agar tidak menutupi terminal)
            BasicTextField(
                value = inputText,
                onValueChange = { new ->
                    when {
                        new.length > inputText.length -> sendText(new.substring(inputText.length))
                        new.length < inputText.length -> repeat(inputText.length - new.length) {
                            sendBytes(byteArrayOf(0x7F))
                        }
                    }
                    inputText = " "
                },
                modifier = Modifier.size(1.dp).focusRequester(focusRequester),
                textStyle = androidx.compose.ui.text.TextStyle(color = Color.Transparent),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.Transparent),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.None),
                keyboardActions = KeyboardActions(onDone = { sendBytes(byteArrayOf(0x0D)) }),
                singleLine = true
            )
        }

        // Tombol khusus terminal
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            FilterChip(false, { sendBytes(byteArrayOf(0x1B)) }, { Text("Esc") })
            FilterChip(false, { sendBytes(byteArrayOf(0x09)) }, { Text("Tab") })
            FilterChip(ctrlMode, { ctrlMode = !ctrlMode }, { Text("Ctrl") })
            FilterChip(false, { sendBytes(byteArrayOf(0x03)) }, { Text("^C") })
            FilterChip(false, { sendBytes(byteArrayOf(0x04)) }, { Text("^D") })
            FilterChip(false, { sendBytes(byteArrayOf(0x1A)) }, { Text("^Z") })
            FilterChip(false, { sendBytes(byteArrayOf(0x0C)) }, { Text("^L") })
            FilterChip(false, { sendText("\u001B[A") }, { Text("↑") })
            FilterChip(false, { sendText("\u001B[B") }, { Text("↓") })
            FilterChip(false, { sendText("\u001B[D") }, { Text("←") })
            FilterChip(false, { sendText("\u001B[C") }, { Text("→") })
            FilterChip(false, { sendText("\u001B[H") }, { Text("Home") })
            FilterChip(false, { sendText("\u001B[F") }, { Text("End") })
            FilterChip(false, { sendText("\u001B[5~") }, { Text("PgUp") })
            FilterChip(false, { sendText("\u001B[6~") }, { Text("PgDn") })
            FilterChip(false, { sendText("/") }, { Text("/") })
            FilterChip(false, { sendText("-") }, { Text("-") })
            FilterChip(false, { sendText("|") }, { Text("|") })
            FilterChip(false, { sendText("~") }, { Text("~") })
        }
    }
}
