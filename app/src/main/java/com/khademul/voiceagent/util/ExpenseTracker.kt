package com.khademul.voiceagent.util

import android.content.Context
import com.khademul.voiceagent.storage.LocalMemoryDb
import java.util.regex.Pattern

/**
 * Offline Quick Expense & Receipt Logger stored strictly in local SQLite.
 */
object ExpenseTracker {
    fun tryLogOrQuery(context: Context, rawInput: String): String? {
        val text = LocalIntentRouter.normalizeBanglaDigits(rawInput).trim()
        val c = text.lowercase()
        val db = LocalMemoryDb(context)

        if (c.contains("খরচ হিসাব") || c.contains("মোট খরচ") || c.contains("expense summary") || c == "expenses") {
            return db.getExpenseSummary()
        }

        val isExpense = c.contains("টাকা") || c.contains("খরচ") || c.contains("bdt") || c.contains("tk")
        if (!isExpense) return null

        val m = Pattern.compile("(\\d+(?:\\.\\d+)?)").matcher(text)
        if (!m.find()) return null
        val amount = m.group(1)?.toDoubleOrNull() ?: return null
        val note = text.replace(Regex("(আজ|আজকে|টাকা|খরচ|tk|bdt|দিলাম|হয়েছে)"), "").replace(Regex("\\d+(?:\\.\\d+)?"), "").trim()
            .ifBlank { "দৈনন্দিন খরচ" }
        val category = detectCategory(c)
        db.addExpense(amount, category, note)
        return "খরচ সেভ হয়েছে: ৳${amount.toLong()} ($category) — $note\n${db.getExpenseSummary()}"
    }

    private fun detectCategory(c: String): String = when {
        c.contains("রিকশা") || c.contains("বাস") || c.contains("গাড়ি") || c.contains("ভাড়া") || c.contains("fuel") -> "যাতায়াত"
        c.contains("খাবার") || c.contains("চা") || c.contains("নাস্তা") || c.contains("ভাত") || c.contains("food") -> "খাবার"
        c.contains("বিল") || c.contains("নেট") || c.contains("রিচার্জ") || c.contains("wifi") -> "বিল/রিচার্জ"
        c.contains("ওষুধ") || c.contains("ডাক্তার") || c.contains("মেডিকেল") -> "স্বাস্থ্য"
        c.contains("বই") || c.contains("বাজার") || c.contains("শপ") -> "কেনাকাটা"
        else -> "অন্যান্য"
    }
}
