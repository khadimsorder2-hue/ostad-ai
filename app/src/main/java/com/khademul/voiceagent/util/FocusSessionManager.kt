package com.khademul.voiceagent.util

import android.content.Context

/**
 * Deep-Work Focus Session: enables DND + sets timer + announces session start.
 */
object FocusSessionManager {
    fun startFocus(context: Context, minutes: Int): String {
        val mins = minutes.coerceIn(5, 240)
        val dnd = SystemControlHelper.setDnd(context, true)
        val timer = SystemControlHelper.setTimer(context, mins * 60, "ওস্তাদ ফোকাস সেশন")
        return "ফোকাস মোড চালু ($mins মিনিট): $dnd | $timer"
    }
}
