package com.khademul.voiceagent.voice

/**
 * Ostad v10.0 Voice Activity Detector (Phase 2, Item 15 & 16).
 * Tracks adaptive ambient noise floor from SpeechRecognizer RMS dB callbacks,
 * detects speech onset, sustained silence (end-of-speech), and high-energy
 * barge-in speech while TTS is playing.
 */
class VoiceActivityDetector(
    private val speechDeltaDb: Float = 2.8f,
    private val bargeInDeltaDb: Float = 4.2f,
    private val silenceDurationMs: Long = 1_400L
) {
    enum class Event {
        NONE,
        SPEECH_START,
        END_OF_SPEECH,
        BARGE_IN
    }

    private var noiseFloorDb: Float = 1.5f
    private var samplesSeen: Int = 0
    private var speaking: Boolean = false
    private var lastSpeechAtMs: Long = 0L

    val isUserSpeaking: Boolean get() = speaking
    val currentNoiseFloorDb: Float get() = noiseFloorDb

    fun reset() {
        noiseFloorDb = 1.5f
        samplesSeen = 0
        speaking = false
        lastSpeechAtMs = 0L
    }

    /**
     * Feeds an RMS dB sample from Android SpeechRecognizer.onRmsChanged().
     * @param rmsDb current microphone energy in dB
     * @param nowMs current timestamp in milliseconds
     * @param isTtsPlaying whether Ostad is currently speaking via TTS
     */
    fun onRmsSample(rmsDb: Float, nowMs: Long = System.currentTimeMillis(), isTtsPlaying: Boolean = false): Event {
        val clamped = rmsDb.coerceIn(-2f, 15f)
        if (samplesSeen < 6 && !speaking) {
            noiseFloorDb = if (samplesSeen == 0) clamped else (noiseFloorDb * 0.7f + clamped * 0.3f)
            samplesSeen++
            return Event.NONE
        }

        val threshold = noiseFloorDb + if (isTtsPlaying) bargeInDeltaDb else speechDeltaDb
        if (clamped >= threshold) {
            lastSpeechAtMs = nowMs
            if (isTtsPlaying) {
                speaking = true
                return Event.BARGE_IN
            }
            if (!speaking) {
                speaking = true
                return Event.SPEECH_START
            }
            return Event.NONE
        } else {
            // Slowly adapt ambient noise floor when user is quiet
            if (!speaking) {
                noiseFloorDb = (noiseFloorDb * 0.92f + clamped * 0.08f).coerceIn(-2f, 8f)
            } else if (lastSpeechAtMs > 0L && nowMs - lastSpeechAtMs >= silenceDurationMs) {
                speaking = false
                return Event.END_OF_SPEECH
            }
            return Event.NONE
        }
    }
}
