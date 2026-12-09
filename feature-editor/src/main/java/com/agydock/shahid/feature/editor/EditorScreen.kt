package com.agydock.shahid.feature.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CreateNewFolder
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.UnfoldLess
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agydock.shahid.core.agy.SecurePrefs
import com.agydock.shahid.core.env.EnvPaths
import com.agydock.shahid.core.env.EnvRunner
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

private const val MAX_EDITOR_BYTES = 1_500_000L

data class OpenEditorTab(
    val file: File,
    val content: String,
    val isSaved: Boolean = true,
    val isTooLarge: Boolean = false,
    val undoStack: List<String> = emptyList(),
    val redoStack: List<String> = emptyList()
)

private val KEYWORDS = setOf(
    "fun", "val", "var", "class", "object", "interface", "package", "import", "return",
    "if", "else", "when", "for", "while", "suspend", "private", "public", "override",
    "def", "async", "await", "function", "const", "let", "export", "true", "false", "null"
)

private class SimpleSyntaxTransformation : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val src = text.text
        val highlighted = buildAnnotatedString {
            append(src)
            Regex("//.*|#.*").findAll(src).forEach { m ->
                addStyle(SpanStyle(color = Color(0xFF5F6368)), m.range.first, m.range.last + 1)
            }
            Regex("\"([^\"\\\\]|\\\\.)*\"").findAll(src).forEach { m ->
                addStyle(SpanStyle(color = Color(0xFF137333)), m.range.first, m.range.last + 1)
            }
            Regex("\\b[a-zA-Z_][a-zA-Z0-9_]*\\b").findAll(src).forEach { m ->
                if (m.value in KEYWORDS) {
                    addStyle(SpanStyle(color = Color(0xFF1A73E8)), m.range.first, m.range.last + 1)
                }
            }
        }
        return TransformedText(highlighted, OffsetMapping.Identity)
    }
}

@Composable
fun EditorScreen(
    projectDir: File? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val rootDir = remember(projectDir) {
        (projectDir ?: EnvPaths.projectsDir(context)).apply { if (!exists()) mkdirs() }
    }

    var currentDir by remember(rootDir) { mutableStateOf(rootDir) }
    var files by remember { mutableStateOf<List<File>>(emptyList()) }
    val tabs = remember { mutableStateListOf<OpenEditorTab>() }
    var selectedTabIdx by remember { mutableIntStateOf(0) }
    var showTree by remember { mutableStateOf(true) }
    var foldBraces by remember { mutableStateOf(false) }

    var showSearch by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }

    var showNewFileDialog by remember { mutableStateOf(false) }
    var newFileName by remember { mutableStateOf("") }

    var showGitDialog by remember { mutableStateOf(false) }
    var gitOutput by remember { mutableStateOf("") }
    var commitMessage by remember { mutableStateOf("") }
    var cloneUrl by remember { mutableStateOf("") }
    var gitPat by remember {
        mutableStateOf(runCatching { SecurePrefs.get(context).getString("github_pat", "") ?: "" }.getOrDefault(""))
    }

    fun refreshTree() {
        files = currentDir.listFiles()
            ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            ?: emptyList()
    }

    fun updateActiveContent(newText: String) {
        val tab = tabs.getOrNull(selectedTabIdx) ?: return
        if (tab.isTooLarge || newText == tab.content) return
        val newUndo = (tab.undoStack + tab.content).takeLast(30)
        tabs[selectedTabIdx] = tab.copy(
            content = newText,
            isSaved = false,
            undoStack = newUndo,
            redoStack = emptyList()
        )
    }

    LaunchedEffect(currentDir) { refreshTree() }

    val activeTab = tabs.getOrNull(selectedTabIdx)

    LaunchedEffect(activeTab?.content, activeTab?.file) {
        val tab = activeTab ?: return@LaunchedEffect
        if (!tab.isSaved && !tab.isTooLarge) {
            delay(800)
            runCatching { tab.file.writeText(tab.content) }
            val idx = tabs.indexOfFirst { it.file == tab.file }
            if (idx >= 0) tabs[idx] = tabs[idx].copy(isSaved = true)
        }
    }

    if (showNewFileDialog) {
        AlertDialog(
            onDismissRequest = { showNewFileDialog = false },
            title = { Text("Create File") },
            text = {
                OutlinedTextField(
                    value = newFileName,
                    onValueChange = { newFileName = it },
                    placeholder = { Text("e.g. Main.kt or notes.md") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    val name = newFileName.trim()
                    if (name.isNotEmpty()) {
                        val f = File(currentDir, name)
                        f.parentFile?.mkdirs()
                        if (!f.exists()) f.createNewFile()
                        tabs.add(OpenEditorTab(f, f.readText()))
                        selectedTabIdx = tabs.lastIndex
                        refreshTree()
                    }
                    newFileName = ""
                    showNewFileDialog = false
                }) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showNewFileDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showGitDialog) {
        AlertDialog(
            onDismissRequest = { showGitDialog = false },
            title = { Text("Git Integration") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(onClick = {
                            scope.launch { gitOutput = EnvRunner.exec(context, "git init", rootDir).output }
                        }) { Text("Init") }
                        OutlinedButton(onClick = {
                            scope.launch { gitOutput = EnvRunner.exec(context, "git status -sb", rootDir).output }
                        }) { Text("Status") }
                        OutlinedButton(onClick = {
                            scope.launch { gitOutput = EnvRunner.exec(context, "git diff --stat", rootDir).output.ifBlank { "No unstaged diff." } }
                        }) { Text("Diff") }
                        OutlinedButton(onClick = {
                            scope.launch { gitOutput = EnvRunner.exec(context, "git pull", rootDir).output }
                        }) { Text("Pull") }
                        OutlinedButton(onClick = {
                            scope.launch { gitOutput = EnvRunner.exec(context, "git push", rootDir).output }
                        }) { Text("Push") }
                    }
                    OutlinedTextField(
                        value = commitMessage,
                        onValueChange = { commitMessage = it },
                        label = { Text("Commit message") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(onClick = {
                        val msg = commitMessage.trim().ifEmpty { "Update from AgyDock" }.replace("\"", "\\\"")
                        scope.launch {
                            gitOutput = EnvRunner.exec(context, "git add -A && git commit -m \"$msg\"", rootDir).output
                            commitMessage = ""
                        }
                    }) { Text("Add & Commit") }

                    OutlinedTextField(
                        value = gitPat,
                        onValueChange = {
                            gitPat = it
                            runCatching { SecurePrefs.get(context).edit().putString("github_pat", it.trim()).apply() }
                        },
                        label = { Text("GitHub PAT (Keystore-encrypted)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = cloneUrl,
                        onValueChange = { cloneUrl = it },
                        label = { Text("Clone HTTPS URL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(onClick = {
                        val url = cloneUrl.trim()
                        if (url.startsWith("https://")) {
                            val authedUrl = if (gitPat.isNotBlank() && !url.contains("@")) {
                                url.replaceFirst("https://", "https://${gitPat.trim()}@")
                            } else url
                            scope.launch {
                                val res = EnvRunner.exec(context, "git clone \"$authedUrl\"", rootDir.parentFile ?: rootDir)
                                gitOutput = res.output.replace(gitPat.trim(), "***")
                                refreshTree()
                            }
                        }
                    }) { Text("Clone Repo") }

                    if (gitOutput.isNotBlank()) {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                            Text(
                                text = gitOutput.takeLast(1500),
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showGitDialog = false }) { Text("Close") }
            }
        )
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Top toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(onClick = { showTree = !showTree }) {
                Text(if (showTree) "Hide Tree" else "Tree")
            }
            IconButton(onClick = { showNewFileDialog = true }) {
                Icon(Icons.AutoMirrored.Outlined.NoteAdd, contentDescription = "New file")
            }
            IconButton(onClick = {
                val folder = File(currentDir, "folder_${System.currentTimeMillis() % 1000}")
                folder.mkdirs()
                refreshTree()
            }) {
                Icon(Icons.Outlined.CreateNewFolder, contentDescription = "New folder")
            }
            IconButton(
                onClick = {
                    val tab = activeTab ?: return@IconButton
                    val prev = tab.undoStack.lastOrNull() ?: return@IconButton
                    tabs[selectedTabIdx] = tab.copy(
                        content = prev,
                        isSaved = false,
                        undoStack = tab.undoStack.dropLast(1),
                        redoStack = tab.redoStack + tab.content
                    )
                },
                enabled = activeTab?.undoStack?.isNotEmpty() == true
            ) { Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = "Undo") }
            IconButton(
                onClick = {
                    val tab = activeTab ?: return@IconButton
                    val next = tab.redoStack.lastOrNull() ?: return@IconButton
                    tabs[selectedTabIdx] = tab.copy(
                        content = next,
                        isSaved = false,
                        undoStack = tab.undoStack + tab.content,
                        redoStack = tab.redoStack.dropLast(1)
                    )
                },
                enabled = activeTab?.redoStack?.isNotEmpty() == true
            ) { Icon(Icons.AutoMirrored.Outlined.Redo, contentDescription = "Redo") }
            IconButton(onClick = { showSearch = !showSearch }) {
                Icon(Icons.Outlined.Search, contentDescription = "Find & Replace")
            }
            IconButton(onClick = { foldBraces = !foldBraces }) {
                Icon(
                    if (foldBraces) Icons.Outlined.UnfoldMore else Icons.Outlined.UnfoldLess,
                    contentDescription = "Toggle code folding"
                )
            }
            OutlinedButton(onClick = {
                showGitDialog = true
                scope.launch {
                    gitOutput = EnvRunner.exec(context, "git status -sb", rootDir).output
                }
            }) { Text("Git") }
        }

        if (showSearch && activeTab != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = findQuery,
                    onValueChange = { findQuery = it },
                    placeholder = { Text("Find") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = replaceQuery,
                    onValueChange = { replaceQuery = it },
                    placeholder = { Text("Replace") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = {
                    if (findQuery.isNotEmpty()) {
                        updateActiveContent(activeTab.content.replace(findQuery, replaceQuery))
                    }
                }) { Text("All") }
            }
        }

        if (tabs.isNotEmpty()) {
            ScrollableTabRow(selectedTabIndex = selectedTabIdx.coerceIn(0, tabs.lastIndex)) {
                tabs.forEachIndexed { idx, tab ->
                    Tab(
                        selected = idx == selectedIdxSafe(selectedTabIdx, tabs.size),
                        onClick = { selectedTabIdx = idx },
                        text = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(tab.file.name + if (!tab.isSaved) "*" else "")
                                Spacer(Modifier.width(4.dp))
                                IconButton(onClick = {
                                    tabs.removeAt(idx)
                                    if (selectedTabIdx >= tabs.size) selectedTabIdx = (tabs.size - 1).coerceAtLeast(0)
                                }) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Close")
                                }
                            }
                        }
                    )
                }
            }
        }

        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (showTree) {
                LazyColumn(
                    modifier = Modifier
                        .width(150.dp)
                        .padding(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (currentDir != rootDir) {
                        item {
                            Text(
                                text = ".. (Up)",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { currentDir = currentDir.parentFile ?: rootDir }
                                    .padding(6.dp)
                            )
                        }
                    }
                    items(files, key = { it.absolutePath }) { f ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (f.isDirectory) {
                                        currentDir = f
                                    } else {
                                        val existing = tabs.indexOfFirst { it.file == f }
                                        if (existing >= 0) {
                                            selectedTabIdx = existing
                                        } else {
                                            val tooLarge = f.length() > MAX_EDITOR_BYTES
                                            val text = if (tooLarge) {
                                                "File too large for in-app editor (${f.length() / 1024} KB). Open in Terminal."
                                            } else {
                                                runCatching { f.readText() }.getOrDefault("")
                                            }
                                            tabs.add(OpenEditorTab(f, text, isTooLarge = tooLarge))
                                            selectedTabIdx = tabs.lastIndex
                                        }
                                    }
                                }
                                .padding(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                if (f.isDirectory) Icons.Outlined.Folder else Icons.Outlined.Description,
                                contentDescription = null
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(f.name, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(10.dp)
            ) {
                when {
                    activeTab == null -> Text(
                        "Select or create a file to start editing.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    activeTab.isTooLarge -> Text(
                        activeTab.content,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    foldBraces -> {
                        val folded = remember(activeTab.content) {
                            activeTab.content.replace(Regex("\\{[^{}]*\\}", RegexOption.DOT_MATCHES_ALL), "{ ... }")
                        }
                        Text(text = folded, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
                    }
                    else -> BasicTextField(
                        value = activeTab.content,
                        onValueChange = ::updateActiveContent,
                        textStyle = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        visualTransformation = remember { SimpleSyntaxTransformation() },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

private fun selectedIdxSafe(idx: Int, size: Int): Int =
    if (size <= 0) 0 else idx.coerceIn(0, size - 1)
