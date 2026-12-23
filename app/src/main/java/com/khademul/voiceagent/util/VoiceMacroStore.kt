package com.khademul.voiceagent.util

import android.content.Context
import com.khademul.voiceagent.storage.SecurePrefs

/**
 * Stores user-defined custom voice macros in format:
 * trigger phrase = step1; step2; step3
 * Example: অফিস যাচ্ছি = ভলিউম 80; টর্চ অফ; ওপেন maps
 */
object VoiceMacroStore {
    fun parseMacros(context: Context): Map<String, List<String>> {
        val raw = SecurePrefs(context).voiceMacrosRaw
        if (raw.isBlank()) return emptyMap()
        val map = linkedMapOf<String, List<String>>()
        raw.split("\n").forEach { line ->
            val idx = line.indexOf('=')
            if (idx > 0) {
                val trigger = line.substring(0, idx).trim().lowercase()
                val steps = line.substring(idx + 1).split(";").map { it.trim() }.filter { it.isNotEmpty() }
                if (trigger.isNotEmpty() && steps.isNotEmpty()) {
                    map[trigger] = steps
                }
            }
        }
        return map
    }

    fun tryMatchMacro(context: Context, command: String): Pair<String, List<String>>? {
        val c = command.trim().lowercase()
        val macros = parseMacros(context)
        for ((trigger, steps) in macros) {
            if (c == trigger || c.contains(trigger)) {
                return trigger to steps
            }
        }
        return null
    }
}
