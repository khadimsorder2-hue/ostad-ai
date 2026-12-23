package com.khademul.voiceagent.assistant

import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.provider.Settings
import android.service.voice.VoiceInteractionSession
import com.khademul.voiceagent.MainActivity
import com.khademul.voiceagent.service.HandsFreeBubbleService

/**
 * Ostad v10.0 VoiceInteractionSession.
 * Captures OS-level AssistStructure (full foreground view tree), AssistContent (web URI / JSON-LD),
 * and onHandleScreenshot (live Bitmap) the instant the user triggers the Default Assistant,
 * then hands off seamlessly to Hands-Free Bubble Mode (or MainActivity) so Ostad sees the
 * screen immediately and executes the spoken command step by step.
 */
class OstadVoiceInteractionSession(context: Context) : VoiceInteractionSession(context) {

    @Suppress("DEPRECATION")
    override fun onHandleAssist(
        data: Bundle?,
        structure: AssistStructure?,
        content: AssistContent?
    ) {
        super.onHandleAssist(data, structure, content)
        AssistantScreenContextStore.recordAssistData(structure, content)
    }

    override fun onHandleAssist(state: AssistState) {
        super.onHandleAssist(state)
        AssistantScreenContextStore.recordAssistData(state.assistStructure, state.assistContent)
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        super.onHandleScreenshot(screenshot)
        AssistantScreenContextStore.recordScreenshot(screenshot)
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val ctx = context
        if (Settings.canDrawOverlays(ctx)) {
            HandsFreeBubbleService.start(ctx)
        } else {
            val intent = Intent(ctx, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("ostad_start_voice", true)
            }
            try {
                startAssistantActivity(intent)
            } catch (_: Exception) {
                try { ctx.startActivity(intent) } catch (_: Exception) {}
            }
        }
        // Release the empty system session window immediately so Hands-Free overlay stays unobstructed
        hide()
    }
}
