package com.khademul.voiceagent.util

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import com.khademul.voiceagent.storage.SecurePrefs

object HapticHelper {
    fun tick(context: Context) {
        if (!SecurePrefs(context).hapticEnabled) return
        try {
            val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(18L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION") v.vibrate(18L)
            }
        } catch (_: Exception) {}
    }

    fun confirm(context: Context) {
        if (!SecurePrefs(context).hapticEnabled) return
        try {
            val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 16, 40, 26), -1))
            } else {
                @Suppress("DEPRECATION") v.vibrate(35L)
            }
        } catch (_: Exception) {}
    }
}
