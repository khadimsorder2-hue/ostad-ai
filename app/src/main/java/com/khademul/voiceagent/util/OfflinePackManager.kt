package com.khademul.voiceagent.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.speech.tts.TextToSpeech
import java.util.Locale

/**
 * Checks whether offline Bangla/English TTS voice packs and Google Speech Services
 * are installed on the device. If missing, alerts the user and opens the official
 * Android/Google download UI without bundling heavy models inside this APK.
 */
object OfflinePackManager {
    private const val GOOGLE_TTS_PKG = "com.google.android.tts"
    private const val GOOGLE_SEARCH_PKG = "com.google.android.googlequicksearchbox"

    data class PackStatus(
        val banglaTtsReady: Boolean,
        val englishTtsReady: Boolean,
        val googleSpeechInstalled: Boolean,
        val summary: String,
        val bnVoiceName: String = "",
        val enVoiceName: String = ""
    )

    /** v8.4: picks the app's own best OFFLINE device voice for Bangla/English (highest quality, no network needed). */
    fun bestDeviceVoice(tts: TextToSpeech, langTag: String): android.speech.tts.Voice? {
        val prefix = if (langTag.startsWith("bn")) "bn" else "en"
        val candidates = try {
            tts.voices?.filter { v ->
                v.name.startsWith("$prefix-") && !v.isNetworkConnectionRequired
            }.orEmpty()
        } catch (_: Exception) { emptyList() }
        if (candidates.isEmpty()) return null
        fun qScore(q: Int): Float = when (q) {
            android.speech.tts.Voice.QUALITY_VERY_HIGH -> 4f
            android.speech.tts.Voice.QUALITY_HIGH -> 3f
            android.speech.tts.Voice.QUALITY_NORMAL -> 2f
            android.speech.tts.Voice.QUALITY_LOW -> 1f
            else -> 0f
        }
        return candidates.maxByOrNull { v ->
            qScore(v.quality) + if (prefix == "bn" && (v.locale.country == "BD" || v.name.contains("bd"))) 0.5f else 0f
        }
    }

    fun checkOfflinePacks(context: Context, onResult: (PackStatus) -> Unit) {
        val speechInstalled = isPackageInstalled(context, GOOGLE_TTS_PKG) ||
            isPackageInstalled(context, GOOGLE_SEARCH_PKG)
        var ttsRef: TextToSpeech? = null
        ttsRef = TextToSpeech(context.applicationContext) { status ->
            var bnReady = false
            var enReady = false
            var bnVoiceName = ""
            var enVoiceName = ""
            try {
                if (status == TextToSpeech.SUCCESS) {
                    val bnBd = ttsRef?.isLanguageAvailable(Locale("bn", "BD")) ?: TextToSpeech.LANG_MISSING_DATA
                    val bnIn = ttsRef?.isLanguageAvailable(Locale("bn", "IN")) ?: TextToSpeech.LANG_MISSING_DATA
                    val enUs = ttsRef?.isLanguageAvailable(Locale.US) ?: TextToSpeech.LANG_MISSING_DATA
                    bnReady = bnBd >= TextToSpeech.LANG_AVAILABLE || bnIn >= TextToSpeech.LANG_AVAILABLE
                    enReady = enUs >= TextToSpeech.LANG_AVAILABLE
                    // v8.4: report the app's own best offline voice per language
                    bnVoiceName = bnReady.let { bestDeviceVoice(ttsRef!!, "bn-BD")?.name.orEmpty() }
                    enVoiceName = enReady.let { bestDeviceVoice(ttsRef!!, "en-US")?.name.orEmpty() }
                }
            } catch (_: Exception) {
            } finally {
                try { ttsRef?.shutdown() } catch (_: Exception) {}
            }
            val missing = mutableListOf<String>()
            if (!bnReady) missing.add("বাংলা TTS ভয়েস প্যাক")
            if (!enReady) missing.add("ইংরেজি TTS প্যাক")
            if (!speechInstalled) missing.add("Google Speech Services")
            val voiceInfo = buildString {
                if (bnVoiceName.isNotBlank()) append("\n• বাংলা ভয়েস: $bnVoiceName")
                if (enVoiceName.isNotBlank()) append("\n• ইংরেজি ভয়েস: $enVoiceName")
            }
            val summary = if (missing.isEmpty()) {
                "সব অফলাইন ভয়েস প্যাক রেডি আছে (বাংলা + ইংরেজি)! অ্যাপ নিজেই সেরা অফলাইন ভয়েস বেছে নেবে।$voiceInfo"
            } else {
                "ডাউনলোড দরকার: " + missing.joinToString(", ") + voiceInfo
            }
            onResult(PackStatus(bnReady, enReady, speechInstalled, summary, bnVoiceName, enVoiceName))
        }
    }

    fun isPackageInstalled(context: Context, pkg: String): Boolean {
        return try {
            context.packageManager.getPackageInfo(pkg, PackageManager.GET_ACTIVITIES)
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Launches Android's official TTS voice data downloader (e.g. Google Voice Pack). */
    fun openTtsVoicePackDownloader(context: Context): Boolean {
        val intents = listOf(
            Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent("com.android.settings.TTS_SETTINGS").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
        for (i in intents) {
            try { context.startActivity(i); return true } catch (_: Exception) {}
        }
        return false
    }

    /** Opens Google Speech offline recognition settings or Play Store if missing. */
    fun openGoogleSpeechOfflineDownload(context: Context): Boolean {
        val intents = listOf(
            Intent("android.speech.action.VOICE_SEARCH_HANDS_FREE").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$GOOGLE_TTS_PKG")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$GOOGLE_TTS_PKG")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        for (i in intents) {
            try { context.startActivity(i); return true } catch (_: Exception) {}
        }
        return false
    }
}
