package com.khademul.voiceagent.util

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.regex.Pattern

/**
 * 100% Offline Math Calculator, Unit Converter & Date/Time Engine.
 */
object OfflineCalcEngine {
    fun tryHandle(rawInput: String): String? {
        val text = LocalIntentRouter.normalizeBanglaDigits(rawInput).trim()
        val c = text.lowercase()

        // Date / Time queries
        if (c == "time" || c.contains("সময় কত") || c.contains("কয়টা বাজে")) {
            val t = SimpleDateFormat("hh:mm a", Locale.US).format(Date())
            return "এখন সময়: $t"
        }
        if (c == "date" || c.contains("আজ কত তারিখ") || c.contains("আজকে কি বার")) {
            val d = SimpleDateFormat("EEEE, dd MMMM yyyy", Locale.US).format(Date())
            return "আজকের তারিখ: $d"
        }

        // Unit conversion: km <-> mile, kg <-> lb, c <-> f
        val u = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(km|কিমি|mile|মাইল|kg|কেজি|lb|পাউন্ড|°c|celsius|°f|fahrenheit)").matcher(c)
        if (u.find()) {
            val v = u.group(1)?.toDoubleOrNull() ?: return null
            val unit = u.group(2).orEmpty()
            return when (unit) {
                "km", "কিমি" -> "$v কিমি = ${"%.2f".format(v * 0.621371)} মাইল"
                "mile", "মাইল" -> "$v মাইল = ${"%.2f".format(v * 1.60934)} কিমি"
                "kg", "কেজি" -> "$v কেজি = ${"%.2f".format(v * 2.20462)} পাউন্ড"
                "lb", "পাউন্ড" -> "$v পাউন্ড = ${"%.2f".format(v / 2.20462)} কেজি"
                "°c", "celsius" -> "$v °C = ${"%.1f".format(v * 9.0 / 5.0 + 32.0)} °F"
                "°f", "fahrenheit" -> "$v °F = ${"%.1f".format((v - 32.0) * 5.0 / 9.0)} °C"
                else -> null
            }
        }

        // Simple arithmetic: e.g. "125 * 8", "50+25", "100 / 4"
        val m = Pattern.compile("(-?\\d+(?:\\.\\d+)?)\\s*([+\\-*/×÷])\\s*(-?\\d+(?:\\.\\d+)?)").matcher(c)
        if (m.find()) {
            val a = m.group(1)?.toDoubleOrNull() ?: return null
            val op = m.group(2).orEmpty()
            val b = m.group(3)?.toDoubleOrNull() ?: return null
            val res = when (op) {
                "+" -> a + b
                "-" -> a - b
                "*", "×" -> a * b
                "/", "÷" -> if (b == 0.0) return "শূন্য দিয়ে ভাগ করা যায় না।" else a / b
                else -> return null
            }
            val clean = if (res % 1.0 == 0.0) res.toLong().toString() else "%.2f".format(res)
            return "হিসাব: $a $op $b = $clean"
        }
        return null
    }
}
