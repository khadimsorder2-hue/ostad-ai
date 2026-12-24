package com.khademul.voiceagent.util

import android.Manifest
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.khademul.voiceagent.receiver.ReminderReceiver
import com.khademul.voiceagent.storage.LocalMemoryDb

object SystemControlHelper {

    fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun runMacro(context: Context, name: String): String = when {
        name.contains("sleep") || name.contains("ঘুম") -> {
            setBrightness(context, 10); setVolume(context, "media", 0); setVolume(context, "ring", 0); setDnd(context, true); setTorch(context, false)
            "ঘুম মোড চালু হয়েছে।"
        }
        name.contains("work") || name.contains("কাজ") -> {
            setBrightness(context, 75); setVolume(context, "ring", 80); setVolume(context, "media", 40); setDnd(context, false)
            "ওয়ার্ক মোড চালু হয়েছে।"
        }
        name.contains("saver") || name.contains("পাওয়ার") || name.contains("পাওয়ার") -> {
            setBrightness(context, 15); setVolume(context, "media", 30); setTorch(context, false)
            "পাওয়ার সেভার মোড চালু হয়েছে।"
        }
        else -> "Unknown macro: $name"
    }

    fun dispatchMediaControl(context: Context, cmd: String): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val key = when (cmd.lowercase()) {
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous", "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        }
        return try {
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
            "Media: $cmd"
        } catch (e: Exception) { "Media failed: ${e.message}" }
    }

    fun scheduleReminder(context: Context, text: String, minutesFromNow: Int, repeatIntervalMs: Long = 0L): String {
        val mins = minutesFromNow.coerceAtLeast(1)
        val triggerAt = System.currentTimeMillis() + mins * 60_000L
        val db = LocalMemoryDb.getInstance(context)
        val reminderId = db.saveReminder(text, triggerAt, repeatIntervalMs)
        return scheduleReminderAt(context, reminderId, text, triggerAt)
    }

    fun scheduleReminderAt(context: Context, reminderId: Long, text: String, triggerAtMs: Long): String {
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val reqCode = (reminderId and 0x7FFF).toInt()
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            putExtra("REMINDER_TEXT", text)
            putExtra("REMINDER_ID", reminderId)
        }
        val pi = PendingIntent.getBroadcast(context, reqCode, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return try {
            val useExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (useExact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            val minsLeft = ((triggerAtMs - System.currentTimeMillis()) / 60_000L).coerceAtLeast(1)
            "$minsLeft মিনিট পর রিমাইন্ডার সেট হয়েছে: $text"
        } catch (e: Exception) { "Reminder error: ${e.message}" }
    }

    fun readClipboard(context: Context): String {
        val t = (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
        return if (t.isEmpty()) "Clipboard empty." else t.take(800)
    }

    fun writeClipboard(context: Context, text: String): String {
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Ostad", text))
        return "Copied to clipboard."
    }

    fun getSettingsInfoSummary(context: Context): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val mi = ActivityManager.MemoryInfo(); (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        val bright = try { "${(Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) * 100) / 255}%" } catch (_: Exception) { "?" }
        val mv = (am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100) / am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val rv = (am.getStreamVolume(AudioManager.STREAM_RING) * 100) / am.getStreamMaxVolume(AudioManager.STREAM_RING).coerceAtLeast(1)
        val dnd = nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        val bat = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return "Android ${Build.VERSION.RELEASE} (${Build.MODEL}) | Bat $bat% | Bright $bright | Media $mv% | Ring $rv% | DND=${if (dnd) "ON" else "OFF"} | RAM ${mi.availMem / 1048576}MB free"
    }

    fun setBrightness(context: Context, percent: Int): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(context)) return "WRITE_SETTINGS missing."
        val prevPct = try { (Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) * 100) / 255 } catch (_: Exception) { 50 }
        val c = percent.coerceIn(1, 100)
        return try {
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, (c * 255) / 100)
            UndoManager.recordUndo("Brightness $prevPct%") { setBrightness(context, prevPct) }
            "Brightness set to $c%."
        } catch (e: Exception) { "Brightness error: ${e.message}" }
    }

    fun setVolume(context: Context, streamName: String, percent: Int): String {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val s = when (streamName.lowercase()) { "ring", "ringer" -> AudioManager.STREAM_RING; "alarm" -> AudioManager.STREAM_ALARM; "notif", "notification" -> AudioManager.STREAM_NOTIFICATION; else -> AudioManager.STREAM_MUSIC }
        val max = am.getStreamMaxVolume(s).coerceAtLeast(1)
        val prevPct = (am.getStreamVolume(s) * 100) / max
        val c = percent.coerceIn(0, 100)
        return try {
            am.setStreamVolume(s, (max * c) / 100, AudioManager.FLAG_SHOW_UI)
            UndoManager.recordUndo("$streamName volume $prevPct%") { setVolume(context, streamName, prevPct) }
            "$streamName volume $c%."
        } catch (e: Exception) { "Volume error: ${e.message}" }
    }

    fun setDnd(context: Context, enabled: Boolean): String {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !nm.isNotificationPolicyAccessGranted) return "DND access missing."
        val prev = nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        return try {
            nm.setInterruptionFilter(if (enabled) NotificationManager.INTERRUPTION_FILTER_NONE else NotificationManager.INTERRUPTION_FILTER_ALL)
            UndoManager.recordUndo("DND ${if (prev) "ON" else "OFF"}") { setDnd(context, prev) }
            if (enabled) "DND ON." else "DND OFF."
        } catch (e: Exception) { "DND error: ${e.message}" }
    }

    /** v10.0 Fix: explicitly picks a camera with FLASH_INFO_AVAILABLE == true and records undo. */
    fun setTorch(context: Context, enabled: Boolean): String = try {
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull { cid ->
            try { cm.getCameraCharacteristics(cid).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } catch (_: Exception) { false }
        } ?: cm.cameraIdList.firstOrNull() ?: return "No flash."
        cm.setTorchMode(id, enabled)
        lastKnownTorchOn = enabled
        UndoManager.recordUndo("Torch ${if (!enabled) "ON" else "OFF"}") { setTorch(context, !enabled) }
        if (enabled) "Flashlight ON." else "Flashlight OFF."
    } catch (e: Exception) { "Torch error: ${e.message}" }

    // ── v10.4 রিয়েল-স্টেট getters: সেট-করা মান সত্যিই প্রয়োগ হয়েছে কিনা যাচাই ──
    @Volatile private var lastKnownTorchOn: Boolean? = null

    /** স্ক্রিন ব্রাইটনেসের বর্তমান শতাংশ (পড়া না গেলে null)। */
    fun currentBrightnessPercent(context: Context): Int? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.System.canWrite(context)) null
        else (Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS) * 100) / 255
    } catch (_: Exception) { null }

    /** প্রদত্ত স্ট্রিমের বর্তমান ভলিউম শতাংশ। */
    fun currentVolumePercent(context: Context, streamName: String): Int? = try {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val s = when (streamName.lowercase()) { "ring", "ringer" -> AudioManager.STREAM_RING; "alarm" -> AudioManager.STREAM_ALARM; "notif", "notification" -> AudioManager.STREAM_NOTIFICATION; else -> AudioManager.STREAM_MUSIC }
        (am.getStreamVolume(s) * 100) / am.getStreamMaxVolume(s).coerceAtLeast(1)
    } catch (_: Exception) { null }

    /** প্রসেসের জানা শেষ টর্চ-স্টেট (সিস্টেম সিঙ্ক্রোনাস রিড দেয় না বলে লাস্ট-সেট মান)। */
    fun lastKnownTorchState(): Boolean? = lastKnownTorchOn

    fun setAlarm(context: Context, hour: Int, minute: Int, label: String): String = try {
        context.startActivity(Intent(AlarmClock.ACTION_SET_ALARM).apply {
            putExtra(AlarmClock.EXTRA_HOUR, hour.coerceIn(0, 23)); putExtra(AlarmClock.EXTRA_MINUTES, minute.coerceIn(0, 59))
            putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "Alarm" }); putExtra(AlarmClock.EXTRA_SKIP_UI, true); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        "Alarm set %02d:%02d.".format(hour.coerceIn(0, 23), minute.coerceIn(0, 59))
    } catch (e: Exception) { "Alarm error: ${e.message}" }

    fun setTimer(context: Context, seconds: Int, label: String): String = try {
        context.startActivity(Intent(AlarmClock.ACTION_SET_TIMER).apply {
            putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceAtLeast(1)); putExtra(AlarmClock.EXTRA_MESSAGE, label.ifBlank { "Timer" })
            putExtra(AlarmClock.EXTRA_SKIP_UI, true); addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        })
        "Timer started for ${seconds}s."
    } catch (e: Exception) { "Timer error: ${e.message}" }

    fun answerCall(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) return "Permission missing."
        return try { @Suppress("DEPRECATION") (context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).acceptRingingCall(); "Call answered." } catch (e: Exception) { "Answer failed: ${e.message}" }
    }

    fun endCall(context: Context): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || ContextCompat.checkSelfPermission(context, Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) return "Permission missing."
        return try { @Suppress("DEPRECATION") if ((context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager).endCall()) "Call ended." else "No active call." } catch (e: Exception) { "End failed: ${e.message}" }
    }

    fun openSystemSettings(context: Context, panel: String): String = try {
        val key = panel.trim().lowercase()
        val action = when {
            key.contains("wifi") || key.contains("wi-fi") || key.contains("ওয়াইফাই") -> Settings.ACTION_WIFI_SETTINGS
            key.contains("bluetooth") || key.contains("ব্লুটুথ") -> Settings.ACTION_BLUETOOTH_SETTINGS
            key.contains("display") || key.contains("brightness") || key.contains("ডিসপ্লে") -> Settings.ACTION_DISPLAY_SETTINGS
            key.contains("sound") || key.contains("volume") || key.contains("সাউন্ড") -> Settings.ACTION_SOUND_SETTINGS
            key.contains("battery") || key.contains("ব্যাটারি") -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            key.contains("accessibility") || key.contains("অ্যাক্সেসিবিলিটি") -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            key.contains("location") || key.contains("gps") || key.contains("লোকেশন") -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            key.contains("data") || key.contains("mobile") || key.contains("sim") || key.contains("নেটওয়ার্ক") -> Settings.ACTION_DATA_ROAMING_SETTINGS
            key.contains("vpn") -> Settings.ACTION_VPN_SETTINGS
            key.contains("app") || key.contains("অ্যাপ") -> Settings.ACTION_APPLICATION_SETTINGS
            key.contains("language") || key.contains("ভাষা") -> Settings.ACTION_LOCALE_SETTINGS
            key.contains("notif") || key.contains("নোটিফিকেশন") -> Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS
            key.contains("security") || key.contains("lock") || key.contains("সিকিউরিটি") -> Settings.ACTION_SECURITY_SETTINGS
            key.contains("dev") -> Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        "Opened system settings ($key)"
    } catch (e: Exception) {
        "ERR: Could not open settings ($panel): ${e.message}"
    }

}
