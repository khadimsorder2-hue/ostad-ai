package com.khademul.voiceagent.agent

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Ostad v10.0 Error Recovery & Action Verification Engine (Items 28, 29, 66, 80).
 */
enum class ErrorCategory {
    NETWORK_OFFLINE,
    DNS_FAILURE,
    TIMEOUT,
    RATE_LIMIT,
    SERVER_ERROR,
    AUTH_ERROR,
    PERMISSION_DENIED,
    UI_ELEMENT_NOT_FOUND,
    LOOP_DETECTED,
    SECURITY_BLOCKED,
    VALIDATION_ERROR,
    UNSUPPORTED_ACTION,
    EXECUTION_ERROR
}

enum class RecoveryStrategy {
    RETRY_WITH_BACKOFF,
    FAILOVER_PROVIDER_OR_MODEL,
    REFRESH_SCREEN_AND_RETRY,
    FALLBACK_TO_VISION,
    OFFLINE_CHECKPOINT,
    ASK_USER,
    ABORT_SAFELY
}

data class RecoveryPlan(
    val category: ErrorCategory,
    val strategy: RecoveryStrategy,
    val retryDelayMs: Long = 0L,
    val canRetry: Boolean = false,
    val userMessage: String
)

object ErrorRecoveryEngine {
    const val MAX_SAFE_RETRIES = 3

    fun classifyHttpStatus(code: Int): ErrorCategory = when {
        code == 401 || code == 403 -> ErrorCategory.AUTH_ERROR
        code == 429 -> ErrorCategory.RATE_LIMIT
        code >= 500 -> ErrorCategory.SERVER_ERROR
        else -> ErrorCategory.EXECUTION_ERROR
    }

    fun classifyException(e: Throwable): ErrorCategory = when (e) {
        is UnknownHostException -> ErrorCategory.DNS_FAILURE
        is SocketTimeoutException -> ErrorCategory.TIMEOUT
        is SecurityException -> ErrorCategory.PERMISSION_DENIED
        is IOException -> ErrorCategory.NETWORK_OFFLINE
        else -> ErrorCategory.EXECUTION_ERROR
    }

    /**
     * Determines a bounded, safe recovery plan without ever blindly retrying
     * non-idempotent HIGH-risk external actions.
     */
    fun decideRecovery(
        category: ErrorCategory,
        attempt: Int,
        isHighRiskNonIdempotent: Boolean = false
    ): RecoveryPlan {
        if (isHighRiskNonIdempotent && category in setOf(ErrorCategory.TIMEOUT, ErrorCategory.NETWORK_OFFLINE, ErrorCategory.SERVER_ERROR)) {
            return RecoveryPlan(
                category = category,
                strategy = RecoveryStrategy.ASK_USER,
                canRetry = false,
                userMessage = "সংযোগ সমস্যার কারণে সংবেদনশীল কাজটির অবস্থা নিশ্চিত হওয়া যায়নি। ডুপ্লিকেট এড়াতে স্বয়ংক্রিয় রিট্রাই বন্ধ রাখা হয়েছে।"
            )
        }

        val withinLimit = attempt < MAX_SAFE_RETRIES
        val backoffMs = (1500L * (1 shl attempt.coerceIn(0, 3))).coerceAtMost(12_000L)

        return when (category) {
            ErrorCategory.NETWORK_OFFLINE, ErrorCategory.DNS_FAILURE -> RecoveryPlan(
                category = category,
                strategy = RecoveryStrategy.OFFLINE_CHECKPOINT,
                canRetry = false,
                userMessage = "ইন্টারনেট সংযোগ বিচ্ছিন্ন হয়েছে। কাজের চেকপয়েন্ট সেভ রাখা হয়েছে—সংযোগ ফিরলে নিরাপদে চালু করা যাবে।"
            )
            ErrorCategory.RATE_LIMIT, ErrorCategory.SERVER_ERROR -> RecoveryPlan(
                category = category,
                strategy = if (withinLimit) RecoveryStrategy.FAILOVER_PROVIDER_OR_MODEL else RecoveryStrategy.ABORT_SAFELY,
                retryDelayMs = backoffMs,
                canRetry = withinLimit,
                userMessage = "AI সার্ভারে সাময়িক চাপ/রেট লিমিট—অন্য কী/মডেলে সুইচ করা হচ্ছে।"
            )
            ErrorCategory.TIMEOUT -> RecoveryPlan(
                category = category,
                strategy = if (withinLimit) RecoveryStrategy.RETRY_WITH_BACKOFF else RecoveryStrategy.ABORT_SAFELY,
                retryDelayMs = backoffMs,
                canRetry = withinLimit,
                userMessage = "সার্ভার সাড়া দিতে দেরি করছে—পুনরায় চেষ্টা করা হচ্ছে।"
            )
            ErrorCategory.UI_ELEMENT_NOT_FOUND -> RecoveryPlan(
                category = category,
                strategy = when (attempt) {
                    0 -> RecoveryStrategy.REFRESH_SCREEN_AND_RETRY
                    1 -> RecoveryStrategy.FALLBACK_TO_VISION
                    else -> RecoveryStrategy.ASK_USER
                },
                retryDelayMs = 800L,
                canRetry = attempt < 2,
                userMessage = "স্ক্রিনে কাঙ্ক্ষিত বাটনটি পাওয়া যায়নি—স্ক্রিন রিফ্রেশ করে বিকল্প খোঁজা হচ্ছে।"
            )
            ErrorCategory.LOOP_DETECTED -> RecoveryPlan(
                category = category,
                strategy = RecoveryStrategy.ABORT_SAFELY,
                canRetry = false,
                userMessage = "একই ধাপে অগ্রগতি না হওয়ায় নিরাপত্তার জন্য কাজটি থামানো হয়েছে।"
            )
            ErrorCategory.PERMISSION_DENIED -> RecoveryPlan(
                category = category,
                strategy = RecoveryStrategy.ASK_USER,
                canRetry = false,
                userMessage = "প্রয়োজনীয় Android অনুমতি নেই। Permission Center থেকে অনুমতি দিন।"
            )
            ErrorCategory.SECURITY_BLOCKED -> RecoveryPlan(
                category = category,
                strategy = RecoveryStrategy.ASK_USER,
                canRetry = false,
                userMessage = "এই সংবেদনশীল কাজটির জন্য আপনার স্পষ্ট অনুমোদন প্রয়োজন।"
            )
            else -> RecoveryPlan(
                category = category,
                strategy = RecoveryStrategy.ABORT_SAFELY,
                canRetry = false,
                userMessage = "কাজটি সম্পন্ন করা যায়নি ($category)।"
            )
        }
    }
}

/**
 * Post-Action Verification Engine (Item 28).
 * Compares pre/post screen snapshots or tool return payloads to avoid false success claims.
 */
object VerificationEngine {
    fun verifyUiTransition(beforeScreen: String, afterScreen: String, beforePkg: String, afterPkg: String): Boolean {
        if (beforePkg != afterPkg && afterPkg.isNotBlank()) return true
        return beforeScreen.trim() != afterScreen.trim() && afterScreen.isNotBlank() && afterScreen != "EMPTY_SCREEN"
    }

    fun verifyTextPresent(screenText: String, expectedSubstring: String): Boolean {
        if (expectedSubstring.isBlank()) return false
        return screenText.contains(expectedSubstring.trim(), ignoreCase = true)
    }
}
