package com.khademul.voiceagent.agent

/**
 * Ostad v10.0 Persistent Task-State Representation (TSR, arXiv:2607.00502, July 2026).
 * Separates global persistent task state from transient screen observations so long-horizon
 * autonomous cross-app workflows maintain crystal-clear awareness of:
 *  - Original objective
 *  - Verified completed milestones
 *  - Active subgoal & visited apps
 *  - Last UI transition verdict & remaining step budget
 */
class TaskStateTracker {

    private var objective: String = ""
    private val milestones = mutableListOf<String>()
    private val visitedApps = LinkedHashSet<String>()
    private var activeSubgoal: String = ""
    private var lastTransition: String = "INITIAL"

    @Synchronized
    fun start(goal: String, firstSubgoal: String = "") {
        objective = goal.trim().take(160)
        milestones.clear()
        visitedApps.clear()
        activeSubgoal = firstSubgoal.trim().take(100)
        lastTransition = "INITIAL"
    }

    @Synchronized
    fun recordAppVisit(packageName: String) {
        val clean = packageName.substringAfterLast('.').trim()
        if (clean.isNotEmpty()) visitedApps.add(clean)
    }

    @Synchronized
    fun recordTransition(action: String, outcome: String, nextSubgoal: String = "") {
        lastTransition = "$action -> $outcome"
        if (outcome == "PROGRESSED" || outcome == "SUCCESS") {
            val note = "${action.uppercase()}${if (activeSubgoal.isNotBlank()) " ($activeSubgoal)" else ""}"
            if (milestones.lastOrNull() != note) {
                milestones.add(note.take(70))
                while (milestones.size > 8) milestones.removeAt(0)
            }
        }
        if (nextSubgoal.isNotBlank()) {
            activeSubgoal = nextSubgoal.trim().take(100)
        }
    }

    /** v10.5: যাচাইকৃত মাইলফলকের কপি — HonestReportBuilder-এর "এতদূরে" সেকশনের জন্য। */
    @Synchronized
    fun milestonesSnapshot(): List<String> = milestones.toList()

    @Synchronized
    fun buildStateBlock(stepsRemaining: Int): String = buildString {
        if (objective.isBlank()) return ""
        append("OBJECTIVE: ").append(objective).append('\n')
        if (activeSubgoal.isNotBlank()) append("ACTIVE_SUBGOAL: ").append(activeSubgoal).append('\n')
        append("LAST_TRANSITION: ").append(lastTransition).append(" | STEPS_LEFT: ").append(stepsRemaining.coerceAtLeast(0)).append('\n')
        if (visitedApps.isNotEmpty()) append("VISITED_APPS: ").append(visitedApps.joinToString(" -> ")).append('\n')
        if (milestones.isNotEmpty()) append("VERIFIED_MILESTONES: ").append(milestones.joinToString("; "))
    }.trim()
}
