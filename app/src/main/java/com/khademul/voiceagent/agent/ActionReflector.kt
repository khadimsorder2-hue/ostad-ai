package com.khademul.voiceagent.agent

/**
 * Ostad v10.0 Action Reflector & Two-Level Error Escalation (inspired by Mobile-Agent-E).
 * Evaluates before-vs-after screen fingerprints after each UI action:
 *  - Level 1 (Operator): detects NO_EFFECT on single tap/scroll and suggests local retry/scroll.
 *  - Level 2 (Planner Escalation): after 2+ consecutive ineffective actions, raises an
 *    ESCALATE_TO_PLANNER flag forcing the AI brain to revise its high-level strategy.
 */
class ActionReflector {

    enum class Outcome {
        PROGRESSED,
        NO_EFFECT,
        DIALOG_BLOCKING,
        ESCALATE_TO_PLANNER
    }

    data class Reflection(
        val outcome: Outcome,
        val feedbackForBrain: String,
        val consecutiveNoEffect: Int
    )

    private var consecutiveNoEffect = 0

    fun reset() {
        consecutiveNoEffect = 0
    }

    fun reflect(
        actionName: String,
        beforePkg: String,
        beforeScreen: String,
        afterPkg: String,
        afterScreen: String
    ): Reflection {
        val uiMutating = actionName in setOf(
            "CLICK", "DOUBLE_CLICK", "LONG_PRESS", "TYPE", "KEYBOARD_TYPE",
            "CLICK_AND_TYPE", "PRESS_ENTER", "SCROLL_DOWN", "SCROLL_UP",
            "BACK", "HOME", "SWIPE_LEFT", "SWIPE_RIGHT", "OPEN_APP"
        )
        if (!uiMutating) {
            return Reflection(Outcome.PROGRESSED, "", consecutiveNoEffect)
        }

        if (afterScreen.contains("[DIALOG_DETECTED]")) {
            return Reflection(
                Outcome.DIALOG_BLOCKING,
                "REFLECTION: A system or app dialog appeared after $actionName. Handle or dismiss the dialog first.",
                consecutiveNoEffect
            )
        }

        val changed = (beforePkg != afterPkg) || (fingerprint(beforeScreen) != fingerprint(afterScreen))
        if (changed) {
            consecutiveNoEffect = 0
            return Reflection(Outcome.PROGRESSED, "", 0)
        }

        consecutiveNoEffect++
        return if (consecutiveNoEffect >= 2) {
            Reflection(
                Outcome.ESCALATE_TO_PLANNER,
                "ERROR_ESCALATION (Level 2): $consecutiveNoEffect consecutive UI actions ($actionName) had NO_EFFECT on screen. STOP repeating the same target—revise your high-level plan, scroll, use BACK, or choose a different tool.",
                consecutiveNoEffect
            )
        } else {
            Reflection(
                Outcome.NO_EFFECT,
                "REFLECTION (Level 1): Action $actionName produced NO_EFFECT (screen unchanged). Try a different element ID, coordinates, or scroll.",
                consecutiveNoEffect
            )
        }
    }

    private fun fingerprint(screen: String): Int {
        return screen.replace(Regex("\\s+"), " ").trim().take(1200).hashCode()
    }
}
