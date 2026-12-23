package com.khademul.voiceagent.agent

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Ostad v10.0 Central Security Gateway (Phase 10, Items 91-93).
 * EVERY execution route (Chat, Voice, Wake Word, Floating Bubble, Accessibility,
 * Background, Scheduled) MUST pass through this single enforcement layer.
 */
enum class RiskLevel {
    /** Read-only queries and reversible local actions (brightness, volume, open app). */
    LOW,
    /** Actions mutating user data or app state (notes, reminders, alarms, clipboard, form fill). */
    MEDIUM,
    /** Payments, financial transfers, purchases, deletions, uninstalls, outgoing messages/calls, security changes. */
    HIGH
}

enum class ExecutionOrigin {
    MAIN_UI,
    CHAT,
    VOICE,
    WAKE_WORD,
    FLOATING_BUBBLE,
    ACCESSIBILITY,
    BACKGROUND,
    SCHEDULED
}

data class SecurityDecision(
    val allowed: Boolean,
    val riskLevel: RiskLevel,
    val requiresConfirmation: Boolean,
    val reason: String,
    val confirmationToken: String? = null
)

data class PendingConfirmation(
    val token: String,
    val command: String,
    val toolName: String,
    val origin: ExecutionOrigin,
    val riskLevel: RiskLevel,
    val reason: String,
    val createdAtMs: Long = System.currentTimeMillis()
)

object SecurityGateway {
    private const val CONFIRMATION_TTL_MS = 120_000L

    private val HIGH_RISK_TOOLS = setOf(
        "SEND_SMS", "WHATSAPP_SEND", "REPLY_NOTIFICATION", "CALL",
        "DELETE_FILE", "UNINSTALL_APP", "PAYMENT", "RESET_DATA", "LOCK_SCREEN"
    )

    private val MEDIUM_RISK_TOOLS = setOf(
        "TYPE", "KEYBOARD_TYPE", "CLICK_AND_TYPE", "SAVE_MEMORY", "SET_REMINDER",
        "ADD_CALENDAR", "SET_ALARM", "SET_CLIPBOARD", "SET_DND", "ANSWER_CALL", "END_CALL"
    )

    private val FINANCIAL_OR_DESTRUCTIVE_KEYWORDS = listOf(
        "bkash", "বিকাশ", "nagad", "নগদ", "rocket", "রকেট", "upay", "উপায়", "উপায়",
        "send money", "টাকা পাঠাও", "টাকা পাঠ", "transfer money", "payment", "পেমেন্ট",
        "pay ", "purchase", "buy now", "checkout", "কেনো", "কিনুন",
        "delete ", "ডিলিট", "মুছে ফেল", "uninstall", "আনইনস্টল",
        "factory reset", "format ", "erase all", "account delete", "অ্যাকাউন্ট ডিলিট",
        "change password", "পাসওয়ার্ড বদলাও", "disable security", "pin change"
    )

    private val OUTBOUND_COMM_KEYWORDS = listOf(
        "send sms", "sms ", "মেসেজ পাঠাও", "এসএমএস পাঠাও", "whatsapp", "হোয়াটসঅ্যাপ", "হোয়াটসঅ্যাপ",
        "send message", "মেসেজ দাও", "reply notification", "রিপ্লাই দাও", "জবাব দাও",
        "call ", "কল দাও", "কল কর", "ফোন কর", "phone call"
    )

    private val pendingConfirmations = ConcurrentHashMap<String, PendingConfirmation>()

    fun classifyCommandRisk(command: String): Pair<RiskLevel, String> {
        val c = command.trim().lowercase()
        if (FINANCIAL_OR_DESTRUCTIVE_KEYWORDS.any { c.contains(it) }) {
            return RiskLevel.HIGH to "এটি একটি উচ্চ-ঝুঁকিপূর্ণ (পেমেন্ট/ডিলিট/অ্যাকাউন্ট/সিকিউরিটি) কাজ। স্পষ্ট অনুমোদন ছাড়া চালানো যাবে না।"
        }
        if (OUTBOUND_COMM_KEYWORDS.any { c.contains(it) }) {
            return RiskLevel.HIGH to "কল বা মেসেজ পাঠানোর আগে প্রাপক ও বার্তা নিশ্চিত করা প্রয়োজন।"
        }
        return RiskLevel.LOW to "Safe local or read-only command."
    }

    fun classifyToolRisk(toolName: String, argumentsSummary: String = ""): Pair<RiskLevel, String> {
        val norm = toolName.trim().uppercase()
        if (norm in HIGH_RISK_TOOLS) {
            return RiskLevel.HIGH to "উচ্চ-ঝুঁকিপূর্ণ অ্যাকশন ($norm): চালানোর আগে আপনার স্পষ্ট অনুমতি দরকার।"
        }
        val (argRisk, argReason) = classifyCommandRisk(argumentsSummary)
        if (argRisk == RiskLevel.HIGH) {
            return RiskLevel.HIGH to argReason
        }
        if (norm in MEDIUM_RISK_TOOLS) {
            return RiskLevel.MEDIUM to "ব্যবহারকারীর ডেটা বা অ্যাপের অবস্থা পরিবর্তনকারী অ্যাকশন ($norm)।"
        }
        return RiskLevel.LOW to "Read-only or reversible action ($norm)."
    }

    /**
     * Evaluates a user command or tool invocation from any entry point.
     * Background/Scheduled/Wake-Word origins NEVER silently execute HIGH-risk actions.
     */
    fun evaluateCommand(
        command: String,
        origin: ExecutionOrigin,
        confirmBeforeSendEnabled: Boolean,
        userConfirmed: Boolean = false,
        confirmationToken: String? = null
    ): SecurityDecision {
        purgeExpired()
        val (risk, reason) = classifyCommandRisk(command)
        if (risk == RiskLevel.LOW) {
            return SecurityDecision(allowed = true, riskLevel = risk, requiresConfirmation = false, reason = reason)
        }

        // Background/scheduled tasks cannot bypass HIGH risk even if confirmBeforeSend is off.
        val isAutonomousBackground = origin in setOf(ExecutionOrigin.BACKGROUND, ExecutionOrigin.SCHEDULED)
        val needsConfirm = risk == RiskLevel.HIGH && (confirmBeforeSendEnabled || isAutonomousBackground)

        if (!needsConfirm) {
            return SecurityDecision(allowed = true, riskLevel = risk, requiresConfirmation = false, reason = reason)
        }

        if (userConfirmed && !isAutonomousBackground) {
            return SecurityDecision(allowed = true, riskLevel = risk, requiresConfirmation = false, reason = "Explicitly confirmed by user.")
        }

        if (!confirmationToken.isNullOrBlank() && consumeConfirmationToken(confirmationToken)) {
            return SecurityDecision(allowed = true, riskLevel = risk, requiresConfirmation = false, reason = "Confirmed via valid token.")
        }

        val token = createPendingConfirmation(command, "COMMAND", origin, risk, reason)
        return SecurityDecision(
            allowed = false,
            riskLevel = risk,
            requiresConfirmation = true,
            reason = reason,
            confirmationToken = token
        )
    }

    fun evaluateTool(
        toolName: String,
        argumentsSummary: String,
        origin: ExecutionOrigin,
        confirmBeforeSendEnabled: Boolean,
        userConfirmed: Boolean = false,
        confirmationToken: String? = null
    ): SecurityDecision {
        purgeExpired()
        val (risk, reason) = classifyToolRisk(toolName, argumentsSummary)
        if (risk != RiskLevel.HIGH) {
            return SecurityDecision(allowed = true, riskLevel = risk, requiresConfirmation = false, reason = reason)
        }
        val isAutonomousBackground = origin in setOf(ExecutionOrigin.BACKGROUND, ExecutionOrigin.SCHEDULED)
        if (!confirmBeforeSendEnabled && !isAutonomousBackground) {
            return SecurityDecision(allowed = true, riskLevel = risk, requiresConfirmation = false, reason = reason)
        }
        if (userConfirmed && !isAutonomousBackground) {
            return SecurityDecision(allowed = true, riskLevel = risk, requiresConfirmation = false, reason = "Confirmed by user.")
        }
        if (!confirmationToken.isNullOrBlank() && consumeConfirmationToken(confirmationToken)) {
            return SecurityDecision(allowed = true, riskLevel = risk, requiresConfirmation = false, reason = "Confirmed via valid token.")
        }
        val token = createPendingConfirmation(argumentsSummary, toolName, origin, risk, reason)
        return SecurityDecision(
            allowed = false,
            riskLevel = risk,
            requiresConfirmation = true,
            reason = reason,
            confirmationToken = token
        )
    }

    fun getPendingConfirmation(token: String): PendingConfirmation? {
        purgeExpired()
        return pendingConfirmations[token]
    }

    fun getLatestPendingConfirmation(): PendingConfirmation? {
        purgeExpired()
        return pendingConfirmations.values.maxByOrNull { it.createdAtMs }
    }

    fun consumeConfirmationToken(token: String): Boolean {
        purgeExpired()
        return pendingConfirmations.remove(token) != null
    }

    fun cancelPendingConfirmation(token: String) {
        pendingConfirmations.remove(token)
    }

    fun clearAllPending() {
        pendingConfirmations.clear()
    }

    private fun createPendingConfirmation(
        command: String,
        toolName: String,
        origin: ExecutionOrigin,
        risk: RiskLevel,
        reason: String
    ): String {
        val token = UUID.randomUUID().toString().take(8)
        pendingConfirmations[token] = PendingConfirmation(token, command, toolName, origin, risk, reason)
        return token
    }

    private fun purgeExpired() {
        val now = System.currentTimeMillis()
        pendingConfirmations.entries.removeIf { now - it.value.createdAtMs > CONFIRMATION_TTL_MS }
    }
}
