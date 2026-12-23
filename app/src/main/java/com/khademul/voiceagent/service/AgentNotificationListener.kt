package com.khademul.voiceagent.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import com.khademul.voiceagent.storage.SecurePrefs
import com.khademul.voiceagent.voice.VoicePlayer

/**
 * Ostad v10.0 Privacy-Aware Notification Listener (Item 57).
 * Fixes TTS leak (uses VoicePlayer.speakOneShot), masks OTPs in general summaries,
 * and gates automatic OTP clipboard copy behind opt-in otpAutoCaptureEnabled (default false).
 */
class AgentNotificationListener : NotificationListenerService() {
    data class NotifEntry(val id: Int, val pkg: String, val title: String, val text: String, val replyAction: Notification.Action?)

    companion object {
        @Volatile var isConnected: Boolean = false
            private set
        private val buffer = ArrayDeque<NotifEntry>()
        private var nextId = 1
        private val OTP_RE = Regex("(?<![0-9])([0-9]{4,8})(?![0-9])")
        private val OTP_CONTEXT = listOf("otp", "code", "verification", "verify", "one time", "pin",
            "কোড", "ওটিপি", "ভেরিফিকেশন", "পিন", "otp:", "code:")
        private val OTP_MASK_RE = Regex("(?i)((?:otp|code|pin|কোড|ওটিপি|পিন)[^\\d]{0,12})\\d{4,8}")
        @Volatile private var lastOtp = ""

        fun getRecentSummary(limit: Int = 8): String = synchronized(buffer) {
            if (buffer.isEmpty()) "No recent notifications."
            else buffer.take(limit).joinToString(" | ") { entry ->
                val safeText = OTP_MASK_RE.replace(entry.text) { "${it.groupValues[1]}[OTP]" }
                "[#${entry.id}] (${entry.pkg.substringAfterLast('.')}) ${entry.title}: $safeText"
            }
        }

        fun replyTo(context: Context, notifId: Int, replyText: String): String {
            val entry = synchronized(buffer) {
                if (notifId > 0) buffer.firstOrNull { it.id == notifId } else buffer.firstOrNull { it.replyAction != null }
            } ?: return "No replyable notification."
            val action = entry.replyAction ?: return "No direct reply action."
            val inputs = action.remoteInputs ?: return "No RemoteInput."
            return try {
                val intent = Intent(); val bundle = Bundle()
                for (ri in inputs) bundle.putCharSequence(ri.resultKey, replyText)
                RemoteInput.addResultsToIntent(inputs, intent, bundle)
                action.actionIntent.send(context, 0, intent)
                "Replied to ${entry.title}: $replyText"
            } catch (e: Exception) { "Reply failed: ${e.message}" }
        }
    }

    override fun onListenerConnected() { super.onListenerConnected(); isConnected = true }
    override fun onListenerDisconnected() { super.onListenerDisconnected(); isConnected = false }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.isOngoing || sbn.packageName == packageName) return
        val ex = sbn.notification.extras ?: return
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = ex.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (title.isEmpty() && text.isEmpty()) return

        val prefs = SecurePrefs(this)
        if (prefs.callAnnouncerEnabled && sbn.notification.category == Notification.CATEGORY_CALL && title.isNotBlank()) {
            try { VoicePlayer.speakOneShot(this, "কল আসছে $title এর") } catch (_: Exception) {}
        }

        val replyAct = sbn.notification.actions?.firstOrNull { it.remoteInputs?.isNotEmpty() == true }
        synchronized(buffer) {
            buffer.addFirst(NotifEntry(nextId++, sbn.packageName.orEmpty(), title.take(50), text.take(160), replyAct))
            while (buffer.size > 25) buffer.removeLast()
        }

        // v10.0 Privacy Fix: only auto-copy OTP when user explicitly opts in.
        if (prefs.otpAutoCaptureEnabled) {
            catchOtpIfAny(sbn.packageName.orEmpty(), title, text)
        }
        handleMissedCallIfVip(title, text)
    }

    private fun catchOtpIfAny(pkg: String, title: String, text: String) {
        val combined = "$title $text"
        val isSmsLike = pkg.contains("messaging") || pkg.contains("sms") || pkg.contains("telecom") || pkg.contains("phone") || pkg.contains("whatsapp") || pkg.contains("messenger")
        val hasContext = OTP_CONTEXT.any { combined.lowercase().contains(it) }
        if (!hasContext && !isSmsLike) return
        val otp = OTP_RE.find(combined)?.groupValues?.get(1) ?: return
        if (otp == lastOtp) return
        lastOtp = otp
        try {
            com.khademul.voiceagent.util.SystemControlHelper.writeClipboard(this, otp)
            AgentOrchestrator.broadcastSystemMessage("🔢 OTP ক্লিপবোর্ডে কপি করা হয়েছে (অপ্ট-ইন চালু আছে)।")
        } catch (_: Exception) {}
    }

    private fun handleMissedCallIfVip(title: String, text: String) {
        val combined = "$title $text".lowercase()
        if (!combined.contains("missed call") && !combined.contains("মিসড কল")) return
        val vips = SecurePrefs(this).vipContactsRaw.split(",", "\n").map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        if (vips.isNotEmpty() && vips.none { combined.contains(it) }) return
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(NotificationChannel("ostad_vip", "Ostad VIP Alerts", NotificationManager.IMPORTANCE_HIGH))
            }
            val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")).apply {
                putExtra("sms_body", "এখন একটু ব্যস্ত, পরে কল দিচ্ছি।")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val pi = PendingIntent.getActivity(this, 701, smsIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(this, "ostad_vip")
                .setSmallIcon(android.R.drawable.sym_call_missed)
                .setContentTitle("মিসড কল অ্যাকশন: $title")
                .setContentText("ওয়ান-ট্যাপে কুইক বাংলা SMS পাঠান")
                .addAction(android.R.drawable.ic_menu_send, "কুইক SMS", pi)
                .setAutoCancel(true).build()
            nm.notify(7701, n)
        } catch (_: Exception) {}
    }
}