package com.khademul.voiceagent.agent

import com.khademul.voiceagent.storage.LocalMemoryDb

/**
 * Ostad v10.0 Self-Evolving Experience Memory (inspired by Mobile-Agent-E, NeurIPS 2025).
 * Automatically distills reusable Tips and Shortcuts from completed & failed agent runs,
 * persisting them in LocalMemoryDb and injecting relevant experience into future runs so
 * Ostad improves over time without extra LLM overhead.
 */
object SelfEvolutionEngine {

    private const val CAT_TIP = "agent_tip"
    private const val CAT_SHORTCUT = "agent_shortcut"

    fun recordOutcome(
        db: LocalMemoryDb,
        command: String,
        primaryPackage: String,
        stepsExecuted: List<String>,
        succeeded: Boolean,
        failureReason: String = ""
    ) {
        val cleanCmd = command.trim().take(120)
        if (cleanCmd.length < 4) return
        val pkgKey = primaryPackage.substringAfterLast('.').ifBlank { "general" }.take(28)

        if (succeeded && stepsExecuted.size in 2..8) {
            val sequence = stepsExecuted.take(6).joinToString(" -> ") { it.take(40) }
            val shortcutKey = "shortcut_${pkgKey}_${cleanCmd.lowercase().hashCode().toUInt().toString(16).take(6)}"
            db.upsertLongTermMemory(
                key = shortcutKey,
                value = "Goal '$cleanCmd' succeeded via: $sequence",
                category = CAT_SHORTCUT,
                importance = 4,
                source = "self_evolution"
            )
        } else if (!succeeded && failureReason.isNotBlank()) {
            val tipKey = "tip_${pkgKey}_${failureReason.lowercase().hashCode().toUInt().toString(16).take(6)}"
            val lesson = buildTipFromFailure(pkgKey, failureReason, stepsExecuted.lastOrNull().orEmpty())
            db.upsertLongTermMemory(
                key = tipKey,
                value = lesson,
                category = CAT_TIP,
                importance = 4,
                source = "self_evolution"
            )
        }
    }

    internal fun buildTipFromFailure(appTag: String, failureReason: String, lastStep: String): String {
        val lower = failureReason.lowercase()
        return when {
            lower.contains("dialog") || lower.contains("popup") ->
                "In $appTag: dismiss popups or permission dialogs before clicking targets."
            lower.contains("loading") || lower.contains("timeout") ->
                "In $appTag: wait 1 step when loading indicators appear before retrying."
            lower.contains("not found") || lower.contains("no_effect") ->
                "In $appTag: if '$lastStep' has no effect, scroll or use alternative navigation/search."
            else ->
                "In $appTag: avoid repeating '$lastStep' after '$failureReason'; revise plan earlier."
        }
    }

    /**
     * Retrieves relevant Tips and Shortcuts for the current command and foreground app.
     */
    fun buildExperienceContext(db: LocalMemoryDb, command: String, currentPackage: String): String {
        val pkgToken = currentPackage.substringAfterLast('.').ifBlank { "" }
        val keywords = (command.lowercase().split(Regex("\\s+")).filter { it.length >= 3 } + pkgToken)
            .filter { it.isNotBlank() }
            .distinct()
            .take(4)

        val collected = LinkedHashMap<String, String>()
        for (kw in keywords) {
            for (item in db.retrieveRelevantMemory(kw, 6)) {
                if (item.category == CAT_TIP || item.category == CAT_SHORTCUT) {
                    collected[item.key] = "[${if (item.category == CAT_TIP) "TIP" else "SHORTCUT"}] ${item.value}"
                }
                if (collected.size >= 5) break
            }
            if (collected.size >= 5) break
        }
        if (collected.isEmpty()) return ""
        return collected.values.joinToString("\n")
    }
}
