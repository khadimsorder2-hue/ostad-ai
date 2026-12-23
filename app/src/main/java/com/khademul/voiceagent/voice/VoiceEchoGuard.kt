package com.khademul.voiceagent.voice

/**
 * Ostad v10.0 Self-Echo & Speakerphone Feedback Loop Guard.
 * Prevents the classic hands-free voice agent bug where the phone microphone picks up
 * the agent's own TTS speaker output and transcribes it as a new user command.
 */
object VoiceEchoGuard {

    private const val ECHO_WINDOW_MS = 4_500L
    private const val SIMILARITY_THRESHOLD = 0.65f

    @Volatile private var lastSpokenNormalized: String = ""
    @Volatile private var lastSpokenTokens: Set<String> = emptySet()
    @Volatile private var lastSpokenTimestampMs: Long = 0L

    fun recordAgentUtterance(text: String) {
        val norm = normalize(text)
        if (norm.length < 3) return
        lastSpokenNormalized = norm
        lastSpokenTokens = norm.split(' ').filter { it.length >= 2 }.toSet()
        lastSpokenTimestampMs = System.currentTimeMillis()
    }

    fun clear() {
        lastSpokenNormalized = ""
        lastSpokenTokens = emptySet()
        lastSpokenTimestampMs = 0L
    }

    /**
     * Returns true if [heardTranscript] is likely a speakerphone echo of Ostad's own recent reply.
     */
    fun isLikelySelfEcho(heardTranscript: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val prev = lastSpokenNormalized
        if (prev.isEmpty()) return false
        if (nowMs - lastSpokenTimestampMs > ECHO_WINDOW_MS) return false

        val heard = normalize(heardTranscript)
        if (heard.length < 4) return false

        // Direct substring echo (e.g., mic picked up the tail of Ostad's sentence)
        if (prev.contains(heard) && heard.length >= 8) return true

        val heardTokens = heard.split(' ').filter { it.length >= 2 }.toSet()
        if (heardTokens.isEmpty() || lastSpokenTokens.isEmpty()) return false

        val overlap = heardTokens.count { it in lastSpokenTokens }
        val ratio = overlap.toFloat() / heardTokens.size.toFloat()
        return ratio >= SIMILARITY_THRESHOLD
    }

    private fun normalize(raw: String): String {
        return raw.lowercase()
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }
}
