package com.khademul.voiceagent.agent

/**
 * Ostad v10.0 Temporal UI Staleness & CANDID Action-Pruning Guard
 * (inspired by Nov 2026 arXiv papers on Temporal Dynamics of GUI Agents and
 * CANDID execution-control pruning for resource-constrained mobile agents).
 *
 * 1) Pre-Dispatch Staleness Check: compares a lightweight UI fingerprint taken at
 *    Perception time against a fresh fingerprint right before Dispatch time so a
 *    popup, ad, or loading transition during LLM latency never causes a mis-click.
 * 2) CANDID Action-Loop Pruner: tracks (screenFingerprint, actionSignature) pairs
 *    that produced zero UI state change and emits explicit escalation hints.
 */
class TemporalUiStalenessGuard {

    data class StalenessVerdict(
        val isStale: Boolean,
        val reason: String = ""
    )

    data class PruneVerdict(
        val shouldPrune: Boolean,
        val escalationHint: String = ""
    )

    private val failedActionCounts = HashMap<String, Int>()
    private var lastPreActionFingerprint: String = ""
    private var lastActionSignature: String = ""

    fun computeFingerprint(packageName: String, compactScreenText: String): String {
        val normalized = compactScreenText
            .replace(Regex("\\b\\d{1,2}:\\d{2}(?::\\d{2})?\\b"), "TIME") // ignore ticking clock
            .replace(Regex("\\b\\d{1,3}%"), "PCT") // ignore battery/progress jitter (no trailing \b: '%' is not a word char)
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(1600)
        return "${packageName.trim().lowercase()}#${normalized.hashCode()}"
    }

    fun checkPreDispatchStaleness(
        perceivedPackage: String,
        perceivedFingerprint: String,
        livePackage: String,
        liveFingerprint: String,
        actionName: String
    ): StalenessVerdict {
        // Only coordinate/node-targeting UI clicks are invalidated by mid-deliberation screen shifts
        val sensitiveToShift = actionName in setOf("CLICK_NODE", "LONG_PRESS_NODE", "TYPE_TEXT", "CLICK_BY_TEXT")
        if (!sensitiveToShift) return StalenessVerdict(false)

        if (perceivedPackage.isNotBlank() && livePackage.isNotBlank() && perceivedPackage != livePackage) {
            return StalenessVerdict(
                isStale = true,
                reason = "UI shifted from $perceivedPackage to $livePackage during LLM deliberation — re-observing before $actionName."
            )
        }
        if (perceivedFingerprint.isNotBlank() && liveFingerprint.isNotBlank() && perceivedFingerprint != liveFingerprint) {
            return StalenessVerdict(
                isStale = true,
                reason = "Screen content changed while thinking — aborted stale $actionName to prevent mis-click."
            )
        }
        return StalenessVerdict(false)
    }

    fun recordBeforeAction(fingerprint: String, actionSignature: String) {
        lastPreActionFingerprint = fingerprint
        lastActionSignature = actionSignature
    }

    fun recordAfterAction(postFingerprint: String): PruneVerdict {
        if (lastPreActionFingerprint.isBlank() || lastActionSignature.isBlank()) {
            return PruneVerdict(false)
        }
        if (postFingerprint == lastPreActionFingerprint) {
            val key = "$lastPreActionFingerprint|$lastActionSignature"
            val count = (failedActionCounts[key] ?: 0) + 1
            failedActionCounts[key] = count
            if (count >= 2) {
                return PruneVerdict(
                    shouldPrune = true,
                    escalationHint = "CANDID PRUNE: '$lastActionSignature' caused ZERO UI change ${count}x on this screen. Do NOT repeat it — escalate to SCROLL_DOWN, TAP_COORDS, EXEC_CAPABILITY, or BACK."
                )
            }
        }
        return PruneVerdict(false)
    }

    fun checkCandidatePruned(currentFingerprint: String, actionSignature: String): PruneVerdict {
        val key = "$currentFingerprint|$actionSignature"
        val count = failedActionCounts[key] ?: 0
        return if (count >= 2) {
            PruneVerdict(
                shouldPrune = true,
                escalationHint = "CANDID BLOCKED: '$actionSignature' already failed ${count}x with zero effect on this exact screen. Choose an alternative action."
            )
        } else {
            PruneVerdict(false)
        }
    }

    fun reset() {
        failedActionCounts.clear()
        lastPreActionFingerprint = ""
        lastActionSignature = ""
    }
}
