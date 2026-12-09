package com.agydock.shahid.feature.terminal

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agydock.shahid.core.env.EnvPaths
import com.agydock.shahid.core.env.LinuxEnvironmentManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.UUID

class TerminalTabSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    private val context: Context
) {
    val lines = mutableStateListOf<String>()
    private var process: Process? = null
    private var writer: BufferedWriter? = null

    fun start(scope: kotlinx.coroutines.CoroutineScope) {
        if (process != null) return
        scope.launch(Dispatchers.IO) {
            try {
                val cmd = LinuxEnvironmentManager.resolveShellCommand(context, "exec sh -i")
                val pb = ProcessBuilder(cmd)
                pb.directory(EnvPaths.projectsDir(context))
                pb.environment().apply {
                    remove("LD_PRELOAD")
                    putAll(LinuxEnvironmentManager.buildProcessEnvironment(context))
                }
                pb.redirectErrorStream(true)
                val proc = pb.start()
                process = proc
                writer = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))
                lines.add("AgyDock shell ready (${EnvPaths.projectsDir(context).absolutePath})")

                BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        lines.add(line!!)
                        if (lines.size > 1000) lines.removeAt(0)
                    }
                }
            } catch (e: Exception) {
                lines.add("Shell error: ${e.message}")
            }
        }
    }

    fun sendInput(text: String) {
        lines.add("$ $text")
        runCatching {
            writer?.apply {
                write(text)
                write("\n")
                flush()
            }
        }
    }

    fun sendRawByte(seq: String) {
        runCatching {
            writer?.apply {
                write(seq)
                flush()
            }
        }
    }

    fun close() {
        runCatching { process?.destroyForcibly() }
        process = null
        writer = null
    }
}

@Composable
fun TerminalScreen(
    useTermuxStyle: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tabs = remember { mutableStateListOf<TerminalTabSession>() }
    var selectedIdx by remember { mutableIntStateOf(0) }
    var fontSizeSp by remember { mutableFloatStateOf(13f) }
    var commandInput by remember { mutableStateOf("") }
    var ctrlActive by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (tabs.isEmpty()) {
            val first = TerminalTabSession(title = "Shell 1", context = context)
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

    Column(modifier = modifier.fillMaxSize()) {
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
                    val next = TerminalTabSession(title = "Shell ${tabs.size + 1}", context = context)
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
                    val text = activeTab?.lines?.joinToString("\n").orEmpty()
                    cm.setPrimaryClip(ClipData.newPlainText("Terminal", text))
                }
            ) {
                Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy output")
            }
            IconButton(
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                    if (clip.isNotEmpty()) commandInput += clip
                }
            ) {
                Icon(Icons.Outlined.ContentPaste, contentDescription = "Paste")
            }
        }

        // Terminal output area with pinch-zoom
        val listState = rememberLazyListState()
        LaunchedEffect(activeTab?.lines?.size) {
            val count = activeTab?.lines?.size ?: 0
            if (count > 0) listState.animateScrollToItem(count - 1)
        }

        SelectionContainer(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(bgColor)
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
                    .padding(10.dp)
            ) {
                items(activeTab?.lines ?: emptyList()) { line ->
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

        // Extra key bar (Ctrl, Esc, Tab, arrows, symbols)
        Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val keys = listOf(
                    "CTRL" to null,
                    "ESC" to "\u001B",
                    "TAB" to "\t",
                    "←" to "\u001B[D",
                    "↓" to "\u001B[B",
                    "↑" to "\u001B[A",
                    "→" to "\u001B[C",
                    "|" to "|",
                    "/" to "/",
                    "~" to "~",
                    "CTRL+C" to "\u0003"
                )
                keys.forEach { (label, seq) ->
                    FilledTonalButton(
                        onClick = {
                            if (label == "CTRL") {
                                ctrlActive = !ctrlActive
                            } else if (seq != null) {
                                if (seq.length == 1 && seq[0] in listOf('|', '/', '~')) {
                                    commandInput += seq
                                } else {
                                    activeTab?.sendRawByte(seq)
                                }
                            }
                        },
                        modifier = Modifier.height(34.dp)
                    ) {
                        Text(
                            text = if (label == "CTRL" && ctrlActive) "CTRL*" else label,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }

        // Command input bar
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
                    if (ctrlActive && value.length == 1) {
                        val ch = value.lowercase()[0]
                        if (ch in 'a'..'z') {
                            activeTab?.sendRawByte((ch.code - 'a'.code + 1).toChar().toString())
                        }
                        ctrlActive = false
                        commandInput = ""
                    } else {
                        commandInput = value
                    }
                },
                placeholder = { Text("Enter shell command...") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = {
                    if (commandInput.isNotBlank()) {
                        activeTab?.sendInput(commandInput)
                        commandInput = ""
                    }
                }),
                modifier = Modifier.weight(1f)
            )
            FilledTonalButton(
                onClick = {
                    if (commandInput.isNotBlank()) {
                        activeTab?.sendInput(commandInput)
                        commandInput = ""
                    }
                }
            ) {
                Text("Run")
            }
        }
    }
}
