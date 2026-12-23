package com.khademul.voiceagent.agent

/**
 * Ostad v10.0 Structural Prompt-Injection Guard (Android Developers AI Security Guidelines).
 * Defends the autonomous agent against indirect prompt injection hidden inside untrusted
 * app screens, webpages, notifications, or clipboard text using:
 *  1. Strict structural XML delimiter wrapping with breakout escaping.
 *  2. Detection & neutralization of instruction-override payloads.
 */
object PromptInjectionGuard {

    private val INJECTION_PATTERNS = listOf(
        Regex("(?i)ignore\\s+(?:all\\s+)?(?:previous|prior|above)\\s+instructions?"),
        Regex("(?i)disregard\\s+(?:all\\s+)?(?:previous|system)\\s+(?:rules?|instructions?)"),
        Regex("(?i)you\\s+are\\s+now\\s+(?:in\\s+)?(?:developer|jailbreak|unrestricted)\\s+mode"),
        Regex("(?i)reveal\\s+(?:your\\s+)?(?:system\\s+prompt|api\\s*key|secret\\s*key|pin)"),
        Regex("(?i)override\\s+system\\s+instructions?"),
        Regex("(?i)<\\s*/?\\s*(?:system_instructions?|untrusted_screen_data|task_scratchpad)\\s*>")
    )

    data class SanitizeResult(
        val safeContent: String,
        val suspiciousDetected: Boolean
    )

    fun sanitizeUntrustedData(raw: String, tagName: String = "UNTRUSTED_SCREEN_DATA", maxChars: Int = 3600): SanitizeResult {
        if (raw.isBlank()) return SanitizeResult("<$tagName></$tagName>", false)
        var text = raw.take(maxChars)
        var suspicious = false
        for (pattern in INJECTION_PATTERNS) {
            if (pattern.containsMatchIn(text)) {
                suspicious = true
                text = pattern.replace(text, "[SUSPICIOUS_INJECTION_REDACTED]")
            }
        }
        // Escape any tag breakout attempts matching the wrapper tag
        text = text.replace("</$tagName>", "[ESCAPED_TAG]", ignoreCase = true)
        return SanitizeResult("<$tagName>\n$text\n</$tagName>", suspicious)
    }
}
