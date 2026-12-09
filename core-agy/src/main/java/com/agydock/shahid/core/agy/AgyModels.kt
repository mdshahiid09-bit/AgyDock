package com.agydock.shahid.core.agy

data class AgyModelInfo(
    val id: String,
    val displayName: String
)

object AgyDefaults {
    val fallbackModels: List<AgyModelInfo> = listOf(
        AgyModelInfo("gemini-4-hydrogen-high", "Gemini 4 Hydrogen (High)"),
        AgyModelInfo("gemini-4-hydrogen-xhigh", "Gemini 4 Hydrogen (XHigh)"),
        AgyModelInfo("gemini-4-hydrogen-medium", "Gemini 4 Hydrogen (Medium)"),
        AgyModelInfo("gemini-4-hydrogen-low", "Gemini 4 Hydrogen (Low)")
    )
}
