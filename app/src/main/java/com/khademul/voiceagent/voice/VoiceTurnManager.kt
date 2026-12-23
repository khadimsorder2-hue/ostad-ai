package com.khademul.voiceagent.voice

/**
 * Ostad v10.0 Hands-Free Turn-Taking & Mid-Task Barge-In Classifier
 * (inspired by 2026 Voice AI Barge-In & Turn-Taking architecture).
 *
 * Distinguishes between:
 *  - STOP_TASK: immediate cancellation ("থামো", "stop", "cancel")
 *  - PAUSE_TASK: temporary hold ("অপেক্ষা করো", "দাঁড়াও", "pause")
 *  - RESUME_TASK: continue paused plan ("চালিয়ে যাও", "resume", "continue")
 *  - BACKCHANNEL_IGNORE: short acknowledgments ("হুম", "আচ্ছা", "ok", "yeah") that must NOT interrupt
 *  - STEER_TASK: substantive mid-task course correction injected live into the planner
 */
object VoiceTurnManager {

    enum class MidTaskIntent {
        STOP_TASK,
        PAUSE_TASK,
        RESUME_TASK,
        BACKCHANNEL_IGNORE,
        STEER_TASK
    }

    private val STOP_PATTERN = Regex(
        "(?i)^(?:ওস্তাদ\\s*|ostad\\s*)?(?:থামো|থাম|থামাও|বন্ধ করো|বাদ দাও|কাজ বন্ধ|stop|thamo|cancel|abort)[।.!]?$"
    )
    private val PAUSE_PATTERN = Regex(
        "(?i)^(?:ওস্তাদ\\s*|ostad\\s*)?(?:অপেক্ষা করো|একটু দাঁড়াও|দাঁড়াও|পজ করো|পজ|pause|wait|hold on|hold)[।.!]?$"
    )
    private val RESUME_PATTERN = Regex(
        "(?i)^(?:ওস্তাদ\\s*|ostad\\s*)?(?:চালিয়ে যাও|আবার চালাও|শুরু করো|রিজিউম|resume|continue|go ahead|proceed)[।.!]?$"
    )
    private val BACKCHANNEL_PATTERN = Regex(
        "(?i)^(?:হুম+|হুঁ+|হ্যাঁ|হাঁ|আচ্ছা|ঠিক আছে|ওকে|ভালো|ok|okay|yeah|yep|yes|uh\\s*huh|right|hmm+|mm+|got it)[।.!,]?$"
    )

    fun classifyDuringActiveTask(utterance: String, isPaused: Boolean = false): MidTaskIntent {
        val clean = utterance.trim()
        if (clean.isEmpty()) return MidTaskIntent.BACKCHANNEL_IGNORE
        if (STOP_PATTERN.matches(clean)) return MidTaskIntent.STOP_TASK
        if (PAUSE_PATTERN.matches(clean)) return MidTaskIntent.PAUSE_TASK
        if (RESUME_PATTERN.matches(clean)) return MidTaskIntent.RESUME_TASK
        if (BACKCHANNEL_PATTERN.matches(clean)) return MidTaskIntent.BACKCHANNEL_IGNORE
        if (isPaused && clean.length < 3) return MidTaskIntent.BACKCHANNEL_IGNORE
        return if (clean.length >= 4) MidTaskIntent.STEER_TASK else MidTaskIntent.BACKCHANNEL_IGNORE
    }
}
