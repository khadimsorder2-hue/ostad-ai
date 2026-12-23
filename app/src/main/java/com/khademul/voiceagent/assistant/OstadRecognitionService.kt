package com.khademul.voiceagent.assistant

import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 * Lightweight RecognitionService declaration required by Android's VoiceInteractionService
 * specification so OEMs list Ostad properly under Default Digital Assistant Apps.
 */
class OstadRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback?) {
        try {
            listener?.readyForSpeech(Bundle())
            listener?.error(SpeechRecognizer.ERROR_NO_MATCH)
        } catch (_: Exception) {}
    }

    override fun onCancel(listener: Callback?) {}

    override fun onStopListening(listener: Callback?) {
        try {
            listener?.endOfSpeech()
        } catch (_: Exception) {}
    }
}
