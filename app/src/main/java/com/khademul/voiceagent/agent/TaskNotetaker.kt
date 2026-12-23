package com.khademul.voiceagent.agent

/**
 * Ostad v10.0 Working-Memory Notetaker (inspired by Mobile-Agent-E Notetaker).
 * Maintains a compact, structured cross-app fact scratchpad during multi-step tasks
 * so facts collected from earlier screens or tools are never lost when context trims.
 */
class TaskNotetaker(private val maxFacts: Int = 12) {

    private val facts = LinkedHashMap<String, String>()

    @Synchronized
    fun clear() {
        facts.clear()
    }

    @Synchronized
    fun recordFact(key: String, value: String) {
        val k = key.trim().take(48)
        val v = value.trim().take(240)
        if (k.isEmpty() || v.isEmpty()) return
        facts[k] = v
        while (facts.size > maxFacts) {
            val firstKey = facts.keys.firstOrNull() ?: break
            facts.remove(firstKey)
        }
    }

    @Synchronized
    fun recordToolResult(toolName: String, result: String) {
        val trimmed = result.trim()
        if (trimmed.isEmpty() || trimmed.length < 4) return
        recordFact("tool:$toolName", trimmed.take(220))
    }

    @Synchronized
    fun recordProgressNote(progress: String) {
        val trimmed = progress.trim()
        if (trimmed.length >= 8) {
            recordFact("progress", trimmed.take(240))
        }
    }

    @Synchronized
    fun buildScratchpadBlock(): String {
        if (facts.isEmpty()) return ""
        return facts.entries.joinToString("\n") { (k, v) -> "- $k: $v" }
    }

    @Synchronized
    fun size(): Int = facts.size
}
