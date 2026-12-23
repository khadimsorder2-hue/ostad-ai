package com.khademul.voiceagent.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Ostad v10.0 Operational Playbook Engine (inspired by Google Research MAPLE, Oct 2026).
 * Maintains structured per-app operational playbooks (built-in high-reliability rules +
 * dynamically learned self-correcting guidelines) and retrieves compact, relevant
 * playbook instructions for the active foreground app and user goal.
 */
object OperationalPlaybookEngine {

    private const val PREF_NAME = "ostad_maple_playbooks"
    private const val KEY_LEARNED = "learned_rules_json"
    private const val MAX_LEARNED_RULES = 40

    data class PlaybookRule(
        val packageHint: String,
        val goalKeywords: List<String>,
        val guideline: String,
        val successCount: Int = 1,
        val failureCount: Int = 0
    ) {
        fun reliabilityScore(): Double {
            val total = (successCount + failureCount).coerceAtLeast(1)
            return successCount.toDouble() / total.toDouble()
        }
    }

    private val builtInPlaybooks: List<PlaybookRule> = listOf(
        PlaybookRule(
            packageHint = "com.whatsapp",
            goalKeywords = listOf("whatsapp", "message", "send", "মেসেজ", "পাঠাও", "call"),
            guideline = "In WhatsApp: prefer EXEC_CAPABILITY(whatsapp_chat) if phone number is known; otherwise tap Search icon, type exact contact name, open chat, type message, and wait for ASK_CONFIRM before tapping Send."
        ),
        PlaybookRule(
            packageHint = "com.google.android.youtube",
            goalKeywords = listOf("youtube", "video", "song", "play", "গান", "ভিডিও"),
            guideline = "In YouTube: prefer EXEC_CAPABILITY(youtube_search) to jump directly to results; tap video title (not ad card) to play; dismiss Shorts/Premium popups with BACK or 'Not now'."
        ),
        PlaybookRule(
            packageHint = "com.android.chrome",
            goalKeywords = listOf("chrome", "web", "search", "site", "browser", "ওয়েব"),
            guideline = "In Chrome/Web: prefer WEB_CONTROL in Ostad WebHub for pre-mapped shortcuts/DOM actions; in Chrome tap address bar directly and press Enter rather than scrolling."
        ),
        PlaybookRule(
            packageHint = "com.android.settings",
            goalKeywords = listOf("settings", "wifi", "bluetooth", "battery", "display", "সেটিংস"),
            guideline = "In Android Settings: prefer OPEN_SYSTEM_SETTINGS or EXEC_CAPABILITY(settings_page) to jump directly to the exact settings screen instead of scrolling the main menu."
        ),
        PlaybookRule(
            packageHint = "com.bKash.customerapp",
            goalKeywords = listOf("bkash", "বিকাশ", "nagad", "নগদ", "money", "টাকা", "pay"),
            guideline = "Financial Safety Playbook: NEVER auto-submit PIN, OTP, or final Send Money tap. Navigate up to confirmation screen and ALWAYS call ASK_CONFIRM."
        ),
        PlaybookRule(
            packageHint = "com.google.android.apps.maps",
            goalKeywords = listOf("map", "direction", "navigate", "route", "ম্যাপ", "রাস্তা"),
            guideline = "In Google Maps: prefer MAPS_NAVIGATE or EXEC_CAPABILITY(maps_search) for instant routing instead of manual UI search."
        ),
        PlaybookRule(
            packageHint = "com.google.android.gm",
            goalKeywords = listOf("gmail", "email", "mail", "ইমেইল", "মেইল"),
            guideline = "In Gmail: prefer COMPOSE_EMAIL deep-link to prefill recipient/subject/body, then call ASK_CONFIRM before sending."
        ),
        PlaybookRule(
            packageHint = "",
            goalKeywords = listOf("alarm", "timer", "অ্যালার্ম", "টাইমার"),
            guideline = "For Alarm/Timer: ALWAYS prefer EXEC_CAPABILITY(set_alarm / set_timer) for 1-step deterministic creation instead of tapping Clock UI."
        )
    )

    fun retrievePlaybookBlock(
        context: Context?,
        currentPackage: String,
        userCommand: String,
        maxRules: Int = 3
    ): String {
        val learned = if (context != null) loadLearnedRules(context) else emptyList()
        val selected = selectRules(builtInPlaybooks + learned, currentPackage, userCommand, maxRules)
        if (selected.isEmpty()) return ""
        return selected.joinToString("\n") { "- ${it.guideline}" }
    }

    internal fun selectRules(
        allRules: List<PlaybookRule>,
        currentPackage: String,
        userCommand: String,
        maxRules: Int = 3
    ): List<PlaybookRule> {
        val pkgLower = currentPackage.trim().lowercase()
        val cmdLower = userCommand.trim().lowercase()
        return allRules
            .mapNotNull { rule ->
                var score = 0.0
                if (rule.packageHint.isNotBlank() && pkgLower.contains(rule.packageHint.lowercase())) {
                    score += 5.0
                }
                val kwHits = rule.goalKeywords.count { kw -> kw.isNotBlank() && cmdLower.contains(kw.lowercase()) }
                score += kwHits * 2.5
                if (score <= 0.0) return@mapNotNull null
                score += rule.reliabilityScore()
                rule to score
            }
            .sortedByDescending { it.second }
            .distinctBy { it.first.guideline }
            .take(maxRules)
            .map { it.first }
    }

    fun recordOutcome(
        context: Context,
        packageHint: String,
        goalText: String,
        guideline: String,
        succeeded: Boolean
    ) {
        val cleanGuideline = guideline.trim().take(220)
        if (cleanGuideline.length < 12) return
        val rules = loadLearnedRules(context).toMutableList()
        val idx = rules.indexOfFirst { it.guideline.equals(cleanGuideline, ignoreCase = true) }
        if (idx >= 0) {
            val old = rules[idx]
            rules[idx] = old.copy(
                successCount = old.successCount + if (succeeded) 1 else 0,
                failureCount = old.failureCount + if (succeeded) 0 else 1
            )
        } else if (succeeded) {
            val kws = goalText.lowercase()
                .split(Regex("[^a-z0-9\\u0980-\\u09FF]+"))
                .filter { it.length >= 3 }
                .distinct()
                .take(4)
            rules.add(0, PlaybookRule(packageHint.take(64), kws, cleanGuideline, 1, 0))
        }
        // Keep highest-reliability recent rules within compact cap
        val trimmed = rules
            .filter { it.failureCount < 4 || it.reliabilityScore() >= 0.4 }
            .take(MAX_LEARNED_RULES)
        saveLearnedRules(context, trimmed)
    }

    private fun loadLearnedRules(context: Context): List<PlaybookRule> {
        return try {
            val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getString(KEY_LEARNED, null) ?: return emptyList()
            val arr = JSONArray(raw)
            val out = mutableListOf<PlaybookRule>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val kwArr = o.optJSONArray("kws") ?: JSONArray()
                val kws = (0 until kwArr.length()).mapNotNull { kwArr.optString(it).takeIf { s -> s.isNotBlank() } }
                out.add(
                    PlaybookRule(
                        packageHint = o.optString("pkg"),
                        goalKeywords = kws,
                        guideline = o.optString("guide"),
                        successCount = o.optInt("ok", 1),
                        failureCount = o.optInt("fail", 0)
                    )
                )
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun saveLearnedRules(context: Context, rules: List<PlaybookRule>) {
        try {
            val arr = JSONArray()
            rules.forEach { r ->
                arr.put(JSONObject().apply {
                    put("pkg", r.packageHint)
                    put("kws", JSONArray(r.goalKeywords))
                    put("guide", r.guideline)
                    put("ok", r.successCount)
                    put("fail", r.failureCount)
                })
            }
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LEARNED, arr.toString())
                .apply()
        } catch (_: Exception) {}
    }
}
