package com.khademul.voiceagent.util

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Environment
import android.provider.CalendarContract
import android.provider.CallLog
import android.provider.Telephony
import androidx.core.content.ContextCompat

object DeviceInfoHelper {
    fun getBatteryPercent(context: Context): Int = (context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)

    fun readRecentSms(context: Context, limit: Int = 6): String {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) return "READ_SMS missing."
        val list = mutableListOf<String>()
        return try {
            context.contentResolver.query(Telephony.Sms.CONTENT_URI, arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY), null, null, "${Telephony.Sms.DATE} DESC")?.use {
                while (it.moveToNext() && list.size < limit) list.add("From ${it.getString(0)}: ${it.getString(1)?.replace("\n", " ")?.take(120)}")
            }
            if (list.isEmpty()) "No SMS." else list.joinToString(" | ")
        } catch (e: Exception) { "SMS error: ${e.message}" }
    }

    fun readRecentCalls(context: Context, limit: Int = 6): String {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) return "READ_CALL_LOG missing."
        val list = mutableListOf<String>()
        return try {
            context.contentResolver.query(CallLog.Calls.CONTENT_URI, arrayOf(CallLog.Calls.CACHED_NAME, CallLog.Calls.NUMBER, CallLog.Calls.TYPE), null, null, "${CallLog.Calls.DATE} DESC")?.use {
                while (it.moveToNext() && list.size < limit) {
                    val name = it.getString(0)?.takeIf { n -> n.isNotBlank() } ?: it.getString(1).orEmpty()
                    val t = when (it.getInt(2)) { CallLog.Calls.INCOMING_TYPE -> "IN"; CallLog.Calls.OUTGOING_TYPE -> "OUT"; CallLog.Calls.MISSED_TYPE -> "MISSED"; else -> "CALL" }
                    list.add("$t: $name")
                }
            }
            if (list.isEmpty()) "No call log." else list.joinToString(" | ")
        } catch (e: Exception) { "Call log error: ${e.message}" }
    }

    fun listRecentFiles(folderHint: String = "Download", limit: Int = 10): String = try {
        val dir = when (folderHint.lowercase()) {
            "documents", "docs" -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
            "dcim", "photos", "gallery", "camera" -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM)
            else -> Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        }
        val files = dir?.listFiles()?.sortedByDescending { it.lastModified() }?.take(limit)
        if (files.isNullOrEmpty()) "No files in $folderHint." else files.joinToString(", ") { it.name }
    } catch (e: Exception) { "File error: ${e.message}" }

    fun addCalendarEvent(context: Context, title: String, minutesFromNow: Int): String = try {
        val start = System.currentTimeMillis() + minutesFromNow.coerceAtLeast(1) * 60_000L
        context.startActivity(Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI; putExtra(CalendarContract.Events.TITLE, title.ifBlank { "Reminder" })
            putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start); putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + 30 * 60_000L)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }); "Opened calendar: $title"
    } catch (e: Exception) { "Calendar error: ${e.message}" }

    fun getBatteryStatus(context: Context): String {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        return "Battery: ${bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)}% (${if (bm.isCharging) "Charging" else "Not charging"})"
    }

    fun getLocationString(context: Context): String {
        val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!ok) return "Location permission missing."
        return try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val loc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER) ?: lm.getLastKnownLocation(LocationManager.GPS_PROVIDER) ?: return "Location unavailable."
            "Lat: %.5f, Lon: %.5f".format(loc.latitude, loc.longitude)
        } catch (e: Exception) { "Location error: ${e.message}" }
    }
}
