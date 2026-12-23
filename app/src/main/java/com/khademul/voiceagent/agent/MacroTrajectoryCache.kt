package com.khademul.voiceagent.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Ostad v10.0 Macro Trajectory Cache (inspired by DroidRun / MobileRun 2026
 * "Macro Replay with Agent Handoff").
 * Records verified, low-risk multi-step UI action trajectories for repeated goals
 * so Ostad can replay them deterministically with zero LLM latency per step, and
 * smoothly hand off back to the Gemini agent if any screen diverges.
 */
object MacroTrajectoryCache {

    private const val PREF_NAME = "ostad_macro_cache"
    private const val KEY_MACROS = "verified_macros_json"
    private const val MAX_MACROS = 24
    private const val MAX_STEPS_PER_MACRO = 8

    private val SAFE_REPLAY_ACTIONS = setOf(
        "OPEN_APP", "CLICK_BY_TEXT", "SCROLL_DOWN", "SCROLL_UP",
        "OPEN_SYSTEM_SETTINGS", "WEB_CONTROL", "EXEC_CAPABILITY",
        "HOME", "BACK", "WAIT"
    )

    data class MacroStep(
        val action: String,
        val appName: String = "",
        val text: String = "",
        val url: String = "",
        val expectedPackage: String = ""
    )

    data class CachedMacro(
        val normalizedGoal: String,
        val steps: List<MacroStep>,
        val hitCount: Int = 1,
        val updatedAtMs: Long = System.currentTimeMillis()
    )

    fun normalizeGoal(goal: String): String =
        goal.trim().lowercase()
            .replace(Regex("[।.!?]+$"), "")
            .replace(Regex("\\s+"), " ")

    fun isSafeForReplay(steps: List<MacroStep>): Boolean {
        if (steps.isEmpty() || steps.size > MAX_STEPS_PER_MACRO) return false
        return steps.all { it.action in SAFE_REPLAY_ACTIONS }
    }

    fun recordSuccessfulTrajectory(context: Context, userGoal: String, steps: List<MacroStep>) {
        if (!isSafeForReplay(steps)) return
        val key = normalizeGoal(userGoal)
        if (key.length < 4) return
        val all = loadAll(context).toMutableList()
        val idx = all.indexOfFirst { it.normalizedGoal == key }
        val entry = if (idx >= 0) {
            all[idx].copy(steps = steps, hitCount = all[idx].hitCount + 1, updatedAtMs = System.currentTimeMillis())
        } else {
            CachedMacro(key, steps, 1, System.currentTimeMillis())
        }
        if (idx >= 0) all.removeAt(idx)
        all.add(0, entry)
        saveAll(context, all.take(MAX_MACROS))
    }

    fun findMatchingMacro(context: Context, userGoal: String): CachedMacro? {
        val key = normalizeGoal(userGoal)
        if (key.length < 4) return null
        return loadAll(context).firstOrNull { it.normalizedGoal == key }
    }

    fun invalidateMacro(context: Context, userGoal: String) {
        val key = normalizeGoal(userGoal)
        val filtered = loadAll(context).filterNot { it.normalizedGoal == key }
        saveAll(context, filtered)
    }

    fun buildMacroHintForPrompt(context: Context, userGoal: String): String {
        val macro = findMatchingMacro(context, userGoal) ?: return ""
        val seq = macro.steps.joinToString(" -> ") { s ->
            val arg = s.appName.ifBlank { s.text }.ifBlank { s.url }.take(28)
            if (arg.isNotBlank()) "${s.action}($arg)" else s.action
        }
        return "Verified macro (${macro.hitCount}x): $seq"
    }

    internal fun serialize(macros: List<CachedMacro>): String {
        val arr = JSONArray()
        macros.forEach { m ->
            val stepsArr = JSONArray()
            m.steps.forEach { s ->
                stepsArr.put(JSONObject().apply {
                    put("a", s.action)
                    put("app", s.appName)
                    put("txt", s.text)
                    put("url", s.url)
                    put("pkg", s.expectedPackage)
                })
            }
            arr.put(JSONObject().apply {
                put("g", m.normalizedGoal)
                put("h", m.hitCount)
                put("t", m.updatedAtMs)
                put("s", stepsArr)
            })
        }
        return arr.toString()
    }

    internal fun deserialize(raw: String?): List<CachedMacro> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<CachedMacro>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val sArr = o.optJSONArray("s") ?: continue
                val steps = mutableListOf<MacroStep>()
                for (j in 0 until sArr.length()) {
                    val so = sArr.optJSONObject(j) ?: continue
                    steps.add(
                        MacroStep(
                            action = so.optString("a"),
                            appName = so.optString("app"),
                            text = so.optString("txt"),
                            url = so.optString("url"),
                            expectedPackage = so.optString("pkg")
                        )
                    )
                }
                if (steps.isNotEmpty()) {
                    out.add(
                        CachedMacro(
                            normalizedGoal = o.optString("g"),
                            steps = steps,
                            hitCount = o.optInt("h", 1),
                            updatedAtMs = o.optLong("t", 0L)
                        )
                    )
                }
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun loadAll(context: Context): List<CachedMacro> {
        val raw = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MACROS, null)
        return deserialize(raw)
    }

    private fun saveAll(context: Context, macros: List<CachedMacro>) {
        try {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_MACROS, serialize(macros))
                .apply()
        } catch (_: Exception) {}
    }
}
