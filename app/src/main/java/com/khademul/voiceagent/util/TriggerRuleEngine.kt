package com.khademul.voiceagent.util

import android.content.Context
import com.khademul.voiceagent.storage.SecurePrefs
import com.khademul.voiceagent.voice.VoicePlayer

/**
 * Ostad v10.0 Event Trigger Engine (Phase 7, Item 62).
 * Fixes v9.1 TextToSpeech leak by routing spoken alerts through VoicePlayer.speakOneShot.
 */
object TriggerRuleEngine {
    fun onBatteryLow(context: Context) {
        val prefs = SecurePrefs(context)
        if (!prefs.autoBatterySaverRule) return
        SystemControlHelper.runMacro(context, "saver")
        try { VoicePlayer.speakOneShot(context, "ব্যাটারি কম! অটো পাওয়ার সেভার মোড চালু করেছি।") } catch (_: Exception) {}
    }

    fun onPowerConnected(context: Context) {
        val prefs = SecurePrefs(context)
        if (!prefs.chargerAlertRule) return
        try { VoicePlayer.speakOneShot(context, "চার্জার কানেক্ট হয়েছে।") } catch (_: Exception) {}
    }

    fun onPowerDisconnected(context: Context) {
        val prefs = SecurePrefs(context)
        if (!prefs.chargerAlertRule) return
        try { VoicePlayer.speakOneShot(context, "চার্জার খোলা হয়েছে।") } catch (_: Exception) {}
    }
}
