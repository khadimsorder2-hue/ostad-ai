package com.khademul.voiceagent.agent

/**
 * Ostad v10.0 Sensitive-Screen Privacy Guard.
 * Detects banking, mobile-wallet (bKash, Nagad, Rocket, Upay, Google Pay, etc.),
 * password manager, and OTP/PIN screens so screenshots are automatically redacted
 * before calling any cloud LLM and risky clicks require explicit confirmation.
 */
object SensitiveScreenGuard {

    data class PrivacyAssessment(
        val isSensitive: Boolean,
        val reason: String = ""
    )

    private val SENSITIVE_PACKAGE_TOKENS = listOf(
        "bkash", "nagad", "rocket", "upay", "cellfin", "nexuspay",
        "citytouch", "ibbl", "ebl", "bracbank", "dbbl", "tap.com",
        "wallet", "paisa", "paytm", "phonepe", "paypal", "stripe",
        "authenticator", "keepass", "bitwarden", "1password", "lastpass"
    )

    private val SENSITIVE_SCREEN_PATTERNS = listOf(
        Regex("(?i)\\b(?:enter\\s+pin|enter\\s+otp|verification\\s+code|cvv|card\\s+number|secret\\s+pin)\\b"),
        Regex("(?i)(?:পিন\\s*দিন|ওটিপি|গোপন\\s*পিন|কার্ড\\s*নম্বর|টাকা\\s*পাঠান\\s*নিশ্চিত)")
    )

    fun inspect(packageName: String, screenText: String): PrivacyAssessment {
        val pkg = packageName.trim().lowercase()
        if (pkg.isNotEmpty() && SENSITIVE_PACKAGE_TOKENS.any { pkg.contains(it) }) {
            return PrivacyAssessment(true, "Sensitive financial/vault app ($packageName)")
        }
        if (screenText.isNotBlank() && SENSITIVE_SCREEN_PATTERNS.any { it.containsMatchIn(screenText) }) {
            return PrivacyAssessment(true, "Sensitive PIN/OTP/payment screen detected")
        }
        return PrivacyAssessment(false)
    }
}
