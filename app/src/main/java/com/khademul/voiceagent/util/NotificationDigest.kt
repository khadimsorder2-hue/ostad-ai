package com.khademul.voiceagent.util

import com.khademul.voiceagent.service.AgentNotificationListener

/**
 * Ostad v10.0 Privacy-Aware Notification Digest (Item 57).
 * Fixes v9.1 separator mismatch (" | " vs "\n") and empty check, and masks OTP codes.
 */
object NotificationDigest {
    private val URGENT_KEYS = listOf("call", "কল", "message", "মেসেজ", "bank", "bkash", "nagad", "urgent", "missed")
    private val OTP_MASK_RE = Regex("(?i)((?:otp|code|pin|কোড|ওটিপি|পিন)[^\\d]{0,12})\\d{4,8}")

    fun buildDigest(): String {
        val raw = AgentNotificationListener.getRecentSummary(12)
        if (raw.isBlank() || raw.contains("No recent notifications", ignoreCase = true)) {
            return "কোনো নতুন নোটিফিকেশন নেই।"
        }
        val items = raw.split(" | ").map { it.trim() }.filter { it.isNotEmpty() }
            .map { maskSensitive(it) }
        val urgent = items.filter { l -> URGENT_KEYS.any { l.lowercase().contains(it) } }
        val otherCount = (items.size - urgent.size).coerceAtLeast(0)
        return buildString {
            append("নোটিফিকেশন ডাইজেস্ট:\n")
            if (urgent.isNotEmpty()) {
                append("• জরুরি (${urgent.size}): ").append(urgent.take(3).joinToString(" | ")).append("\n")
            }
            append("• সাধারণ/অন্যান্য: $otherCount টি")
        }
    }

    private fun maskSensitive(text: String): String =
        OTP_MASK_RE.replace(text) { "${it.groupValues[1]}[OTP_MASKED]" }
}
