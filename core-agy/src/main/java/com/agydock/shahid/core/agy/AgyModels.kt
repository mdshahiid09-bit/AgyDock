package com.agydock.shahid.core.agy

data class AgyModelInfo(
    val id: String,
    val displayName: String
)

data class ModelsResult(
    val models: List<AgyModelInfo>,
    val isOfflineFallback: Boolean
)

data class UsageBucket(
    val id: String,
    val name: String,
    val description: String,
    val window: String,
    val remainingFraction: Double,
    val resetTimeIso: String
) {
    val remainingPercent: Int get() = (remainingFraction * 100.0).toInt().coerceIn(0, 100)
}

data class UsageGroup(
    val name: String,
    val description: String,
    val buckets: List<UsageBucket>
)

data class UsageReport(
    val groups: List<UsageGroup>,
    val description: String,
    val fetchedAtMs: Long,
    val isSignedOut: Boolean = false,
    val error: String? = null
)

data class TokenUsageSummary(
    val inputTokens: Long = 0L,
    val outputTokens: Long = 0L,
    val thinkingTokens: Long = 0L,
    val cacheReadTokens: Long = 0L,
    val totalTokens: Long = 0L
)

data class McpServerConfig(
    val name: String,
    val type: String, // "url" or "command"
    val target: String,
    val enabled: Boolean = true
)

data class PendingPermissionRequest(
    val id: String,
    val toolName: String,
    val summary: String,
    val rawJson: String
)

object AgyDefaults {
    val fallbackModels: List<AgyModelInfo> = listOf(
        AgyModelInfo("gemini-4-hydrogen-high", "Gemini 4 Hydrogen (High)"),
        AgyModelInfo("gemini-4-hydrogen-xhigh", "Gemini 4 Hydrogen (XHigh)"),
        AgyModelInfo("gemini-4-hydrogen-medium", "Gemini 4 Hydrogen (Medium)"),
        AgyModelInfo("gemini-4-hydrogen-low", "Gemini 4 Hydrogen (Low)")
    )
}
