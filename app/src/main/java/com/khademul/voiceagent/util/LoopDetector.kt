package com.khademul.voiceagent.util

/**
 * Ostad v10.0 Self-Healing Loop Detector (Phase 7, Item 68).
 * Detects:
 * 1. Unchanged screens (no-progress UI loops)
 * 2. Repeated identical tool calls (infinite retry cycles)
 * 3. Alternating A->B->A->B screen oscillations
 */
class LoopDetector(private val maxHistory: Int = 6) {
    private val recentScreenHashes = ArrayDeque<Int>()
    private val recentToolFingerprints = ArrayDeque<String>()
    private var stuckScreenCount = 0
    private var repeatedToolCount = 0

    fun reset() {
        recentScreenHashes.clear()
        recentToolFingerprints.clear()
        stuckScreenCount = 0
        repeatedToolCount = 0
    }

    /**
     * Records the current screen snapshot and returns:
     * 0 = progressing normally,
     * 1 = stuck (suggest recovery: refresh/scroll/vision),
     * 2 = critical loop (abort safely).
     */
    fun recordScreen(screenText: String): Int {
        val h = screenText.trim().hashCode()
        if (recentScreenHashes.isNotEmpty() && recentScreenHashes.last() == h) {
            stuckScreenCount++
        } else {
            stuckScreenCount = 0
        }
        recentScreenHashes.addLast(h)
        while (recentScreenHashes.size > maxHistory) recentScreenHashes.removeFirst()

        // Detect A -> B -> A -> B oscillation
        val oscillating = recentScreenHashes.size >= 4 &&
            recentScreenHashes[recentScreenHashes.size - 1] == recentScreenHashes[recentScreenHashes.size - 3] &&
            recentScreenHashes[recentScreenHashes.size - 2] == recentScreenHashes[recentScreenHashes.size - 4] &&
            recentScreenHashes[recentScreenHashes.size - 1] != recentScreenHashes[recentScreenHashes.size - 2]

        return when {
            stuckScreenCount >= 3 || oscillating -> 2
            stuckScreenCount >= 1 -> 1
            else -> 0
        }
    }

    /**
     * Records a tool invocation fingerprint (toolName + normalized args).
     * Returns 0 = normal, 1 = warning (repeated twice), 2 = critical loop (3+ identical calls).
     */
    fun recordToolCall(toolName: String, argsSignature: String): Int {
        val fp = "${toolName.trim().uppercase()}|${argsSignature.trim().take(120)}"
        if (recentToolFingerprints.isNotEmpty() && recentToolFingerprints.last() == fp) {
            repeatedToolCount++
        } else {
            repeatedToolCount = 0
        }
        recentToolFingerprints.addLast(fp)
        while (recentToolFingerprints.size > maxHistory) recentToolFingerprints.removeFirst()

        return when {
            repeatedToolCount >= 2 -> 2
            repeatedToolCount >= 1 -> 1
            else -> 0
        }
    }
}
