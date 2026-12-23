package com.khademul.voiceagent.util

import android.content.Context

/**
 * Ostad v10.0 Undo & Rollback Stack (Item 94).
 * Supports multi-level undo (up to 10 reversible local operations) with descriptions.
 */
object UndoManager {
    private data class UndoEntry(val label: String, val rollback: () -> String)
    private const val MAX_STACK = 10
    private val stack = ArrayDeque<UndoEntry>()
    @Volatile private var isRollingBack = false

    fun recordUndo(action: () -> String) = recordUndo("previous state", action)

    fun recordUndo(label: String, action: () -> String) {
        if (isRollingBack) return
        synchronized(stack) {
            stack.addLast(UndoEntry(label, action))
            while (stack.size > MAX_STACK) stack.removeFirst()
        }
    }

    fun canUndo(): Boolean = synchronized(stack) { stack.isNotEmpty() }

    fun performUndo(context: Context): String {
        val entry = synchronized(stack) { stack.removeLastOrNull() }
            ?: return "আগের কোনো রিভার্সিবল পরিবর্তন নেই যা রোলব্যাক করা যাবে।"
        isRollingBack = true
        return try {
            "রোলব্যাক সম্পন্ন (${entry.label}): " + entry.rollback()
        } catch (e: Exception) {
            "রোলব্যাক ব্যর্থ: ${e.message}"
        } finally {
            isRollingBack = false
        }
    }
}
