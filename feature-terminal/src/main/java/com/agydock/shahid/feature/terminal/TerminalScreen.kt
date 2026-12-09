package com.agydock.shahid.feature.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agydock.shahid.core.env.EnvPaths
import com.agydock.shahid.core.env.EnvRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID

class TerminalTabSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    private val context: Context,
    private val projectDir: File
) {
    val screen = AnsiScreenBuffer()
    val renderTick = mutableIntStateOf(0)

    private var pid: Int = -1
    private var pfd: ParcelFileDescriptor? = null
    private var outStream: FileOutputStream? = null
    private var currentRows = 24
    private var currentCols = 80

    fun start(scope: CoroutineScope) {
        if (pid > 0) return
        scope.launch(Dispatchers.IO) {
            try {
                EnvPaths.ensureBaseDirs(context)
                val cwd = if (projectDir.exists()) projectDir else EnvPaths.projectsDir(context)
                val cmd = EnvRunner.resolveShellCommand(context, "exec bash -l || exec sh -l || exec sh")
                val envMap = EnvRunner.buildProcessEnvironment(context)
                val envArr = envMap.entries.map { "${it.key}=${it.value}" }.toTypedArray()

                val pair = PtyBridge.createPtyProcess(
                    cmd = cmd.toTypedArray(),
                    cwd = cwd.absolutePath,
                    envp = envArr,
                    rows = currentRows,
                    cols = currentCols
                )
                pid = pair[0]
                val fd = pair[1]
                if (pid <= 0 || fd < 0) {
                    screen.feed("Failed to spawn PTY (pid=$pid, fd=$fd)\r\n")
                    renderTick.intValue++
                    return@launch
                }

                val wrapped = PtyBridge.wrapFd(fd)
                pfd = wrapped
                outStream = FileOutputStream(wrapped.fileDescriptor)
                val inStream = FileInputStream(wrapped.fileDescriptor)
                val buf = ByteArray(8192)
                var read: Int
                while (inStream.read(buf).also { read = it } > 0) {
                    val chunk = String(buf, 0, read, Charsets.UTF_8)
                    screen.feed(chunk)
                    withContext(Dispatchers.Main) {
                        renderTick.intValue++
                    }
                }
                val exit = PtyBridge.waitForExit(pid)
                screen.feed("\r\n[Process exited ($exit)]\r\n")
                withContext(Dispatchers.Main) { renderTick.intValue++ }
            } catch (e: Exception) {
                screen.feed("\r\n[PTY error: ${e.message}]\r\n")
                withContext(Dispatchers.Main) { renderTick.intValue++ }
            }
        }
    }

    fun resize(rows: Int, cols: Int) {
        if (rows == currentRows && cols == currentCols) return
        currentRows = rows.coerceAtLeast(4)
        currentCols = cols.coerceAtLeast(10)
        screen.resize(currentRows, currentCols)
        pfd?.fd?.let { fd ->
            runCatching { PtyBridge.resizePty(fd, currentRows, currentCols) }
        }
        renderTick.intValue++
    }

    fun writeBytes(text: String) {
        runCatching {
            outStream?.write(text.toByteArray(Charsets.UTF_8))
            outStream?.flush()
        }
    }

    fun close() {
        val fd = pfd?.fd ?: -1
        if (pid > 0) {
            runCatching { PtyBridge.killPtyProcess(pid, fd) }
        }
        runCatching { pfd?.close() }
        pid = -1
        pfd = null
        outStream = null
    }
}

@Composable
fun TerminalScreen(
    useTermuxStyle: Boolean = false,
    projectDir: File? = null,
    initialFontSizeSp: Float = 13f,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val tabs = remember { mutableStateListOf<TerminalTabSession>() }
    var selectedIdx by remember { mutableIntStateOf(0) }
    var fontSizeSp by remember(initialFontSizeSp) { mutableFloatStateOf(initialFontSizeSp) }
    var commandInput by remember { mutableStateOf("") }
    var ctrlActive by remember { mutableStateOf(false) }
    var altActive by remember { mutableStateOf(false) }

    val baseDir = remember(projectDir) {
        (projectDir ?: EnvPaths.projectsDir(context)).apply { if (!exists()) mkdirs() }
    }

    LaunchedEffect(Unit) {
        if (tabs.isEmpty()) {
            val first = TerminalTabSession(title = "Shell 1", context = context, projectDir = baseDir)
            first.start(scope)
            tabs.add(first)
        }
    }

    DisposableEffect(Unit) {
        onDispose { tabs.forEach { it.close() } }
    }

    val activeTab = tabs.getOrNull(selectedIdx)
    val bgColor = if (useTermuxStyle) Color(0xFF121212) else MaterialTheme.colorScheme.surface
    val fgColor = if (useTermuxStyle) Color(0xFFE8EAED) else MaterialTheme.colorScheme.onSurface

    val tick = activeTab?.renderTick?.intValue ?: 0
    val renderedLines: List<AnnotatedString> = remember(tick, fgColor, activeTab) {
        activeTab?.screen?.renderLines(fgColor) ?: emptyList()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .onPreviewKeyEvent { ev ->
                if (ev.nativeKeyEvent.action == KeyEvent.ACTION_DOWN) {
                    when (ev.nativeKeyEvent.keyCode) {
                        KeyEvent.KEYCODE_VOLUME_UP -> {
                            ctrlActive = !ctrlActive
                            true
                        }
                        KeyEvent.KEYCODE_VOLUME_DOWN -> {
                            altActive = !altActive
                            true
                        }
                        else -> false
                    }
                } else {
                    false
                }
            }
    ) {
        // Tab bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (tabs.isNotEmpty()) {
                ScrollableTabRow(
                    selectedTabIndex = selectedIdx.coerceIn(0, (tabs.size - 1).coerceAtLeast(0)),
                    modifier = Modifier.weight(1f),
                    edgePadding = 8.dp
                ) {
                    tabs.forEachIndexed { idx, tab ->
                        Tab(
                            selected = idx == selectedIdx,
                            onClick = { selectedIdx = idx },
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(tab.title)
                                    if (tabs.size > 1) {
                                        Spacer(Modifier.width(4.dp))
                                        IconButton(
                                            onClick = {
                                                tab.close()
                                                tabs.removeAt(idx)
                                                if (selectedIdx >= tabs.size) selectedIdx = (tabs.size - 1).coerceAtLeast(0)
                                            }
                                        ) {
                                            Icon(Icons.Outlined.Close, contentDescription = "Close tab")
                                        }
                                    }
                                }
                            }
                        )
                    }
                }
            }
            IconButton(
                onClick = {
                    val next = TerminalTabSession(title = "Shell ${tabs.size + 1}", context = context, projectDir = baseDir)
                    next.start(scope)
                    tabs.add(next)
                    selectedIdx = tabs.lastIndex
                }
            ) {
                Icon(Icons.Outlined.Add, contentDescription = "New terminal tab")
            }
            IconButton(
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val text = activeTab?.screen?.plainText().orEmpty()
                    cm.setPrimaryClip(ClipData.newPlainText("Terminal", text))
                }
            ) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy output")
            }
            IconButton(
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                    if (clip.isNotEmpty()) activeTab?.writeBytes(clip)
                }
            ) {
                Icon(Icons.Outlined.ContentPaste, contentDescription = "Paste")
            }
        }

        // Terminal PTY viewport with resize + pinch-zoom
        val listState = rememberLazyListState()
        LaunchedEffect(renderedLines.size) {
            if (renderedLines.isNotEmpty()) listState.animateScrollToItem(renderedLines.lastIndex)
        }

        SelectionContainer(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(bgColor)
                .onSizeChanged { size ->
                    val charW = with(density) { (fontSizeSp * 0.6f).sp.toPx() }.coerceAtLeast(6f)
                    val charH = with(density) { (fontSizeSp * 1.35f).sp.toPx() }.coerceAtLeast(10f)
                    val cols = (size.width / charW).toInt().coerceIn(20, 200)
                    val rows = (size.height / charH).toInt().coerceIn(6, 100)
                    activeTab?.resize(rows, cols)
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, _, zoom, _ ->
                        fontSizeSp = (fontSizeSp * zoom).coerceIn(9f, 24f)
                    }
                }
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(8.dp)
            ) {
                items(renderedLines) { line ->
                    Text(
                        text = line,
                        color = fgColor,
                        fontFamily = FontFamily.Monospace,
                        fontSize = fontSizeSp.sp,
                        lineHeight = (fontSizeSp * 1.35f).sp
                    )
                }
            }
        }

        // Extra key bar (Ctrl, Alt, Esc, Tab, arrows, symbols)
        Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val keys = listOf(
                    "CTRL" to null,
                    "ALT" to null,
                    "ESC" to "\u001B",
                    "TAB" to "\t",
                    "←" to "\u001B[D",
                    "↓" to "\u001B[B",
                    "↑" to "\u001B[A",
                    "→" to "\u001B[C",
                    "|" to "|",
                    "/" to "/",
                    "-" to "-",
                    "~" to "~",
                    "CTRL+C" to "\u0003"
                )
                keys.forEach { (label, seq) ->
                    FilledTonalButton(
                        onClick = {
                            when (label) {
                                "CTRL" -> ctrlActive = !ctrlActive
                                "ALT" -> altActive = !altActive
                                else -> if (seq != null) {
                                    activeTab?.writeBytes(seq)
                                }
                            }
                        },
                        modifier = Modifier.height(34.dp)
                    ) {
                        val display = when {
                            label == "CTRL" && ctrlActive -> "CTRL*"
                            label == "ALT" && altActive -> "ALT*"
                            else -> label
                        }
                        Text(display, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
                    }
                }
            }
        }

        // Input bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = commandInput,
                onValueChange = { value ->
                    if ((ctrlActive || altActive) && value.length == 1) {
                        val ch = value.lowercase()[0]
                        if (ctrlActive && ch in 'a'..'z') {
                            activeTab?.writeBytes((ch.code - 'a'.code + 1).toChar().toString())
                        } else if (altActive) {
                            activeTab?.writeBytes("\u001B$ch")
                        }
                        ctrlActive = false
                        altActive = false
                        commandInput = ""
                    } else {
                        commandInput = value
                    }
                },
                placeholder = { Text("Send command to PTY...") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    activeTab?.writeBytes("$commandInput\n")
                    commandInput = ""
                }),
                modifier = Modifier.weight(1f)
            )
            FilledTonalButton(
                onClick = {
                    activeTab?.writeBytes("$commandInput\n")
                    commandInput = ""
                }
            ) {
                Text("Send")
            }
        }
    }
}
