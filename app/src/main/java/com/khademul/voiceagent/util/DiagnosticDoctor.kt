package com.khademul.voiceagent.util

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.khademul.voiceagent.service.AgentAccessibilityService
import com.khademul.voiceagent.service.AgentNotificationListener
import com.khademul.voiceagent.storage.LocalMemoryDb
import com.khademul.voiceagent.storage.SecurePrefs
import com.khademul.voiceagent.voice.OstadOfflineTts

/**
 * Ostad v10.0 Self-Diagnostic Doctor (Item 67).
 * Checks permissions, API keys, offline TTS/ABI, network, RAM/storage/thermal,
 * and execution analytics, providing actionable repair hints for every failure.
 */
object DiagnosticDoctor {
    fun runFullCheck(context: Context, banglaTtsReady: Boolean): String {
        val prefs = SecurePrefs(context)
        val db = LocalMemoryDb.getInstance(context)
        val mic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val acc = AgentAccessibilityService.instance != null
        val ov = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
        val notif = AgentNotificationListener.isConnected
        val dnd = (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).isNotificationPolicyAccessGranted
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val batIgnore = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || pm.isIgnoringBatteryOptimizations(context.packageName)
        val online = SystemControlHelper.isOnline(context)
        val keys = prefs.getApiKeysList().size
        val espeakOk = OstadOfflineTts.isNativeSupported()
        val ok = { b: Boolean -> if (b) "✓ OK" else "✗ Fix" }

        val fixes = buildList {
            if (!mic) add("• Microphone অনুমতি দিন (Permission Center → মাইক্রোফোন)")
            if (!acc) add("• Accessibility চালু করুন (স্ক্রিন অটোমেশনের জন্য)")
            if (!ov) add("• Overlay অনুমতি দিন (হ্যান্ডস-ফ্রি বাবলের জন্য)")
            if (keys == 0) add("• Keys ট্যাবে কমপক্ষে ১টি Gemini API Key যোগ করুন")
            if (!banglaTtsReady && !espeakOk) add("• Google বাংলা TTS ভয়েস প্যাক ইনস্টল করুন")
            if (!batIgnore) add("• Battery Optimization বন্ধ করুন (ব্যাকগ্রাউন্ড স্থায়িত্বের জন্য)")
        }

        return buildString {
            append("ওস্তাদ v10.0 ডক্টর রিপোর্ট:\n")
            append("• Microphone: ${ok(mic)}\n")
            append("• Accessibility: ${ok(acc)}\n")
            append("• Floating Overlay: ${ok(ov)}\n")
            append("• Notification Reader: ${ok(notif)}\n")
            append("• DND Access: ${ok(dnd)}\n")
            append("• Battery Ignore: ${ok(batIgnore)}\n")
            append("• Network: ${if (online) "✓ Online" else "⚠ Offline"}\n")
            append("• Gemini API Keys: $keys টি (আজ কল: ${prefs.getApiCallCountToday()}/${prefs.dailyRequestBudget})\n")
            append("• Offline বাংলা TTS: ${ok(banglaTtsReady)} (Bundled eSpeak: ${ok(espeakOk)})\n")
            append("• Analytics: ").append(db.getAnalyticsSummary()).append("\n")
            append("• ").append(ThermalStorageGuard.getHealthReport(context))
            if (fixes.isNotEmpty()) {
                append("\n\nসমাধানের ধাপ:\n").append(fixes.joinToString("\n"))
            }
        }
    }
}
