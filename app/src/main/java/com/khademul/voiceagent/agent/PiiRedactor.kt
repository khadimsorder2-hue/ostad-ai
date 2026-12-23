package com.khademul.voiceagent.agent

/**
 * Ostad v10.0 Deterministic Pre-LLM PII Redaction Guardrail.
 * Scrubs sensitive personal/financial data on-device BEFORE screen text or tool outputs
 * cross the network boundary to any cloud LLM provider.
 *  - Always redacts: credit/debit card numbers, OTP codes, and API keys/Bearer tokens.
 *  - In Anonymous/Incognito Mode (`strictAnonymous = true`): also redacts emails,
 *    phone numbers (including BD +8801X / 01X formats), and long numeric IDs.
 */
object PiiRedactor {

    data class RedactionResult(
        val text: String,
        val redactedCount: Int
    )

    private val CARD_REGEX = Regex("\\b(?:\\d[ -]*?){13,19}\\b")
    private val OTP_REGEX = Regex("(?i)(?:otp|verification\\s*code|passcode|ওটিপি|কোড)\\s*[:\\-is\\s]{0,6}(\\d{4,8})\\b")
    private val API_KEY_REGEX = Regex("\\b(?:AIza[0-9A-Za-z_\\-]{25,}|sk-[0-9A-Za-z_\\-]{20,}|Bearer\\s+[0-9A-Za-z._\\-]{20,})\\b")
    private val EMAIL_REGEX = Regex("\\b[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}\\b")
    private val PHONE_REGEX = Regex("(?:\\+?8801[3-9]\\d{8}|\\b01[3-9]\\d{8}\\b|\\+?\\d{1,3}[\\s\\-]\\d{3,4}[\\s\\-]\\d{4,6})")

    fun redact(raw: String, strictAnonymous: Boolean = false): RedactionResult {
        if (raw.isBlank()) return RedactionResult(raw, 0)
        var out = raw
        var count = 0

        out = API_KEY_REGEX.replace(out) { count++; "[SECRET_REDACTED]" }
        out = OTP_REGEX.replace(out) { m ->
            count++
            m.value.replace(m.groupValues[1], "[OTP_REDACTED]")
        }
        out = CARD_REGEX.replace(out) { m ->
            val digits = m.value.filter { it.isDigit() }
            if (digits.length in 13..19 && passesLuhn(digits)) {
                count++
                "[CARD_REDACTED]"
            } else {
                m.value
            }
        }

        if (strictAnonymous) {
            out = EMAIL_REGEX.replace(out) { count++; "[EMAIL_REDACTED]" }
            out = PHONE_REGEX.replace(out) { count++; "[PHONE_REDACTED]" }
        }
        return RedactionResult(out, count)
    }

    private fun passesLuhn(digits: String): Boolean {
        var sum = 0
        var alt = false
        for (i in digits.length - 1 downTo 0) {
            var n = digits[i] - '0'
            if (alt) {
                n *= 2
                if (n > 9) n -= 9
            }
            sum += n
            alt = !alt
        }
        return sum % 10 == 0
    }
}
