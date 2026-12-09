package com.agydock.shahid.feature.terminal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight

/**
 * VT100/ANSI terminal screen buffer supporting cursor movement, SGR colors,
 * line erase, screen clear, scrollback, and alternate screen buffer (vim/nano/htop).
 */
class AnsiScreenBuffer(
    initialRows: Int = 24,
    initialCols: Int = 80,
    private val maxScrollback: Int = 1000
) {
    var rows: Int = initialRows.coerceAtLeast(4)
        private set
    var cols: Int = initialCols.coerceAtLeast(10)
        private set

    private data class Cell(
        val ch: Char = ' ',
        val fg: Color? = null,
        val bg: Color? = null,
        val bold: Boolean = false
    )

    private var grid = Array(rows) { Array(cols) { Cell() } }
    private var altGrid: Array<Array<Cell>>? = null
    private val scrollback = ArrayDeque<Array<Cell>>()

    private var cursorRow = 0
    private var cursorCol = 0
    private var savedRow = 0
    private var savedCol = 0

    private var curFg: Color? = null
    private var curBg: Color? = null
    private var curBold = false

    private enum class ParseState { TEXT, ESC, CSI, OSC }
    private var state = ParseState.TEXT
    private val seqBuf = StringBuilder()

    @Synchronized
    fun resize(newRows: Int, newCols: Int) {
        val r = newRows.coerceAtLeast(4)
        val c = newCols.coerceAtLeast(10)
        if (r == rows && c == cols) return
        val newGrid = Array(r) { rowIdx ->
            Array(c) { colIdx ->
                if (rowIdx < rows && colIdx < cols) grid[rowIdx][colIdx] else Cell()
            }
        }
        rows = r
        cols = c
        grid = newGrid
        cursorRow = cursorRow.coerceIn(0, rows - 1)
        cursorCol = cursorCol.coerceIn(0, cols - 1)
    }

    @Synchronized
    fun feed(text: String) {
        for (ch in text) {
            when (state) {
                ParseState.TEXT -> handleTextChar(ch)
                ParseState.ESC -> when (ch) {
                    '[' -> {
                        seqBuf.clear()
                        state = ParseState.CSI
                    }
                    ']' -> {
                        seqBuf.clear()
                        state = ParseState.OSC
                    }
                    '7' -> {
                        savedRow = cursorRow
                        savedCol = cursorCol
                        state = ParseState.TEXT
                    }
                    '8' -> {
                        cursorRow = savedRow.coerceIn(0, rows - 1)
                        cursorCol = savedCol.coerceIn(0, cols - 1)
                        state = ParseState.TEXT
                    }
                    else -> state = ParseState.TEXT
                }
                ParseState.CSI -> {
                    if (ch in '@'..'~') {
                        handleCsi(seqBuf.toString(), ch)
                        state = ParseState.TEXT
                    } else {
                        seqBuf.append(ch)
                    }
                }
                ParseState.OSC -> {
                    if (ch == '\u0007' || ch == '\u001B') {
                        state = ParseState.TEXT
                    }
                }
            }
        }
    }

    private fun handleTextChar(ch: Char) {
        when (ch) {
            '\u001B' -> state = ParseState.ESC
            '\r' -> cursorCol = 0
            '\n' -> lineFeed()
            '\b' -> if (cursorCol > 0) cursorCol--
            '\t' -> {
                val nextTab = ((cursorCol / 8) + 1) * 8
                cursorCol = nextTab.coerceAtMost(cols - 1)
            }
            '\u0007' -> Unit
            else -> if (ch >= ' ') {
                if (cursorCol >= cols) {
                    cursorCol = 0
                    lineFeed()
                }
                grid[cursorRow][cursorCol] = Cell(ch, curFg, curBg, curBold)
                cursorCol++
            }
        }
    }

    private fun lineFeed() {
        if (cursorRow < rows - 1) {
            cursorRow++
        } else {
            if (altGrid == null) {
                scrollback.addLast(grid[0])
                while (scrollback.size > maxScrollback) scrollback.removeFirst()
            }
            for (r in 0 until rows - 1) {
                grid[r] = grid[r + 1]
            }
            grid[rows - 1] = Array(cols) { Cell() }
        }
    }

    private fun handleCsi(paramsStr: String, cmd: Char) {
        val clean = paramsStr.removePrefix("?")
        val params = if (clean.isEmpty()) emptyList() else clean.split(';').map { it.toIntOrNull() ?: 0 }
        val p0 = params.getOrElse(0) { 0 }

        when (cmd) {
            'A' -> cursorRow = (cursorRow - p0.coerceAtLeast(1)).coerceAtLeast(0)
            'B' -> cursorRow = (cursorRow + p0.coerceAtLeast(1)).coerceAtMost(rows - 1)
            'C' -> cursorCol = (cursorCol + p0.coerceAtLeast(1)).coerceAtMost(cols - 1)
            'D' -> cursorCol = (cursorCol - p0.coerceAtLeast(1)).coerceAtLeast(0)
            'H', 'f' -> {
                val r = (params.getOrElse(0) { 1 } - 1).coerceIn(0, rows - 1)
                val c = (params.getOrElse(1) { 1 } - 1).coerceIn(0, cols - 1)
                cursorRow = r
                cursorCol = c
            }
            'J' -> when (p0) {
                0 -> {
                    for (c in cursorCol until cols) grid[cursorRow][c] = Cell()
                    for (r in cursorRow + 1 until rows) grid[r] = Array(cols) { Cell() }
                }
                2, 3 -> {
                    for (r in 0 until rows) grid[r] = Array(cols) { Cell() }
                    cursorRow = 0
                    cursorCol = 0
                }
            }
            'K' -> when (p0) {
                0 -> for (c in cursorCol until cols) grid[cursorRow][c] = Cell()
                1 -> for (c in 0..cursorCol.coerceAtMost(cols - 1)) grid[cursorRow][c] = Cell()
                2 -> grid[cursorRow] = Array(cols) { Cell() }
            }
            'm' -> handleSgr(if (params.isEmpty()) listOf(0) else params)
            'h' -> if (paramsStr.contains("1049") || paramsStr.contains("47")) {
                if (altGrid == null) {
                    altGrid = grid
                    grid = Array(rows) { Array(cols) { Cell() } }
                    cursorRow = 0
                    cursorCol = 0
                }
            }
            'l' -> if (paramsStr.contains("1049") || paramsStr.contains("47")) {
                altGrid?.let {
                    grid = it
                    altGrid = null
                }
            }
        }
    }

    private fun handleSgr(codes: List<Int>) {
        for (code in codes) {
            when (code) {
                0 -> {
                    curFg = null; curBg = null; curBold = false
                }
                1 -> curBold = true
                22 -> curBold = false
                39 -> curFg = null
                49 -> curBg = null
                in 30..37 -> curFg = ansiColor(code - 30, bright = false)
                in 90..97 -> curFg = ansiColor(code - 90, bright = true)
                in 40..47 -> curBg = ansiColor(code - 40, bright = false)
                in 100..107 -> curBg = ansiColor(code - 100, bright = true)
            }
        }
    }

    private fun ansiColor(idx: Int, bright: Boolean): Color = when (idx) {
        0 -> if (bright) Color(0xFF757575) else Color(0xFF212121)
        1 -> if (bright) Color(0xFFFF5252) else Color(0xFFD32F2F)
        2 -> if (bright) Color(0xFF69F0AE) else Color(0xFF388E3C)
        3 -> if (bright) Color(0xFFFFD740) else Color(0xFFFBC02D)
        4 -> if (bright) Color(0xFF448AFF) else Color(0xFF1976D2)
        5 -> if (bright) Color(0xFFE040FB) else Color(0xFF7B1FA2)
        6 -> if (bright) Color(0xFF18FFFF) else Color(0xFF0097A7)
        else -> if (bright) Color(0xFFFFFFFF) else Color(0xFFE0E0E0)
    }

    @Synchronized
    fun renderLines(defaultFg: Color): List<AnnotatedString> {
        val allRows = if (altGrid == null) scrollback.toList() + grid.toList() else grid.toList()
        return allRows.map { row ->
            val lastNonEmpty = row.indexOfLast { it.ch != ' ' || it.bg != null }
            val len = (lastNonEmpty + 1).coerceAtLeast(0)
            buildAnnotatedString {
                for (i in 0 until len) {
                    val cell = row[i]
                    val start = length
                    append(cell.ch)
                    val fg = cell.fg ?: defaultFg
                    if (cell.fg != null || cell.bg != null || cell.bold) {
                        addStyle(
                            SpanStyle(
                                color = fg,
                                background = cell.bg ?: Color.Unspecified,
                                fontWeight = if (cell.bold) FontWeight.Bold else null
                            ),
                            start,
                            start + 1
                        )
                    }
                }
            }
        }
    }

    @Synchronized
    fun plainText(): String {
        val allRows = if (altGrid == null) scrollback.toList() + grid.toList() else grid.toList()
        return allRows.joinToString("\n") { row ->
            row.joinToString("") { it.ch.toString() }.trimEnd()
        }.trimEnd()
    }
}
