package com.agydock.shahid.core.agy

import android.content.Context
import com.agydock.shahid.core.env.EnvPaths
import com.agydock.shahid.core.env.LinuxEnvironmentManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

/**
 * Interfaces with the official `agy` CLI subprocess for models, usage/quota (3-min cache),
 * login URL capture, and MCP server management.
 */
object AgyCliClient {

    private const val USAGE_CACHE_MS = 3 * 60 * 1000L

    @Volatile
    private var cachedUsage: UsageReport? = null

    fun invalidateUsageCache() {
        cachedUsage = null
    }

    suspend fun fetchModels(context: Context): List<AgyModelInfo> = withContext(Dispatchers.IO) {
        val agy = EnvPaths.agyBinary(context)
        if (!agy.exists()) return@withContext AgyDefaults.fallbackModels

        val result = LinuxEnvironmentManager.executeCommand(
            context = context,
            command = "\"${agy.absolutePath}\" models",
            timeoutSeconds = 20
        )
        if (result.exitCode != 0) return@withContext AgyDefaults.fallbackModels

        val parsed = parseModelsOutput(result.output)
        parsed.ifEmpty { AgyDefaults.fallbackModels }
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
            lower.contains("oauth") && exitCode != 0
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
            val root = JSONObject(rawOutput.substring(jsonStart))
            val status = root.optString("status", "")
            if (status.equals("ERROR", ignoreCase = true) || status.equals("UNAUTHENTICATED", ignoreCase = true)) {
                val msg = root.optString("response", "Authentication required")
                return UsageReport(
                    groups = emptyList(),
                    description = "",
                    fetchedAtMs = nowMs,
                    isSignedOut = msg.contains("sign", ignoreCase = true) || msg.contains("auth", ignoreCase = true),
                    error = msg
                )
            }

            val data = root.optJSONObject("command")?.optJSONObject("data")
            val desc = data?.optString("description", "") ?: ""
            val groupsJson = data?.optJSONArray("groups")
            val groups = mutableListOf<UsageGroup>()

            if (groupsJson != null) {
                for (i in 0 until groupsJson.length()) {
                    val g = groupsJson.optJSONObject(i) ?: continue
                    val bucketsJson = g.optJSONArray("buckets")
                    val buckets = mutableListOf<UsageBucket>()
                    if (bucketsJson != null) {
                        for (j in 0 until bucketsJson.length()) {
                            val b = bucketsJson.optJSONObject(j) ?: continue
                            buckets.add(
                                UsageBucket(
                                    id = b.optString("id", ""),
                                    name = b.optString("name", ""),
                                    description = b.optString("description", ""),
                                    window = b.optString("window", ""),
                                    remainingFraction = b.optDouble("remaining_fraction", 0.0),
                                    resetTimeIso = b.optString("reset_time", "")
                                )
                            )
                        }
                    }
                    groups.add(
                        UsageGroup(
                            name = g.optString("name", "Models"),
                            description = g.optString("description", ""),
                            buckets = buckets
                        )
                    )
                }
            }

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
}
