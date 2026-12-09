package com.agydock.shahid.core.agy

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class PersistedChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: String,
    val text: String,
    val toolName: String? = null,
    val toolStatus: String? = null
)

@Serializable
data class PersistedChatSession(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val conversationId: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val messages: List<PersistedChatMessage> = emptyList()
)

object ChatSessionStore {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }

    private fun dir(context: Context): File = File(context.filesDir, "chats").apply { mkdirs() }

    fun listSessions(context: Context): List<PersistedChatSession> {
        return dir(context).listFiles { f -> f.extension == "json" }
            ?.mapNotNull { file ->
                runCatching { json.decodeFromString<PersistedChatSession>(file.readText()) }.getOrNull()
            }
            ?.sortedByDescending { it.updatedAtMs }
            .orEmpty()
    }

    fun saveSession(context: Context, session: PersistedChatSession) {
        val target = File(dir(context), "${session.id}.json")
        runCatching { target.writeText(json.encodeToString(session)) }
    }

    fun deleteSession(context: Context, sessionId: String) {
        File(dir(context), "$sessionId.json").delete()
    }

    fun clearAll(context: Context) {
        dir(context).listFiles()?.forEach { it.delete() }
    }
}
