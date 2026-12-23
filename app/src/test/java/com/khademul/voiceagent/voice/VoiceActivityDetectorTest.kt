package com.khademul.voiceagent.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceActivityDetectorTest {

    @Test
    fun calibratesNoiseFloorDetectsSpeechAndSilenceEnd() {
        val vad = VoiceActivityDetector(speechDeltaDb = 2.5f, bargeInDeltaDb = 4.0f, silenceDurationMs = 1000L)
        // 6 ambient calibration samples at 1.0 dB
        repeat(6) { idx ->
            assertEquals(VoiceActivityDetector.Event.NONE, vad.onRmsSample(1.0f, 100L * idx, false))
        }
        assertFalse(vad.isUserSpeaking)

        // Speech spike above threshold
        assertEquals(VoiceActivityDetector.Event.SPEECH_START, vad.onRmsSample(5.0f, 1000L, false))
        assertTrue(vad.isUserSpeaking)

        // Short pause (500ms) should not end speech yet
        assertEquals(VoiceActivityDetector.Event.NONE, vad.onRmsSample(1.0f, 1500L, false))

        // Sustained silence (>= 1000ms) triggers END_OF_SPEECH
        assertEquals(VoiceActivityDetector.Event.END_OF_SPEECH, vad.onRmsSample(1.0f, 2100L, false))
        assertFalse(vad.isUserSpeaking)
    }

    @Test
    fun detectsBargeInWhileTtsIsPlaying() {
        val vad = VoiceActivityDetector(speechDeltaDb = 2.5f, bargeInDeltaDb = 4.0f)
        repeat(6) { idx -> vad.onRmsSample(1.0f, 100L * idx, false) }

        // Moderate sound during TTS is ignored (avoids TTS echo self-trigger)
        assertEquals(VoiceActivityDetector.Event.NONE, vad.onRmsSample(3.8f, 1000L, isTtsPlaying = true))

        // Strong user voice during TTS triggers BARGE_IN
        assertEquals(VoiceActivityDetector.Event.BARGE_IN, vad.onRmsSample(6.5f, 1200L, isTtsPlaying = true))
    }
}
