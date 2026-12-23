package com.khademul.voiceagent.agent

import com.khademul.voiceagent.model.UiNodeRef

/**
 * Ostad v10.0 Runtime Anomaly & Popup Guard (inspired by ANTRAP, EMNLP 2026).
 * Protects autonomous Android GUI execution against the top real-world mobile anomalies:
 *  1. Unexpected App-Jump / Context Disruption (e.g., accidental ad redirect or launcher bounce).
 *  2. Benign Blocking Popups (e.g., "Not now", "Skip", "Later", "পরে", "এড়িয়ে যান") — surfaces
 *     exact safe dismiss target_id hints while strictly excluding financial/destructive buttons.
 */
class RuntimeAnomalyGuard {

    private var lastKnownPkg: String = ""

    fun reset() {
        lastKnownPkg = ""
    }

    /**
     * Detects unexpected app switches that were NOT initiated by an app-switching action.
     */
    fun checkAppJump(lastAction: String, currentPkg: String): String {
        val cleanPkg = currentPkg.trim()
        if (cleanPkg.isEmpty()) return ""
        val intentionalSwitch = lastAction in setOf(
            "OPEN_APP", "OPEN_URL", "HOME", "RECENTS", "YOUTUBE_SEARCH",
            "PLAYSTORE_SEARCH", "WHATSAPP_SEND", "OPEN_SYSTEM_SETTINGS",
            "MAPS_NAVIGATE", "COMPOSE_EMAIL", "SHARE_TEXT", ""
        )
        val prev = lastKnownPkg
        lastKnownPkg = cleanPkg
        if (!intentionalSwitch && prev.isNotEmpty() && prev != cleanPkg) {
            return "ANOMALY_CONTEXT_DISRUPTION: Screen unexpectedly jumped from $prev to $cleanPkg after $lastAction (possible ad redirect or system interruption). Press BACK or reopen $prev if unintended."
        }
        return ""
    }

    companion object {
        private val SAFE_DISMISS_LABELS = setOf(
            "not now", "skip", "dismiss", "later", "no thanks", "close", "skip ad", "maybe later",
            "পরে", "এড়িয়ে যান", "বন্ধ করুন", "না ধন্যবাদ", "এখন না"
        )

        private val FORBIDDEN_KEYWORDS = listOf(
            "pay", "buy", "confirm", "send", "delete", "remove", "uninstall", "allow",
            "accept", "agree", "transfer", "পেমেন্ট", "পাঠান", "মুছুন", "অনুমোদন"
        )

        /**
         * Returns a safe popup dismiss hint if a known benign dismiss button is present.
         * Never suggests clicking financial, destructive, or permission-grant buttons.
         */
        fun findSafePopupDismissHint(refs: List<UiNodeRef>): String {
            for (r in refs) {
                if (!r.isClickable || r.isPassword) continue
                val label = r.displayLabel().trim().lowercase()
                if (label.isEmpty() || label.length > 24) continue
                if (FORBIDDEN_KEYWORDS.any { label.contains(it) }) continue
                if (SAFE_DISMISS_LABELS.any { label == it || label.startsWith("$it ") }) {
                    return "POPUP_DISMISS_HINT: Benign overlay dismiss button detected at target_id=${r.index} (\"${r.displayLabel().take(24)}\")."
                }
            }
            return ""
        }
    }
}
