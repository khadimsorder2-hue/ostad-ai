package com.khademul.voiceagent.util

/**
 * Human-in-the-loop safety guard: detects high-risk financial, delete, uninstall,
 * or outgoing messaging commands before the agent executes them blindly.
 */
object SensitiveActionGuard {
    private val RISK_KEYWORDS = listOf(
        "bkash", "বিকাশ", "nagad", "নগদ", "rocket", "রকেট", "upay", "উপায়",
        "send money", "টাকা পাঠাও", "টাকা পাঠ", "payment", "পেমেন্ট", "pay ",
        "delete", "ডিলিট", "মুছে ফেল", "uninstall", "আনইনস্টল", "format", "reset",
        "call ", "কল দাও", "কল কর", "ফোন কর", "phone call"
    )

    private val MESSAGE_KEYWORDS = listOf(
        "sms ", "মেসেজ পাঠাও", "এসএমএস", "whatsapp", "হোয়াটসঅ্যাপ", "send message",
        "reply notification", "রিপ্লাই দাও", "জবাব দাও"
    )

    fun getRiskReason(command: String): String? {
        val c = command.trim().lowercase()
        if (RISK_KEYWORDS.any { c.contains(it) }) {
            return "এটি একটি সংবেদনশীল (পেমেন্ট/ডিলিট/রিসেট) কাজ মনে হচ্ছে। নিশ্চিত না হয়ে করব না।"
        }
        if (MESSAGE_KEYWORDS.any { c.contains(it) }) {
            return "বাইরে মেসেজ পাঠানোর আগে নিশ্চিত করে নিন।"
        }
        return null
    }
}
