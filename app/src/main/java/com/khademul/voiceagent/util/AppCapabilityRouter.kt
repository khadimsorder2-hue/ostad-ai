package com.khademul.voiceagent.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.Settings

/**
 * Ostad v10.0 App Capability Router (inspired by Google Android AppFunctions /
 * Local MCP capability layer, July 2026: "Retrieve -> Match -> Execute").
 * Replaces fragile multi-tap UI navigation with deterministic 1-step Android
 * Intent / AppFunction capabilities whenever a structured capability matches.
 */
object AppCapabilityRouter {

    data class CapabilitySpec(
        val id: String,
        val description: String,
        val keywords: List<String>
    )

    private val registry: List<CapabilitySpec> = listOf(
        CapabilitySpec("youtube_search", "Search/play directly on YouTube (query)", listOf("youtube", "video", "song", "গান", "ভিডিও")),
        CapabilitySpec("whatsapp_chat", "Open WhatsApp chat directly with phone number & optional message (target=phone, query=message)", listOf("whatsapp", "হোয়াটসঅ্যাপ", "মেসেজ")),
        CapabilitySpec("maps_search", "Search a place or directions in Google Maps (query)", listOf("map", "location", "nearby", "ম্যাপ", "দোকান", "হাসপাতাল")),
        CapabilitySpec("playstore_search", "Search an app on Google Play Store (query)", listOf("play store", "install", "download app", "প্লে স্টোর", "ইনস্টল")),
        CapabilitySpec("set_alarm", "Set an alarm directly (target=HH:MM, query=label)", listOf("alarm", "অ্যালার্ম", "এলার্ম")),
        CapabilitySpec("set_timer", "Start a countdown timer directly (target=seconds, query=label)", listOf("timer", "countdown", "টাইমার")),
        CapabilitySpec("add_calendar_event", "Open prefilled calendar event composer (query=title)", listOf("calendar", "event", "meeting", "ক্যালেন্ডার", "মিটিং")),
        CapabilitySpec("settings_page", "Jump straight to an Android Settings screen (target=wifi|bluetooth|display|battery|sound|apps|accessibility|location)", listOf("settings", "wifi", "bluetooth", "battery", "display", "সেটিংস", "ব্লুটুথ", "ওয়াইফাই"))
    )

    fun matchCapabilitiesForPrompt(userCommand: String, maxItems: Int = 3): String {
        val lower = userCommand.trim().lowercase()
        val matched = registry.filter { cap ->
            cap.keywords.any { kw -> lower.contains(kw) }
        }.take(maxItems)
        if (matched.isEmpty()) return ""
        return matched.joinToString("\n") { "- ${it.id}: ${it.description}" }
    }

    fun execute(context: Context, capabilityId: String, target: String = "", query: String = ""): String {
        val id = capabilityId.trim().lowercase()
        return try {
            when (id) {
                "youtube_search" -> {
                    val q = query.ifBlank { target }.trim()
                    if (q.isBlank()) return "youtube_search requires query."
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(q)}")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    "Opened YouTube search for '$q'."
                }
                "whatsapp_chat" -> {
                    val digits = target.filter { it.isDigit() }
                    if (digits.length < 7) return "whatsapp_chat requires a valid phone number in target."
                    val normalized = if (digits.startsWith("0") && digits.length == 11) "88$digits" else digits
                    val uriStr = if (query.isNotBlank()) {
                        "https://wa.me/$normalized?text=${Uri.encode(query.trim())}"
                    } else {
                        "https://wa.me/$normalized"
                    }
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriStr)).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    "Opened WhatsApp chat for +$normalized (user confirmation required to tap Send)."
                }
                "maps_search" -> {
                    val q = query.ifBlank { target }.trim()
                    if (q.isBlank()) return "maps_search requires query."
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(q)}")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    "Opened Google Maps search for '$q'."
                }
                "playstore_search" -> {
                    val q = query.ifBlank { target }.trim()
                    if (q.isBlank()) return "playstore_search requires query."
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=${Uri.encode(q)}")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    "Opened Play Store search for '$q'."
                }
                "set_alarm" -> {
                    val parts = target.trim().split(":")
                    val hour = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 7
                    val minute = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
                    val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                        putExtra(AlarmClock.EXTRA_HOUR, hour)
                        putExtra(AlarmClock.EXTRA_MINUTES, minute)
                        if (query.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, query.trim())
                        putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    "Opened Alarm capability for %02d:%02d.".format(hour, minute)
                }
                "set_timer" -> {
                    val seconds = target.filter { it.isDigit() }.toIntOrNull()?.coerceIn(1, 86400) ?: 60
                    val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                        putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                        if (query.isNotBlank()) putExtra(AlarmClock.EXTRA_MESSAGE, query.trim())
                        putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    "Opened Timer capability for ${seconds}s."
                }
                "add_calendar_event" -> {
                    val title = query.ifBlank { target }.trim().ifBlank { "Ostad Event" }
                    val intent = Intent(Intent.ACTION_INSERT).apply {
                        data = CalendarContract.Events.CONTENT_URI
                        putExtra(CalendarContract.Events.TITLE, title)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                    "Opened Calendar event composer for '$title'."
                }
                "settings_page" -> {
                    val action = resolveSettingsAction(target.ifBlank { query })
                    val intent = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    context.startActivity(intent)
                    "Opened Android Settings ($action)."
                }
                else -> "Unknown capability '$capabilityId'. Available: ${registry.joinToString { it.id }}"
            }
        } catch (e: Exception) {
            "Capability '$id' failed: ${e.message}"
        }
    }

    internal fun resolveSettingsAction(page: String): String = when (page.trim().lowercase()) {
        "wifi", "wi-fi", "ওয়াইফাই" -> Settings.ACTION_WIFI_SETTINGS
        "bluetooth", "ব্লুটুথ" -> Settings.ACTION_BLUETOOTH_SETTINGS
        "display", "brightness", "স্ক্রিন" -> Settings.ACTION_DISPLAY_SETTINGS
        "battery", "ব্যাটারি" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
        "sound", "volume", "সাউন্ড" -> Settings.ACTION_SOUND_SETTINGS
        "apps", "application", "অ্যাপস" -> Settings.ACTION_APPLICATION_SETTINGS
        "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
        "location", "gps", "লোকেশন" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
        else -> Settings.ACTION_SETTINGS
    }
}
