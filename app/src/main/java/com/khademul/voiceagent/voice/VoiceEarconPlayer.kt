package com.khademul.voiceagent.voice

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator

/**
 * Ostad v10.0 Subtle Hands-Free Audio Earcons (Listen-Start, Heard-Confirm, Error).
 * Zero audio asset bloat; respects device ringer/silent mode so hands-free users know
 * Ostad's listening state without looking at the screen.
 */
object VoiceEarconPlayer {

    private fun canPlayCue(context: Context): Boolean {
        val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return false
        return am.ringerMode == AudioManager.RINGER_MODE_NORMAL
    }

    fun playListenStart(context: Context) {
        if (!canPlayCue(context)) return
        playTone(ToneGenerator.TONE_PROP_BEEP, 85, 42)
    }

    fun playHeardConfirm(context: Context) {
        if (!canPlayCue(context)) return
        playTone(ToneGenerator.TONE_PROP_ACK, 95, 45)
    }

    fun playErrorCue(context: Context) {
        if (!canPlayCue(context)) return
        playTone(ToneGenerator.TONE_PROP_NACK, 130, 40)
    }

    private fun playTone(tone: Int, durationMs: Int, volumePct: Int) {
        Thread {
            var tg: ToneGenerator? = null
            try {
                tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, volumePct)
                tg.startTone(tone, durationMs)
                Thread.sleep((durationMs + 40).toLong())
            } catch (_: Exception) {
            } finally {
                try { tg?.release() } catch (_: Exception) {}
            }
        }.start()
    }
}
