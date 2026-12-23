package com.khademul.voiceagent.assistant

import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService

/**
 * Ostad v10.0 VoiceInteractionSessionService.
 * Instantiates OstadVoiceInteractionSession whenever the user triggers the
 * Android system assistant gesture (long-press Home / corner swipe / Power button).
 */
class OstadVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        return OstadVoiceInteractionSession(this)
    }
}
