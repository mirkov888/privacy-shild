package com.mora.shield

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharsetDecoder
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

// =====================================================
// Jembatan JNI ke PTY native (libmora_pty.so).
// =====================================================

object PtyNative {
    init {
        System.loadLibrary("mora_pty")
    }

    /** Buat PTY + jalankan perintah. Mengembalikan [masterFd, pid] atau null. */
    external fun create(cmd: String, rows: Int, cols: Int): IntArray?
    external fun resize(fd: Int, rows: Int, cols: Int)
    external fun waitPid(pid: Int): Int
    external fun closeFd(fd: Int)
    external fun killPid(pid: Int, sig: Int)
}

// =====================================================
// Emulator terminal VT100/xterm sederhana: buffer sel,
// parser escape ANSI (CSI/SGR/alt-screen/scroll region),
// cukup untuk TUI seperti vim, htop, Hermes, agy.
// =====================================================

data class TermCell(
    var ch: Char = ' ',
    var fg: Int = DEFAULT_FG,
    var bg: Int = DEFAULT_BG,
    var bold: Boolean = false,
    var inverse: Boolean = false
) {
    companion object {
        const val DEFAULT_FG = 0xFFD8E2DC.toInt()
        const val DEFAULT_BG = 0xFF0B100E.toInt()
    }
}

private val ANSI_16 = intArrayOf(
    0xFF000000.toInt(), 0xFFCD3131.toInt(), 0xFF0DBC79.toInt(), 0xFFE5E510.toInt(),
    0xFF2472C8.toInt(), 0xFFBC3FBC.toInt(), 0xFF11A8CD.toInt(), 0xFFE5E5E5.toInt(),
    0xFF666666.toInt(), 0xFFF14C4C.toInt(), 0xFF23D18B.toInt(), 0xFFF5F543.toInt(),
    0xFF3B8EEA.toInt(), 0xFFD670D6.toInt(), 0xFF29B8DB.toInt(), 0xFFFFFFFF.toInt()
)

private fun color256(n: Int): Int {
    if (n < 16) return ANSI_16[n]
    if (n >= 232) {
        val v = 8 + (n - 232) * 10
        return (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    }
    val idx = n - 16
    val r = idx / 36
    val g = (idx % 36) / 6
    val b = idx % 6
    fun conv(c: Int) = if (c == 0) 0 else 55 + c * 40
    return (0xFF shl 24) or (conv(r) shl 16) or (conv(g) shl 8) or conv(b)
}

class TerminalEmulator(var cols: Int, var rows: Int) {
    val lock = Any()
    private var grid: Array<Array<TermCell>> = newGrid(cols, rows)
    val scrollback = ArrayDeque<Array<TermCell>>()
    var cursorX = 0
        private set
    var cursorY = 0
        private set
    var cursorVisible = true
        private set

    private var curFg = TermCell.DEFAULT_FG
    private var curBg = TermCell.DEFAULT_BG
    private var curBold = false
    private var curInverse = false

    private var scrollTop = 0
    private var scrollBottom = rows - 1
    private var wrapMode = true
    private var pendingWrap = false

    private var savedX = 0
    private var savedY = 0
    private var savedFg = TermCell.DEFAULT_FG
    private var savedBg = TermCell.DEFAULT_BG
    private var savedBold = false
    private var savedInverse = false

    // Layar alternatif (vim dll.)
    private var altGrid: Array<Array<TermCell>>? = null
    private var mainGrid: Array<Array<TermCell>>? = null
    private var altSavedX = 0
    private var altSavedY = 0

    private enum class State { GROUND, ESC, CSI, OSC, CHARSET, DCS }
    private var state = State.GROUND
    private val csiParams = StringBuilder()
    private var csiPrivate = false

    private val decoder: CharsetDecoder = StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    private var leftover: ByteArray = ByteArray(0)

    private fun newGrid(c: Int, r: Int): Array<Array<TermCell>> =
        Array(r) { Array(c) { TermCell() } }

    fun cellAt(x: Int, y: Int): TermCell = grid[y][x]

    /** Bersihkan layar + scrollback (sesi baru). */
    fun clear() {
        synchronized(lock) { reset() }
    }

    fun resize(newCols: Int, newRows: Int) {
        synchronized(lock) {
            if (newCols == cols && newRows == rows) return
            val old = grid
            val fresh = newGrid(newCols, newRows)
            for (y in 0 until minOf(newRows, rows)) {
                for (x in 0 until minOf(newCols, cols)) {
                    fresh[y][x] = old[y][x]
                }
            }
            grid = fresh
            cols = newCols
            rows = newRows
            scrollTop = 0
            scrollBottom = newRows - 1
            cursorX = cursorX.coerceIn(0, newCols - 1)
            cursorY = cursorY.coerceIn(0, newRows - 1)
            altGrid = null
            mainGrid = null
        }
    }

    fun feed(bytes: ByteArray) {
        synchronized(lock) {
            val all = if (leftover.isEmpty()) bytes else leftover + bytes
            val inBuf = ByteBuffer.wrap(all)
            val outBuf = CharBuffer.allocate(all.size + 16)
            val result = decoder.decode(inBuf, outBuf, false)
            leftover = if (inBuf.hasRemaining()) {
                ByteArray(inBuf.remaining()).also { inBuf.get(it) }
            } else ByteArray(0)
            outBuf.flip()
            while (outBuf.hasRemaining()) {
                processChar(outBuf.get())
            }
            if (result.isOverflow) {
                // sangat jarang; abaikan sisa
            }
        }
    }

    private fun processChar(c: Char) {
        when (state) {
            State.GROUND -> when (c) {
                '\u001B' -> state = State.ESC
                '\n' -> lineFeed()
                '\r' -> { cursorX = 0; pendingWrap = false }
                '\b' -> { if (cursorX > 0) cursorX--; pendingWrap = false }
                '\t' -> {
                    val next = ((cursorX / 8) + 1) * 8
                    cursorX = minOf(next, cols - 1)
                    pendingWrap = false
                }
                '\u0007' -> { /* bel */ }
                '\u000E', '\u000F' -> { /* shift charset: abaikan */ }
                else -> if (c >= ' ') putChar(c)
            }
            State.ESC -> when (c) {
                '[' -> { state = State.CSI; csiParams.clear(); csiPrivate = false }
                ']' -> state = State.OSC
                'P' -> state = State.DCS
                '(', ')', '*', '+' -> state = State.CHARSET
                'M' -> { reverseIndex(); state = State.GROUND }
                'D' -> { lineFeed(); state = State.GROUND }
                'E' -> { cursorX = 0; lineFeed(); state = State.GROUND }
                '7' -> { saveCursor(); state = State.GROUND }
                '8' -> { restoreCursor(); state = State.GROUND }
                'c' -> { reset(); state = State.GROUND }
                else -> state = State.GROUND
            }
            State.CHARSET -> state = State.GROUND
            State.OSC -> {
                if (c == '\u0007') state = State.GROUND
                // ST (ESC \) ditangani kasar: ESC mengakhiri juga
                else if (c == '\u001B') state = State.ESC
            }
            State.DCS -> {
                if (c == '\u001B') state = State.ESC
            }
            State.CSI -> {
                when {
                    c == '?' && csiParams.isEmpty() -> csiPrivate = true
                    c in '0'..'9' || c == ';' || c == ':' -> csiParams.append(c)
                    c in '\u0040'..'\u007E' -> {
                        handleCsi(c)
                        state = State.GROUND
                    }
                    else -> { /* abaikan */ }
                }
            }
        }
    }

    private fun params(): List<Int> {
        if (csiParams.isEmpty()) return emptyList()
        return csiParams.toString().split(';').map { it.toIntOrNull() ?: 0 }
    }

    private fun param(index: Int, default: Int): Int {
        val p = params()
        val v = p.getOrNull(index) ?: return default
        return if (v == 0) default else v
    }

    private fun handleCsi(final: Char) {
        when (final) {
            'A' -> cursorY = maxOf(scrollTop, cursorY - param(0, 1))
            'B' -> cursorY = minOf(scrollBottom, cursorY + param(0, 1))
            'C' -> cursorX = minOf(cols - 1, cursorX + param(0, 1))
            'D' -> cursorX = maxOf(0, cursorX - param(0, 1))
            'E' -> { cursorY = minOf(scrollBottom, cursorY + param(0, 1)); cursorX = 0 }
            'F' -> { cursorY = maxOf(scrollTop, cursorY - param(0, 1)); cursorX = 0 }
            'G', '`' -> cursorX = (param(0, 1) - 1).coerceIn(0, cols - 1)
            'H', 'f' -> {
                cursorY = (param(0, 1) - 1).coerceIn(0, rows - 1)
                cursorX = (param(1, 1) - 1).coerceIn(0, cols - 1)
            }
            'd' -> cursorY = (param(0, 1) - 1).coerceIn(0, rows - 1)
            'e' -> cursorY = minOf(rows - 1, cursorY + param(0, 1))
            'J' -> eraseDisplay(param(0, 0))
            'K' -> eraseLine(param(0, 0))
            'L' -> insertLines(param(0, 1))
            'M' -> deleteLines(param(0, 1))
            'P' -> deleteChars(param(0, 1))
            '@' -> insertBlankChars(param(0, 1))
            'S' -> scrollUp(param(0, 1))
            'T' -> scrollDown(param(0, 1))
            'X' -> {
                val n = param(0, 1)
                for (x in cursorX until minOf(cols, cursorX + n)) grid[cursorY][x] = blankCell()
            }
            'm' -> applySgr()
            'r' -> {
                scrollTop = (param(0, 1) - 1).coerceIn(0, rows - 1)
                scrollBottom = (param(1, rows) - 1).coerceIn(0, rows - 1)
                if (scrollBottom < scrollTop) scrollBottom = scrollTop
                cursorX = 0
                cursorY = scrollTop
            }
            's' -> saveCursor()
            'u' -> restoreCursor()
            'h' -> setModes(true)
            'l' -> setModes(false)
            else -> { /* abaikan */ }
        }
        pendingWrap = false
    }

    private fun setModes(on: Boolean) {
        for (mode in params()) {
            if (csiPrivate) {
                when (mode) {
                    25 -> cursorVisible = on
                    47, 1047, 1049 -> if (on) enterAltScreen() else exitAltScreen()
                    1048 -> if (on) saveCursor() else restoreCursor()
                    else -> { /* mouse/bracketed paste dll: abaikan */ }
                }
            } else {
                when (mode) {
                    7 -> wrapMode = on
                    else -> { }
                }
            }
        }
    }

    private fun enterAltScreen() {
        if (altGrid != null) return
        mainGrid = grid
        altSavedX = cursorX
        altSavedY = cursorY
        grid = newGrid(cols, rows)
        altGrid = grid
        cursorX = 0
        cursorY = 0
    }

    private fun exitAltScreen() {
        val main = mainGrid ?: return
        grid = main
        mainGrid = null
        altGrid = null
        cursorX = altSavedX.coerceIn(0, cols - 1)
        cursorY = altSavedY.coerceIn(0, rows - 1)
    }

    private fun applySgr() {
        val p = params()
        if (p.isEmpty()) {
            resetAttrs()
            return
        }
        var i = 0
        while (i < p.size) {
            when (val code = p[i]) {
                0 -> resetAttrs()
                1 -> curBold = true
                2, 3, 4 -> { /* redup/miring/garis bawah: abaikan tampilan */ }
                7 -> curInverse = true
                22 -> curBold = false
                27 -> curInverse = false
                in 30..37 -> curFg = ANSI_16[code - 30]
                38 -> {
                    if (i + 2 < p.size && p[i + 1] == 5) {
                        curFg = color256(p[i + 2])
                        i += 2
                    } else if (i + 4 < p.size && p[i + 1] == 2) {
                        curFg = (0xFF shl 24) or (p[i + 2] shl 16) or (p[i + 3] shl 8) or p[i + 4]
                        i += 4
                    }
                }
                39 -> curFg = TermCell.DEFAULT_FG
                in 40..47 -> curBg = ANSI_16[code - 40]
                48 -> {
                    if (i + 2 < p.size && p[i + 1] == 5) {
                        curBg = color256(p[i + 2])
                        i += 2
                    } else if (i + 4 < p.size && p[i + 1] == 2) {
                        curBg = (0xFF shl 24) or (p[i + 2] shl 16) or (p[i + 3] shl 8) or p[i + 4]
                        i += 4
                    }
                }
                49 -> curBg = TermCell.DEFAULT_BG
                in 90..97 -> curFg = ANSI_16[code - 90 + 8]
                in 100..107 -> curBg = ANSI_16[code - 100 + 8]
                else -> { }
            }
            i++
        }
    }

    private fun resetAttrs() {
        curFg = TermCell.DEFAULT_FG
        curBg = TermCell.DEFAULT_BG
        curBold = false
        curInverse = false
    }

    private fun blankCell(): TermCell = TermCell(' ', curFg, curBg)

    private fun putChar(c: Char) {
        if (pendingWrap) {
            cursorX = 0
            lineFeed()
            pendingWrap = false
        }
        val cell = grid[cursorY][cursorX]
        cell.ch = c
        cell.fg = curFg
        cell.bg = curBg
        cell.bold = curBold
        cell.inverse = curInverse
        if (cursorX == cols - 1) {
            if (wrapMode) pendingWrap = true
        } else {
            cursorX++
        }
    }

    private fun lineFeed() {
        if (cursorY == scrollBottom) {
            scrollUp(1)
        } else if (cursorY < rows - 1) {
            cursorY++
        }
    }

    private fun reverseIndex() {
        if (cursorY == scrollTop) scrollDown(1) else if (cursorY > 0) cursorY--
    }

    private fun scrollUp(n: Int) {
        repeat(n) {
            // Baris teratas wilayah gulir masuk scrollback (hanya layar utama, wilayah penuh)
            if (altGrid == null && scrollTop == 0) {
                scrollback.addLast(grid[scrollTop].map { it.copy() }.toTypedArray())
                while (scrollback.size > 500) scrollback.removeFirst()
            }
            for (y in scrollTop until scrollBottom) {
                grid[y] = grid[y + 1]
            }
            grid[scrollBottom] = Array(cols) { blankCell() }
        }
    }

    private fun scrollDown(n: Int) {
        repeat(n) {
            for (y in scrollBottom downTo scrollTop + 1) {
                grid[y] = grid[y - 1]
            }
            grid[scrollTop] = Array(cols) { blankCell() }
        }
    }

    private fun insertLines(n: Int) {
        if (cursorY < scrollTop || cursorY > scrollBottom) return
        repeat(n) {
            for (y in scrollBottom downTo cursorY + 1) grid[y] = grid[y - 1]
            grid[cursorY] = Array(cols) { blankCell() }
        }
    }

    private fun deleteLines(n: Int) {
        if (cursorY < scrollTop || cursorY > scrollBottom) return
        repeat(n) {
            for (y in cursorY until scrollBottom) grid[y] = grid[y + 1]
            grid[scrollBottom] = Array(cols) { blankCell() }
        }
    }

    private fun deleteChars(n: Int) {
        val row = grid[cursorY]
        for (x in cursorX until cols) {
            row[x] = if (x + n < cols) row[x + n] else blankCell()
        }
    }

    private fun insertBlankChars(n: Int) {
        val row = grid[cursorY]
        for (x in cols - 1 downTo cursorX) {
            row[x] = if (x - n >= cursorX) row[x - n] else blankCell()
        }
    }

    private fun eraseDisplay(mode: Int) {
        when (mode) {
            0 -> {
                eraseLine(0)
                for (y in cursorY + 1 until rows) grid[y] = Array(cols) { blankCell() }
            }
            1 -> {
                eraseLine(1)
                for (y in 0 until cursorY) grid[y] = Array(cols) { blankCell() }
            }
            2, 3 -> {
                for (y in 0 until rows) grid[y] = Array(cols) { blankCell() }
                if (mode == 3) scrollback.clear()
            }
        }
    }

    private fun eraseLine(mode: Int) {
        val row = grid[cursorY]
        when (mode) {
            0 -> for (x in cursorX until cols) row[x] = blankCell()
            1 -> for (x in 0..cursorX) row[x] = blankCell()
            2 -> for (x in 0 until cols) row[x] = blankCell()
        }
    }

    private fun saveCursor() {
        savedX = cursorX
        savedY = cursorY
        savedFg = curFg
        savedBg = curBg
        savedBold = curBold
        savedInverse = curInverse
    }

    private fun restoreCursor() {
        cursorX = savedX.coerceIn(0, cols - 1)
        cursorY = savedY.coerceIn(0, rows - 1)
        curFg = savedFg
        curBg = savedBg
        curBold = savedBold
        curInverse = savedInverse
    }

    private fun reset() {
        grid = newGrid(cols, rows)
        scrollback.clear()
        cursorX = 0
        cursorY = 0
        scrollTop = 0
        scrollBottom = rows - 1
        resetAttrs()
        altGrid = null
        mainGrid = null
    }
}
