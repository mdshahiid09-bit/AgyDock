package com.agydock.shahid.feature.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.agydock.shahid.core.agy.AgyCliClient
import com.agydock.shahid.core.agy.AgyDefaults
import com.agydock.shahid.core.agy.AgyModelInfo
import com.agydock.shahid.core.agy.AgyService
import com.agydock.shahid.core.agy.ChatSessionStore
import com.agydock.shahid.core.agy.ChatStreamEvent
import com.agydock.shahid.core.agy.PersistedChatSession

@Composable
fun ChatScreen(
    currentProjectPath: String? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val events by AgyService.events.collectAsState()
    val isRunning by AgyService.isRunning.collectAsState()
    val tokenUsage by AgyService.tokenUsage.collectAsState()
    val pendingPermissions by AgyService.pendingPermissions.collectAsState()
    val activeConvId by AgyService.activeConversationId.collectAsState()

    var models by remember { mutableStateOf(AgyDefaults.fallbackModels) }
    var isOfflineModels by remember { mutableStateOf(true) }
    var selectedModel by remember { mutableStateOf(AgyDefaults.fallbackModels.first()) }
    var showModelMenu by remember { mutableStateOf(false) }

    val savedSessions = remember { mutableStateListOf<PersistedChatSession>() }
    var activeSessionId by remember { mutableStateOf(AgyService.activeSessionId) }
    var input by remember { mutableStateOf("") }
    val attachments = remember { mutableStateListOf<Uri>() }

    val attachLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        attachments.addAll(uris)
    }

    LaunchedEffect(Unit) {
        savedSessions.clear()
        savedSessions.addAll(ChatSessionStore.listSessions(context))
        if (events.isEmpty() && savedSessions.isNotEmpty()) {
            val latest = savedSessions.first()
            AgyService.loadSession(latest)
            activeSessionId = latest.id
        }
        val res = AgyCliClient.fetchModels(context)
        models = res.models
        isOfflineModels = res.isOfflineFallback
        if (models.isNotEmpty()) selectedModel = models.first()
    }

    LaunchedEffect(isRunning) {
        if (!isRunning) {
            savedSessions.clear()
            savedSessions.addAll(ChatSessionStore.listSessions(context))
        }
    }

    val pending = pendingPermissions.firstOrNull()
    if (pending != null) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Permission Request: ${pending.toolName}") },
            text = { Text(pending.summary) },
            confirmButton = {
                Button(onClick = { AgyService.resolvePermission(pending.id, approved = true) }) {
                    Text("Approve")
                }
            },
            dismissButton = {
                OutlinedButton(onClick = { AgyService.resolvePermission(pending.id, approved = false) }) {
                    Text("Deny")
                }
            }
        )
    }

    val listState = rememberLazyListState()
    LaunchedEffect(events.size) {
        if (events.isNotEmpty()) listState.animateScrollToItem(events.lastIndex)
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Top session & model bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            savedSessions.forEach { s ->
                FilterChip(
                    selected = s.id == activeSessionId,
                    onClick = {
                        AgyService.loadSession(s)
                        activeSessionId = s.id
                    },
                    label = { Text(s.title) },
                    trailingIcon = {
                        IconButton(onClick = {
                            ChatSessionStore.deleteSession(context, s.id)
                            savedSessions.remove(s)
                            if (activeSessionId == s.id) {
                                AgyService.clearSession()
                                activeSessionId = AgyService.activeSessionId
                            }
                        }) {
                            Icon(Icons.Outlined.Delete, contentDescription = "Delete chat")
                        }
                    }
                )
            }
            IconButton(onClick = {
                AgyService.clearSession()
                activeSessionId = AgyService.activeSessionId
            }) {
                Icon(Icons.Outlined.AddComment, contentDescription = "New chat")
            }

            Box {
                AssistChip(
                    onClick = { showModelMenu = true },
                    label = {
                        Text(
                            if (isOfflineModels) "${selectedModel.displayName} (offline fallback)"
                            else selectedModel.displayName
                        )
                    }
                )
                DropdownMenu(expanded = showModelMenu, onDismissRequest = { showModelMenu = false }) {
                    models.forEach { m ->
                        DropdownMenuItem(
                            text = { Text(m.displayName) },
                            onClick = {
                                selectedModel = m
                                showModelMenu = false
                            }
                        )
                    }
                }
            }
        }

        if (tokenUsage.totalTokens > 0) {
            Text(
                text = "Tokens: ${tokenUsage.totalTokens} (in ${tokenUsage.inputTokens} / out ${tokenUsage.outputTokens})",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp)
            )
        }

        if (isRunning) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (events.isEmpty()) {
                item {
                    Spacer(Modifier.height(24.dp))
                    Text(
                        text = "Ask Antigravity (agy) to write code, inspect files, or run commands.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            items(events, key = { it.id }) { event ->
                ChatEventCard(event)
            }
        }

        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("/clear", "/model", "/compact", "/help").forEach { slash ->
                AssistChip(
                    onClick = {
                        when (slash) {
                            "/clear" -> AgyService.clearSession()
                            "/model" -> showModelMenu = true
                            else -> input = "$slash "
                        }
                    },
                    label = { Text(slash, fontFamily = FontFamily.Monospace) }
                )
            }
        }

        if (attachments.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                attachments.forEach { uri ->
                    AssistChip(
                        onClick = { attachments.remove(uri) },
                        label = { Text(uri.lastPathSegment ?: "file") }
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            IconButton(onClick = { attachLauncher.launch(arrayOf("*/*")) }) {
                Icon(Icons.Outlined.AttachFile, contentDescription = "Attach file or image")
            }
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                placeholder = { Text("Message agy or type /command...") },
                maxLines = 4,
                modifier = Modifier.weight(1f)
            )
            if (isRunning) {
                IconButton(onClick = {
                    val stopIntent = android.content.Intent(context, AgyService::class.java)
                        .setAction(AgyService.ACTION_STOP)
                    context.startService(stopIntent)
                }) {
                    Icon(Icons.Outlined.Stop, contentDescription = "Stop")
                }
            } else {
                IconButton(
                    onClick = {
                        val promptText = input.trim()
                        if (promptText == "/clear") {
                            AgyService.clearSession()
                            input = ""
                        } else if (promptText.isNotEmpty()) {
                            val attachNote = if (attachments.isNotEmpty()) {
                                "\n[Attached files: ${attachments.joinToString { it.toString() }}]"
                            } else ""
                            AgyService.sendPrompt(
                                context = context,
                                prompt = promptText + attachNote,
                                model = selectedModel.id,
                                workDir = currentProjectPath,
                                conversationId = activeConvId
                            )
                            input = ""
                            attachments.clear()
                        }
                    }
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Send")
                }
            }
        }
    }
}

@Composable
private fun ChatEventCard(event: ChatStreamEvent) {
    val context = LocalContext.current
    val container = when (event.role) {
        "user" -> MaterialTheme.colorScheme.primaryContainer
        "tool" -> MaterialTheme.colorScheme.secondaryContainer
        "system" -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = container)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (event.role == "tool") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.Build, contentDescription = null)
                    Text(
                        text = "${event.toolName ?: "Tool"} (${event.toolStatus ?: "RUN"})",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            } else {
                Text(
                    text = event.role.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (event.text.isNotBlank()) {
                val segments = remember(event.text) { splitMarkdownCodeBlocks(event.text) }
                segments.forEach { (isCode, segmentText) ->
                    if (isCode) {
                        Surface(
                            tonalElevation = 3.dp,
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Code", style = MaterialTheme.typography.labelSmall)
                                    IconButton(onClick = {
                                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("Code", segmentText))
                                    }) {
                                        Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy code")
                                    }
                                }
                                Text(
                                    text = segmentText,
                                    fontFamily = FontFamily.Monospace,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.horizontalScroll(rememberScrollState())
                                )
                            }
                        }
                    } else {
                        Text(text = segmentText, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

private fun splitMarkdownCodeBlocks(text: String): List<Pair<Boolean, String>> {
    val out = mutableListOf<Pair<Boolean, String>>()
    val regex = Regex("```[a-zA-Z0-9_-]*\\n([\\s\\S]*?)```")
    var last = 0
    for (match in regex.findAll(text)) {
        if (match.range.first > last) {
            val plain = text.substring(last, match.range.first).trim()
            if (plain.isNotEmpty()) out.add(false to plain)
        }
        out.add(true to match.groupValues[1].trimEnd())
        last = match.range.last + 1
    }
    if (last < text.length) {
        val tail = text.substring(last).trim()
        if (tail.isNotEmpty()) out.add(false to tail)
    }
    return out
}
