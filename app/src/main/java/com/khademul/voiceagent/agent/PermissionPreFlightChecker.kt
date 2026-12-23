package com.khademul.voiceagent.agent

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

/**
 * Ostad v10.0 Pre-Flight Permission Checker & Checkpoint Auto-Resume.
 * Inspects a spoken/typed command before execution, identifies any missing Android
 * runtime permissions required for that task, stores the task as a short-lived
 * auto-resume checkpoint, and resumes seamlessly the moment the user taps Allow.
 */
object PermissionPreFlightChecker {

    private const val PENDING_TTL_MS = 120_000L

    data class PendingAutoResumeTask(
        val command: String,
        val origin: ExecutionOrigin,
        val missingPermissions: List<String>,
        val reasonBn: String,
        val savedAtMs: Long = System.currentTimeMillis()
    ) {
        fun isFresh(nowMs: Long = System.currentTimeMillis()): Boolean =
            (nowMs - savedAtMs) <= PENDING_TTL_MS
    }

    data class PreFlightRequirement(
        val permissions: List<String>,
        val reasonBn: String
    )

    @Volatile
    private var pendingTask: PendingAutoResumeTask? = null

    fun requiredForCommand(command: String): PreFlightRequirement {
        val c = command.trim().lowercase()
        val needed = LinkedHashSet<String>()
        val reasons = mutableListOf<String>()

        if (Regex("\\b(call|dial|phone)\\b|কল|ফোন\\s*দাও|ফোন\\s*কর").containsMatchIn(c)) {
            needed.add(Manifest.permission.CALL_PHONE)
            needed.add(Manifest.permission.READ_CONTACTS)
            reasons.add("কল ও কনট্যাক্ট")
        }
        if (Regex("\\b(sms|text\\s+message)\\b|এসএমএস|মেসেজ\\s*পাঠা").containsMatchIn(c)) {
            needed.add(Manifest.permission.SEND_SMS)
            needed.add(Manifest.permission.READ_CONTACTS)
            reasons.add("SMS ও কনট্যাক্ট")
        }
        if (Regex("\\b(read\\s+sms|inbox|otp)\\b|মেসেজ\\s*পড়").containsMatchIn(c)) {
            needed.add(Manifest.permission.READ_SMS)
            reasons.add("SMS পড়া")
        }
        if (Regex("\\b(calendar|meeting|schedule\\s+event)\\b|ক্যালেন্ডার|মিটিং\\s*যোগ").containsMatchIn(c)) {
            needed.add(Manifest.permission.READ_CALENDAR)
            needed.add(Manifest.permission.WRITE_CALENDAR)
            reasons.add("ক্যালেন্ডার")
        }
        if (Regex("\\b(location|where\\s+am\\s+i|nearby)\\b|লোকেশন|আমি\\s*কোথায়").containsMatchIn(c)) {
            needed.add(Manifest.permission.ACCESS_FINE_LOCATION)
            reasons.add("লোকেশন")
        }
        if (Regex("\\b(torch|flashlight)\\b|টর্চ|ফ্ল্যাশলাইট").containsMatchIn(c)) {
            needed.add(Manifest.permission.CAMERA)
            reasons.add("ক্যামেরা/টর্চ")
        }

        return PreFlightRequirement(
            permissions = needed.toList(),
            reasonBn = reasons.distinct().joinToString(", ")
        )
    }

    fun checkMissing(context: Context, command: String): PreFlightRequirement {
        val req = requiredForCommand(command)
        val missing = req.permissions.filter { perm ->
            ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED
        }
        return PreFlightRequirement(missing, req.reasonBn)
    }

    fun savePendingTask(command: String, origin: ExecutionOrigin, missing: List<String>, reasonBn: String) {
        if (missing.isEmpty()) return
        pendingTask = PendingAutoResumeTask(command, origin, missing, reasonBn)
    }

    fun consumeIfReady(context: Context): PendingAutoResumeTask? {
        val task = pendingTask ?: return null
        if (!task.isFresh()) {
            pendingTask = null
            return null
        }
        val allGranted = task.missingPermissions.all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
        if (allGranted) {
            pendingTask = null
            return task
        }
        return null
    }

    fun clearPending() {
        pendingTask = null
    }
}
