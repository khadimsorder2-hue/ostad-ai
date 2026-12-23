package com.khademul.voiceagent.receiver

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.khademul.voiceagent.storage.LocalMemoryDb
import com.khademul.voiceagent.voice.VoicePlayer

/**
 * Ostad v10.0 Smart Reminder Receiver (Item 58).
 * Fixes TTS leak and marks fired reminders in SQLite.
 */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val message = intent.getStringExtra("REMINDER_TEXT")?.takeIf { it.isNotBlank() } ?: "রিমাইন্ডার!"
        val reminderId = intent.getLongExtra("REMINDER_ID", -1L)
        if (reminderId > 0) {
            runCatching { LocalMemoryDb.getInstance(context).markReminderFired(reminderId) }
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel("ostad_reminders", "Ostad Reminders", NotificationManager.IMPORTANCE_HIGH))
        }
        val notif = NotificationCompat.Builder(context, "ostad_reminders")
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("ওস্তাদ রিমাইন্ডার")
            .setContentText(message)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true).build()
        nm.notify((System.currentTimeMillis() and 0x7FFF).toInt(), notif)
        try {
            VoicePlayer.speakOneShot(context, "রিমাইন্ডার: $message")
        } catch (_: Exception) {}
    }
}
