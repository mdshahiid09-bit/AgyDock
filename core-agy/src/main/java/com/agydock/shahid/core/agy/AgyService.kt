package com.agydock.shahid.core.agy

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.agydock.shahid.core.env.EnvPaths
import com.agydock.shahid.core.env.LinuxEnvironmentManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.util.UUID

data class ChatStreamEvent(
    val id: String = UUID.randomUUID().toString(),
    val role: String, // "user", "assistant", "tool", "system"
    val text: String,
    val toolName: String? = null,
    val toolStatus: String? = null,
    val isStreaming: Boolean = false
)

/**
 * Foreground service that spawns the official `agy` CLI subprocess inside the Linux rootfs,
 * streams stdin/stdout NDJSON events, and survives app backgrounding for long tasks.
 */
class AgyService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, buildNotification("AgyDock ready", ongoing = true))
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AgyDock::AgyServiceLock").apply {
            acquire(60 * 60 * 1000L)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SEND_PROMPT -> {
                val prompt = intent.getStringExtra(EXTRA_PROMPT).orEmpty()
                val model = intent.getStringExtra(EXTRA_MODEL)
                val workDir = intent.getStringExtra(EXTRA_WORKDIR)
                val conversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID)
                if (prompt.isNotBlank()) {
                    runAgyTurn(prompt, model, workDir, conversationId)
                }
            }
            ACTION_STOP -> {
                activeProcess?.destroyForcibly()
                activeProcess = null
                _isRunning.value = false
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun runAgyTurn(
        prompt: String,
        model: String?,
        workDir: String?,
        conversationId: String?
    ) {
        scope.launch {
            _isRunning.value = true
            updateNotification("Running agy task...", ongoing = true)
            _events.value = _events.value + ChatStreamEvent(role = "user", text = prompt)

            val agy = EnvPaths.agyBinary(this@AgyService)
            if (!agy.exists()) {
                _events.value = _events.value + ChatStreamEvent(
                    role = "system",
                    text = "agy CLI is not installed. Complete Linux environment setup in Settings first."
                )
                _isRunning.value = false
                updateNotification("agy CLI not installed", ongoing = false)
                return@launch
            }

            val cmdArgs = buildString {
                append("\"${agy.absolutePath}\" -p ")
                append("--output-format stream-json ")
                if (!model.isNullOrBlank()) append("--model \"$model\" ")
                if (!conversationId.isNullOrBlank()) append("--conversation \"$conversationId\" ")
                val escaped = prompt.replace("'", "'\\''")
                append("'$escaped'")
            }

            val dir = workDir?.let { File(it) }?.takeIf { it.exists() } ?: EnvPaths.projectsDir(this@AgyService)
            val pb = ProcessBuilder(LinuxEnvironmentManager.resolveShellCommand(this@AgyService, cmdArgs))
            pb.directory(dir)
            pb.environment().apply {
                remove("LD_PRELOAD")
                putAll(LinuxEnvironmentManager.buildProcessEnvironment(this@AgyService))
            }
            pb.redirectErrorStream(true)

            try {
                val proc = pb.start()
                activeProcess = proc
                activeWriter = BufferedWriter(OutputStreamWriter(proc.outputStream, Charsets.UTF_8))

                val assistantId = UUID.randomUUID().toString()
                val textBuffer = StringBuilder()

                BufferedReader(InputStreamReader(proc.inputStream, Charsets.UTF_8)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        val trimmed = line!!.trim()
                        if (trimmed.isEmpty()) continue
                        handleStreamLine(trimmed, assistantId, textBuffer)
                    }
                }

                val code = proc.waitFor()
                _isRunning.value = false
                activeProcess = null
                activeWriter = null
                persistActiveSession()
                updateNotification(
                    if (code == 0) "Task completed" else "Task finished (exit $code)",
                    ongoing = false
                )
            } catch (e: Exception) {
                _events.value = _events.value + ChatStreamEvent(
                    role = "system",
                    text = "Error running agy: ${e.message}"
                )
                _isRunning.value = false
                updateNotification("Task failed", ongoing = false)
            }
        }
    }

    private fun handleStreamLine(line: String, assistantId: String, textBuffer: StringBuilder) {
        if (!line.startsWith("{")) {
            if (!line.startsWith("ERROR: logging before google.Init")) {
                textBuffer.appendLine(line)
                upsertAssistantMessage(assistantId, textBuffer.toString(), isStreaming = true)
            }
            return
        }

        try {
            val json = Json { ignoreUnknownKeys = true; isLenient = true }
                .parseToJsonElement(line).jsonObject
            val convId = json["conversation_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (convId.isNotBlank()) _activeConversationId.value = convId

            val type = json["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
            when {
                type == "assistant" || json.containsKey("delta") || json.containsKey("text") -> {
                    val chunk = json["delta"]?.jsonPrimitive?.contentOrNull
                        ?: json["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (chunk.isNotEmpty()) {
                        textBuffer.append(chunk)
                        upsertAssistantMessage(assistantId, textBuffer.toString(), isStreaming = true)
                    }
                }
                type == "tool_use" || type == "tool_call" -> {
                    val toolName = json["name"]?.jsonPrimitive?.contentOrNull
                        ?: json["tool"]?.jsonPrimitive?.contentOrNull ?: "tool"
                    val status = json["status"]?.jsonPrimitive?.contentOrNull ?: "RUNNING"
                    val inputText = json["input"]?.jsonPrimitive?.contentOrNull
                        ?: json["summary"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    _events.value = _events.value + ChatStreamEvent(
                        role = "tool",
                        text = inputText,
                        toolName = toolName,
                        toolStatus = status
                    )
                }
                type == "permission_request" -> {
                    val req = PendingPermissionRequest(
                        id = json["id"]?.jsonPrimitive?.contentOrNull ?: UUID.randomUUID().toString(),
                        toolName = json["tool"]?.jsonPrimitive?.contentOrNull ?: "Tool",
                        summary = json["summary"]?.jsonPrimitive?.contentOrNull
                            ?: json["description"]?.jsonPrimitive?.contentOrNull ?: line,
                        rawJson = line
                    )
                    _pendingPermissions.value = _pendingPermissions.value + req
                }
                json.containsKey("response") -> {
                    val resp = json["response"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (resp.isNotEmpty()) {
                        upsertAssistantMessage(assistantId, resp, isStreaming = false)
                    }
                }
            }

            json["usage"]?.jsonObject?.let { u ->
                _tokenUsage.value = TokenUsageSummary(
                    inputTokens = u["input_tokens"]?.jsonPrimitive?.longOrNull ?: 0L,
                    outputTokens = u["output_tokens"]?.jsonPrimitive?.longOrNull ?: 0L,
                    thinkingTokens = u["thinking_tokens"]?.jsonPrimitive?.longOrNull ?: 0L,
                    cacheReadTokens = u["cache_read_tokens"]?.jsonPrimitive?.longOrNull ?: 0L,
                    totalTokens = u["total_tokens"]?.jsonPrimitive?.longOrNull ?: 0L
                )
            }
        } catch (_: Exception) {
            textBuffer.appendLine(line)
            upsertAssistantMessage(assistantId, textBuffer.toString(), isStreaming = true)
        }
    }

    private fun upsertAssistantMessage(id: String, text: String, isStreaming: Boolean) {
        val current = _events.value.toMutableList()
        val idx = current.indexOfFirst { it.id == id }
        val msg = ChatStreamEvent(id = id, role = "assistant", text = text, isStreaming = isStreaming)
        if (idx >= 0) current[idx] = msg else current.add(msg)
        _events.value = current
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AgyDock Agent Service",
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String, ongoing: Boolean): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("AgyDock")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .build()
    }

    private fun updateNotification(text: String, ongoing: Boolean) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(text, ongoing))
    }

    private fun persistActiveSession() {
        val sid = activeSessionId
        val msgs = _events.value.map {
            PersistedChatMessage(
                id = it.id,
                role = it.role,
                text = it.text,
                toolName = it.toolName,
                toolStatus = it.toolStatus
            )
        }
        val title = msgs.firstOrNull { it.role == "user" }?.text?.take(28)?.ifBlank { "Chat" } ?: "Chat"
        ChatSessionStore.saveSession(
            this,
            PersistedChatSession(
                id = sid,
                title = title,
                conversationId = _activeConversationId.value,
                updatedAtMs = System.currentTimeMillis(),
                messages = msgs
            )
        )
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        activeProcess?.destroyForcibly()
        wakeLock?.let { if (it.isHeld) it.release() }
        scope.cancel()
    }

    companion object {
        private const val CHANNEL_ID = "agydock_agy_service"
        private const val NOTIFICATION_ID = 2048

        const val ACTION_SEND_PROMPT = "com.agydock.shahid.app.ACTION_SEND_PROMPT"
        const val ACTION_STOP = "com.agydock.shahid.app.ACTION_STOP"
        const val EXTRA_PROMPT = "extra_prompt"
        const val EXTRA_MODEL = "extra_model"
        const val EXTRA_WORKDIR = "extra_workdir"
        const val EXTRA_CONVERSATION_ID = "extra_conversation_id"

        @Volatile
        private var activeProcess: Process? = null
        @Volatile
        private var activeWriter: BufferedWriter? = null

        private val _events = MutableStateFlow<List<ChatStreamEvent>>(emptyList())
        val events: StateFlow<List<ChatStreamEvent>> = _events.asStateFlow()

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _activeConversationId = MutableStateFlow<String?>(null)
        val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

        @Volatile
        var activeSessionId: String = UUID.randomUUID().toString()

        private val _tokenUsage = MutableStateFlow(TokenUsageSummary())
        val tokenUsage: StateFlow<TokenUsageSummary> = _tokenUsage.asStateFlow()

        private val _pendingPermissions = MutableStateFlow<List<PendingPermissionRequest>>(emptyList())
        val pendingPermissions: StateFlow<List<PendingPermissionRequest>> = _pendingPermissions.asStateFlow()

        fun sendPrompt(
            context: Context,
            prompt: String,
            model: String? = null,
            workDir: String? = null,
            conversationId: String? = null
        ) {
            val intent = Intent(context, AgyService::class.java).apply {
                action = ACTION_SEND_PROMPT
                putExtra(EXTRA_PROMPT, prompt)
                putExtra(EXTRA_MODEL, model)
                putExtra(EXTRA_WORKDIR, workDir)
                putExtra(EXTRA_CONVERSATION_ID, conversationId)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun clearSession() {
            activeSessionId = UUID.randomUUID().toString()
            _events.value = emptyList()
            _activeConversationId.value = null
            _tokenUsage.value = TokenUsageSummary()
        }

        fun loadSession(session: PersistedChatSession) {
            activeSessionId = session.id
            _activeConversationId.value = session.conversationId
            _events.value = session.messages.map {
                ChatStreamEvent(
                    id = it.id,
                    role = it.role,
                    text = it.text,
                    toolName = it.toolName,
                    toolStatus = it.toolStatus,
                    isStreaming = false
                )
            }
        }

        fun sendStdin(line: String) {
            runCatching {
                activeWriter?.apply {
                    write(line)
                    write("\n")
                    flush()
                }
            }
        }

        fun resolvePermission(id: String, approved: Boolean) {
            _pendingPermissions.value = _pendingPermissions.value.filterNot { it.id == id }
            runCatching {
                activeWriter?.apply {
                    write(if (approved) "{\"type\":\"permission_response\",\"id\":\"$id\",\"approved\":true}\n"
                    else "{\"type\":\"permission_response\",\"id\":\"$id\",\"approved\":false}\n")
                    flush()
                }
            }
        }
    }
}
