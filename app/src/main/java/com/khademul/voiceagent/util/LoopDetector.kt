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
    private var oscillationDetected = false
    private val recentErrorFingerprints = ArrayDeque<String>()
    private var errorStreakCount = 0

    /** v10.5: টানা কত ধাপ একই স্ক্রিন (1 = একবার রিপিট) — StuckPolicy-র ইনপুট। */
    val consecutiveSameScreens: Int get() = stuckScreenCount

    /** v10.5: A→B→A→B অসিলেশন শেষ recordScreen-এ ধরা পড়েছে কিনা। */
    val oscillating: Boolean get() = oscillationDetected

    /** v10.5: টানা কতবার হুবহু একই টুল-কল (0 = প্রথমবার)। */
    val toolRepeatStreak: Int get() = repeatedToolCount

    /** v10.5: একই টুল + একই normalized এরর টানা কতবার (mobile-use failure_streak.py)। */
    val errorStreak: Int get() = errorStreakCount

    fun reset() {
        recentScreenHashes.clear()
        recentToolFingerprints.clear()
        stuckScreenCount = 0
        repeatedToolCount = 0
        oscillationDetected = false
        recentErrorFingerprints.clear()
        errorStreakCount = 0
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
        oscillationDetected = recentScreenHashes.size >= 4 &&
            recentScreenHashes[recentScreenHashes.size - 1] == recentScreenHashes[recentScreenHashes.size - 3] &&
            recentScreenHashes[recentScreenHashes.size - 2] == recentScreenHashes[recentScreenHashes.size - 4] &&
            recentScreenHashes[recentScreenHashes.size - 1] != recentScreenHashes[recentScreenHashes.size - 2]

        return when {
            stuckScreenCount >= 3 || oscillationDetected -> 2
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

    /** v10.5: টুল-রিপিট স্টেট রিসেট (ask/redirect-এর পর নতুন পথ প্রমাণের সুযোগ)। */
    fun resetToolRepeat() {
        recentToolFingerprints.clear()
        repeatedToolCount = 0
    }

    /** v10.5: টুল সফল হলে error-streak ভাঙো। */
    fun clearErrorStreak() {
        errorStreakCount = 0
    }

    /**
     * v10.5: টুল-ব্যর্থতা রেকর্ড করে normalized streak ফেরত দেয়।
     * নরমালাইজেশন (mobile-use): lowercase + digits→'#' + whitespace collapse + 160 chars —
     * যাতে "ERR: Element 'Rafiq' not found (id=12)" আর "…(id=15)" একই এরর গণ্য হয়।
     * টুল বা এরর বদলালে streak 1-এ রিসেট হয়।
     */
    fun recordError(toolName: String, output: String): Int {
        val normalized = output.lowercase()
            .replace(Regex("\\d+"), "#")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(160)
        val fp = "${toolName.trim().uppercase()}|$normalized"
        errorStreakCount = if (recentErrorFingerprints.isNotEmpty() && recentErrorFingerprints.last() == fp) {
            errorStreakCount + 1
        } else {
            1
        }
        recentErrorFingerprints.addLast(fp)
        while (recentErrorFingerprints.size > maxHistory) recentErrorFingerprints.removeFirst()
        return errorStreakCount
    }
}
