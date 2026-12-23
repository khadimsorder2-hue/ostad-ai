package com.khademul.voiceagent.util

/**
 * Splits compound commands into previewable step-by-step plans (Dry-Run Mode).
 */
object GoalPlanner {
    fun splitIntoSteps(command: String): List<String> {
        val parts = command.split(Regex("(?i)(\\s+এবং\\s+|\\s+তারপর\\s+|\\s+এরপর\\s+|\\s+and\\s+|\\s+then\\s+|;)"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        return if (parts.size >= 2) parts else listOf(command.trim())
    }
}
