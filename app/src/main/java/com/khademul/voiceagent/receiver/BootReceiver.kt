package com.khademul.voiceagent.receiver

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.khademul.voiceagent.MainActivity
import com.khademul.voiceagent.service.OstadWakeWordService
import com.khademul.voiceagent.storage.LocalMemoryDb
import com.khademul.voiceagent.storage.SecurePrefs
import com.khademul.voiceagent.util.SystemControlHelper

/**
 * Ostad v10.0 Boot Receiver.
 * 1. Restores active pending reminders from LocalMemoryDb after device reboot.
 * 2. Respects Android 14+ microphone FGS boot restriction by posting a one-tap
 *    activation notification when direct FGS start is restricted.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        // 1. Reschedule persisted reminders that haven't fired yet
        runCatching {
            val now = System.currentTimeMillis()
            val active = LocalMemoryDb.getInstance(context).getActiveReminders()
            for (r in active) {
                val targetTime = if (r.triggerAtMs > now) r.triggerAtMs else now + 15_000L
                SystemControlHelper.scheduleReminderAt(context, r.id, r.text, targetTime)
            }
        }

        // 2. Wake word service restart (Android 14+ restricts mic FGS from BOOT_COMPLETED)
        if (SecurePrefs(context).wakeWordEnabled) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                postActivationNotification(context)
            } else {
                val started = OstadWakeWordService.start(context)
                if (!started) postActivationNotification(context)
            }
        }
    }

    private fun postActivationNotification(context: Context) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(NotificationChannel("ostad_boot", "Ostad Startup", NotificationManager.IMPORTANCE_LOW))
            }
            val pi = PendingIntent.getActivity(
                context, 901,
                Intent(context, MainActivity::class.java).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val n = NotificationCompat.Builder(context, "ostad_boot")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("ওস্তাদ প্রস্তুত")
                .setContentText("ভয়েস অ্যাসিস্ট্যান্ট চালু করতে ট্যাপ করুন")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(901, n)
        }
    }
}
