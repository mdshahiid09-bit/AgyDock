package com.agydock.shahid.core.agy

import android.content.Context
import com.agydock.shahid.core.env.EnvPaths
import com.agydock.shahid.core.env.LinuxEnvironmentManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * Interfaces with the official `agy` CLI subprocess for models, usage/quota (3-min cache),
 * login URL capture, and MCP server management.
 */
object AgyCliClient {

    private const val USAGE_CACHE_MS = 3 * 60 * 1000L
    private val jsonParser = Json { ignoreUnknownKeys = true; isLenient = true }

    @Volatile
    private var cachedUsage: UsageReport? = null

    fun invalidateUsageCache() {
        cachedUsage = null
    }

    suspend fun fetchModels(context: Context): ModelsResult = withContext(Dispatchers.IO) {
        val agy = EnvPaths.agyBinary(context)
        if (!agy.exists()) return@withContext ModelsResult(AgyDefaults.fallbackModels, isOfflineFallback = true)

        val result = LinuxEnvironmentManager.executeCommand(
            context = context,
            command = "\"${agy.absolutePath}\" models",
            timeoutSeconds = 20
        )
        if (result.exitCode != 0) return@withContext ModelsResult(AgyDefaults.fallbackModels, isOfflineFallback = true)

        val parsed = parseModelsOutput(result.output)
        if (parsed.isEmpty()) {
            ModelsResult(AgyDefaults.fallbackModels, isOfflineFallback = true)
        } else {
            ModelsResult(parsed, isOfflineFallback = false)
        }
    }

    internal fun parseModelsOutput(output: String): List<AgyModelInfo> {
        return output.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("ERROR:") }
            .mapNotNull { line ->
                val parts = line.split('\t', limit = 2)
                if (parts.size == 2 && parts[0].isNotBlank()) {
                    AgyModelInfo(id = parts[0].trim(), displayName = parts[1].trim())
                } else {
                    null
                }
            }
            .toList()
    }

    suspend fun fetchUsage(context: Context, forceRefresh: Boolean = false): UsageReport = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val cached = cachedUsage
        if (!forceRefresh && cached != null && (now - cached.fetchedAtMs) < USAGE_CACHE_MS) {
            return@withContext cached
        }

        val agy = EnvPaths.agyBinary(context)
        if (!agy.exists()) {
            return@withContext UsageReport(
                groups = emptyList(),
                description = "",
                fetchedAtMs = now,
                isSignedOut = false,
                error = "agy CLI is not installed yet."
            )
        }

        val result = LinuxEnvironmentManager.executeCommand(
            context = context,
            command = "\"${agy.absolutePath}\" usage --json",
            timeoutSeconds = 25
        )

        val report = parseUsageJson(result.output, result.exitCode, now)
        if (report.error == null) {
            cachedUsage = report
        }
        report
    }

    internal fun parseUsageJson(rawOutput: String, exitCode: Int, nowMs: Long): UsageReport {
        val lower = rawOutput.lowercase()
        if (lower.contains("not signed in") ||
            lower.contains("sign in") ||
            lower.contains("unauthorized") ||
            (lower.contains("oauth") && exitCode != 0)
        ) {
            return UsageReport(
                groups = emptyList(),
                description = "",
                fetchedAtMs = nowMs,
                isSignedOut = true,
                error = null
            )
        }

        val jsonStart = rawOutput.indexOf('{')
        if (jsonStart < 0) {
            return UsageReport(
                groups = emptyList(),
                description = "",
                fetchedAtMs = nowMs,
                isSignedOut = false,
                error = rawOutput.ifBlank { "agy usage returned no output (exit $exitCode)" }
            )
        }

        return try {
            val root = jsonParser.parseToJsonElement(rawOutput.substring(jsonStart)).jsonObject
            val status = root["status"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (status.equals("ERROR", ignoreCase = true) || status.equals("UNAUTHENTICATED", ignoreCase = true)) {
                val msg = root["response"]?.jsonPrimitive?.contentOrNull ?: "Authentication required"
                return UsageReport(
                    groups = emptyList(),
                    description = "",
                    fetchedAtMs = nowMs,
                    isSignedOut = msg.contains("sign", ignoreCase = true) || msg.contains("auth", ignoreCase = true),
                    error = msg
                )
            }

            val data = root["command"]?.jsonObject?.get("data")?.jsonObject
            val desc = data?.get("description")?.jsonPrimitive?.contentOrNull.orEmpty()
            val groupsJson = data?.get("groups")?.jsonArray
            val groups = groupsJson?.mapNotNull { gElem ->
                val g = runCatching { gElem.jsonObject }.getOrNull() ?: return@mapNotNull null
                val buckets = g["buckets"]?.jsonArray?.mapNotNull { bElem ->
                    val b = runCatching { bElem.jsonObject }.getOrNull() ?: return@mapNotNull null
                    UsageBucket(
                        id = b["id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        name = b["name"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        description = b["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        window = b["window"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        remainingFraction = b["remaining_fraction"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                        resetTimeIso = b["reset_time"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    )
                }.orEmpty()
                UsageGroup(
                    name = g["name"]?.jsonPrimitive?.contentOrNull ?: "Models",
                    description = g["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    buckets = buckets
                )
            }.orEmpty()

            UsageReport(groups = groups, description = desc, fetchedAtMs = nowMs)
        } catch (e: Exception) {
            UsageReport(
                groups = emptyList(),
                description = "",
                fetchedAtMs = nowMs,
                error = "Failed to parse usage JSON: ${e.message}"
            )
        }
    }

    /**
     * Starts `agy` login flow and invokes [onAuthUrl] as soon as an HTTPS OAuth URL is emitted.
     * Returns true if login succeeded.
     */
    suspend fun runLoginFlow(
        context: Context,
        onAuthUrl: (String) -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        val agy = EnvPaths.agyBinary(context)
        if (!agy.exists()) return@withContext false

        val cmd = LinuxEnvironmentManager.resolveShellCommand(
            context,
            "\"${agy.absolutePath}\" -p \"/login\" --output-format text"
        )
        val pb = ProcessBuilder(cmd)
        pb.directory(EnvPaths.homeDir(context))
        pb.environment().apply {
            remove("LD_PRELOAD")
            putAll(LinuxEnvironmentManager.buildProcessEnvironment(context))
            put("BROWSER", "echo")
        }
        pb.redirectErrorStream(true)

        return@withContext try {
            val process = pb.start()
            val urlRegex = Regex("""https://\S+""")
            var urlSent = false
            BufferedReader(InputStreamReader(process.inputStream, Charsets.UTF_8)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val match = urlRegex.find(line!!)
                    if (match != null && !urlSent) {
                        urlSent = true
                        onAuthUrl(match.value.trimEnd('.', ',', ')', '"', '\''))
                    }
                }
            }
            val finished = process.waitFor(180, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                false
            } else {
                invalidateUsageCache()
                process.exitValue() == 0
            }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun listMcpServers(context: Context): List<McpServerConfig> = withContext(Dispatchers.IO) {
        val agy = EnvPaths.agyBinary(context)
        if (!agy.exists()) return@withContext emptyList()
        val res = LinuxEnvironmentManager.executeCommand(context, "\"${agy.absolutePath}\" mcp list", timeoutSeconds = 15)
        if (res.exitCode != 0) return@withContext emptyList()
        res.output.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("ERROR:") && !it.startsWith("No MCP") }
            .map { line ->
                val parts = line.split(Regex("\\s+"), limit = 3)
                McpServerConfig(
                    name = parts.getOrElse(0) { line },
                    type = if (line.contains("http://") || line.contains("https://")) "url" else "command",
                    target = parts.getOrElse(1) { "" },
                    enabled = !line.contains("disabled", ignoreCase = true)
                )
            }
            .toList()
    }

    suspend fun addMcpServer(context: Context, name: String, target: String, isUrl: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            val agy = EnvPaths.agyBinary(context)
            if (!agy.exists()) return@withContext false
            val transport = if (isUrl) "--transport http" else ""
            val safeName = name.replace("\"", "\\\"")
            val safeTarget = target.replace("\"", "\\\"")
            val res = LinuxEnvironmentManager.executeCommand(
                context,
                "\"${agy.absolutePath}\" mcp add $transport \"$safeName\" \"$safeTarget\"",
                timeoutSeconds = 20
            )
            res.exitCode == 0
        }

    suspend fun removeMcpServer(context: Context, name: String): Boolean = withContext(Dispatchers.IO) {
        val agy = EnvPaths.agyBinary(context)
        if (!agy.exists()) return@withContext false
        val safeName = name.replace("\"", "\\\"")
        val res = LinuxEnvironmentManager.executeCommand(
            context,
            "\"${agy.absolutePath}\" mcp remove \"$safeName\"",
            timeoutSeconds = 15
        )
        res.exitCode == 0
    }

    suspend fun setMcpServerEnabled(context: Context, name: String, enabled: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            val agy = EnvPaths.agyBinary(context)
            if (!agy.exists()) return@withContext false
            val action = if (enabled) "enable" else "disable"
            val safeName = name.replace("\"", "\\\"")
            val res = LinuxEnvironmentManager.executeCommand(
                context,
                "\"${agy.absolutePath}\" mcp $action \"$safeName\"",
                timeoutSeconds = 15
            )
            res.exitCode == 0
        }

    suspend fun testMcpServer(context: Context, server: McpServerConfig): String = withContext(Dispatchers.IO) {
        if (server.type == "url" && server.target.startsWith("http")) {
            return@withContext runCatching {
                val client = okhttp3.OkHttpClient()
                val req = okhttp3.Request.Builder().url(server.target).head().build()
                client.newCall(req).execute().use { resp ->
                    "HTTP ${resp.code} (${if (resp.isSuccessful) "reachable" else "error"})"
                }
            }.getOrElse { "Unreachable: ${it.message}" }
        }
        val bin = server.target.split(Regex("\\s+")).firstOrNull().orEmpty()
        if (bin.isBlank()) return@withContext "Empty command"
        val res = LinuxEnvironmentManager.executeCommand(context, "command -v \"$bin\"", timeoutSeconds = 10)
        if (res.exitCode == 0) "Command found: ${res.output}" else "Command not found: $bin"
    }
}
