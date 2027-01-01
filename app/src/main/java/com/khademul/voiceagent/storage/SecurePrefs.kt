package com.khademul.voiceagent.storage

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class SecurePrefs(context: Context) {
    private val prefs: SharedPreferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        migrateVoiceEngineDefaults()
    }

    /**
     * v11.5 migration: আগের ডিফল্ট অফলাইন ইঞ্জিন ছিল bundled eSpeak (রোবট গলা) — ইউজার
     * নিউরাল ভয়েস চায়। একবারই: eSpeak-ডিফল্ট সেটিংসগুলো নিউরাল/অটোতে সরিয়ে নেওয়া হয়
     * (ইউজার নিজে ডিলিবারেট eSpeak বেছে রেখেছে কি না আলাদা করার উপায় নেই, তাই সবাই
     * আপগ্রেড হয় — চাইলে Voice Pack স্ক্রিন থেকে আবার eSpeak সেট করা যাবে)।
     */
    private fun migrateVoiceEngineDefaults() {
        if (prefs.getBoolean("migrated_v115_neural", false)) return
        try {
            if (prefs.getString("v_eng", null) == VOICE_ENGINE_BUNDLED) {
                prefs.edit().putString("v_eng", VOICE_ENGINE_AUTO).apply()
            }
            if (prefs.getString("v_eng_offline", null) == VOICE_ENGINE_BUNDLED ||
                prefs.getString("v_eng_offline", null) == null) {
                prefs.edit().putString("v_eng_offline", VOICE_ENGINE_NEURAL).apply()
            }
            prefs.edit().putBoolean("migrated_v115_neural", true).apply()
        } catch (_: Exception) {}
    }

    companion object {
        private const val PREFS_NAME = "ostad_sky_v8_pro_prefs"
        private const val KEY_ALIAS = "OstadSkyKeystoreAesKeyV8"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"

        const val DEFAULT_MODEL = "gemini-3.8-flash"
        const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
        const val DEFAULT_LANG = "bn-BD"
        const val VOICE_ENGINE_GEMINI_LITE = "gemini-3.8-flash-lite-tts"
        const val VOICE_ENGINE_GEMINI_PRO = "gemini-3.8-flash-tts"
        const val VOICE_ENGINE_DEVICE = "device-tts"
        const val VOICE_ENGINE_BUNDLED = "bundled-offline-tts"
        /** v11.5 — ডিভাইসে নামানো নিউরাল বাংলা ভয়েস (sherpa-onnx VITS, ১০০% অফলাইন)।
         *  মডেল না থাকলে সিস্টেম বাংলা ভয়েস, সেটাও না থাকলে তবেই eSpeak ফলব্যাক। */
        const val VOICE_ENGINE_NEURAL = "neural-onnx-bn"
        /** Connectivity-aware mode: ইন্টারনেট থাকলে voiceEngineOnline, না থাকলে voiceEngineOffline। */
        const val VOICE_ENGINE_AUTO = "auto-connectivity"
        /** অফলাইন স্পিচ রিকগনিশন মোড (ডিভাইস-মডেল vs গুগল)। */
        const val ASR_MODE_AUTO = "auto"
        const val ASR_MODE_GOOGLE = "google"
        const val ASR_MODE_OFFLINE = "offline"
        const val PERSONA_CALM_GIRL = "girl_calm"
        const val PERSONA_CALM_BOY = "boy_calm"
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        kg.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build()
        )
        return kg.generateKey()
    }

    private fun encryptString(plain: String): String? = try {
        val c = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, getOrCreateKey()) }
        val iv = c.iv
        val enc = c.doFinal(plain.toByteArray(Charsets.UTF_8))
        val out = ByteArray(1 + iv.size + enc.size)
        out[0] = iv.size.toByte()
        System.arraycopy(iv, 0, out, 1, iv.size)
        System.arraycopy(enc, 0, out, 1 + iv.size, enc.size)
        Base64.encodeToString(out, Base64.NO_WRAP)
    } catch (_: Exception) { null }

    private fun decryptString(encoded: String?): String {
        if (encoded.isNullOrBlank()) return ""
        return try {
            val b = Base64.decode(encoded, Base64.NO_WRAP)
            val ivLen = b[0].toInt() and 0xFF
            val c = Cipher.getInstance(TRANSFORMATION)
            c.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, b.copyOfRange(1, 1 + ivLen)))
            String(c.doFinal(b.copyOfRange(1 + ivLen, b.size)), Charsets.UTF_8)
        } catch (_: Exception) { "" }
    }

    /** Encrypts multiple Gemini API keys (one per line or comma-separated) strictly on-device. */
    fun saveApiKeysRaw(rawKeys: String) {
        val cleaned = rawKeys.split("\n", ",").map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")
        if (cleaned.isEmpty()) { prefs.edit().remove("api_keys_enc").apply(); return }
        val enc = encryptString(cleaned)
        if (enc != null) prefs.edit().putString("api_keys_enc", enc).apply()
        else prefs.edit().remove("api_keys_enc").apply()
    }

    fun getApiKeysRaw(): String = decryptString(prefs.getString("api_keys_enc", null))

    fun getApiKeysList(): List<String> = getApiKeysRaw().split("\n", ",").map { it.trim() }.filter { it.isNotEmpty() }

    /** v10.0: Safe masked representation of stored API keys for UI display (Item 73). */
    fun getMaskedApiKeys(): List<String> = getApiKeysList().map { key ->
        if (key.length <= 8) "****" else "${key.take(4)}…${key.takeLast(4)}"
    }

    fun getPrimaryApiKey(): String = getApiKeysList().firstOrNull().orEmpty()

    fun incrementApiCallCount(): Int {
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val savedDay = prefs.getString("api_day", "")
        val count = if (savedDay == today) prefs.getInt("api_count", 0) + 1 else 1
        prefs.edit().putString("api_day", today).putInt("api_count", count).apply()
        return count
    }

    fun getApiCallCountToday(): Int {
        val today = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        return if (prefs.getString("api_day", "") == today) prefs.getInt("api_count", 0) else 0
    }

    fun isWithinDailyBudget(): Boolean {
        val budget = dailyRequestBudget
        return budget <= 0 || getApiCallCountToday() < budget
    }

    var model: String get() = prefs.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL; set(v) = prefs.edit().putString("model", v).apply()
    var fastModel: String get() = prefs.getString("fast_model", FALLBACK_MODEL) ?: FALLBACK_MODEL; set(v) = prefs.edit().putString("fast_model", v).apply()
    var language: String get() = prefs.getString("lang", DEFAULT_LANG) ?: DEFAULT_LANG; set(v) = prefs.edit().putString("lang", v).apply()
    var voiceEngine: String get() = prefs.getString("v_eng", VOICE_ENGINE_AUTO) ?: VOICE_ENGINE_AUTO; set(v) = prefs.edit().putString("v_eng", v).apply()
    /** ইন্টারনেট থাকলে যে ভয়েস ইঞ্জিন ব্যবহৃত হবে (ডিফল্ট: Gemini Lite হাই-কোয়ালিটি)। */
    var voiceEngineOnline: String get() = prefs.getString("v_eng_online", VOICE_ENGINE_GEMINI_LITE) ?: VOICE_ENGINE_GEMINI_LITE; set(v) = prefs.edit().putString("v_eng_online", v).apply()
    /** ইন্টারনেট না থাকলে যে ভয়েস প্যাক ব্যবহৃত হবে (ডিফল্ট: নিউরাল অফলাইন বাংলা ভয়েস)। */
    var voiceEngineOffline: String get() = prefs.getString("v_eng_offline", VOICE_ENGINE_NEURAL) ?: VOICE_ENGINE_NEURAL; set(v) = prefs.edit().putString("v_eng_offline", v).apply()
    var voicePersona: String get() = prefs.getString("v_per", PERSONA_CALM_GIRL) ?: PERSONA_CALM_GIRL; set(v) = prefs.edit().putString("v_per", v).apply()
    var sosContact: String get() = prefs.getString("sos_contact", "").orEmpty(); set(v) = prefs.edit().putString("sos_contact", v.trim()).apply()
    var customPersonality: String get() = prefs.getString("personality", "").orEmpty(); set(v) = prefs.edit().putString("personality", v.trim()).apply()
    var vipContactsRaw: String get() = prefs.getString("vip_contacts", "").orEmpty(); set(v) = prefs.edit().putString("vip_contacts", v.trim()).apply()
    var voiceMacrosRaw: String get() = prefs.getString("voice_macros", "").orEmpty(); set(v) = prefs.edit().putString("voice_macros", v.trim()).apply()
    var wakePhrase: String get() = prefs.getString("wake_phrase", "ওস্তাদ").orEmpty().ifBlank { "ওস্তাদ" }; set(v) = prefs.edit().putString("wake_phrase", v.trim()).apply()

    /** অফলাইন স্পিচ রিকগনিশন মোড: auto = ইন্টারনেট/গুগল না থাকলে ডিভাইস-মডেল, google = শুধু গুগল, offline = সবসময় ডিভাইস-মডেল। */
    var asrEngineMode: String get() = prefs.getString("asr_mode", ASR_MODE_AUTO) ?: ASR_MODE_AUTO; set(v) = prefs.edit().putString("asr_mode", v).apply()

    var screenVisionEnabled: Boolean get() = prefs.getBoolean("vision", true); set(v) = prefs.edit().putBoolean("vision", v).apply()
    var autoSpeakEnabled: Boolean get() = prefs.getBoolean("autospeak", true); set(v) = prefs.edit().putBoolean("autospeak", v).apply()
    var confirmBeforeSend: Boolean get() = prefs.getBoolean("confirm", true); set(v) = prefs.edit().putBoolean("confirm", v).apply()
    var wakeWordEnabled: Boolean get() = prefs.getBoolean("wake", false); set(v) = prefs.edit().putBoolean("wake", v).apply()
    var lockscreenWakeEnabled: Boolean get() = prefs.getBoolean("lockwake", true); set(v) = prefs.edit().putBoolean("lockwake", v).apply()
    var conversationMode: Boolean get() = prefs.getBoolean("conv_mode", true); set(v) = prefs.edit().putBoolean("conv_mode", v).apply()
    var floatingBubbleEnabled: Boolean get() = prefs.getBoolean("bubble", false); set(v) = prefs.edit().putBoolean("bubble", v).apply()
    var handsFreeBubbleEnabled: Boolean get() = prefs.getBoolean("hfbubble", false); set(v) = prefs.edit().putBoolean("hfbubble", v).apply()
    var preferredBnVoice: String get() = prefs.getString("voice_bn", "").orEmpty(); set(v) = prefs.edit().putString("voice_bn", v).apply()
    var preferredEnVoice: String get() = prefs.getString("voice_en", "").orEmpty(); set(v) = prefs.edit().putString("voice_en", v).apply()
    var callAnnouncerEnabled: Boolean get() = prefs.getBoolean("call_ann", false); set(v) = prefs.edit().putBoolean("call_ann", v).apply()
    var autoBatterySaverRule: Boolean get() = prefs.getBoolean("rule_bat_saver", true); set(v) = prefs.edit().putBoolean("rule_bat_saver", v).apply()
    var chargerAlertRule: Boolean get() = prefs.getBoolean("rule_charger_alert", true); set(v) = prefs.edit().putBoolean("rule_charger_alert", v).apply()
    var nightSleepRule: Boolean get() = prefs.getBoolean("rule_night_sleep", false); set(v) = prefs.edit().putBoolean("rule_night_sleep", v).apply()
    var oledBlackMode: Boolean get() = prefs.getBoolean("oled_mode", false); set(v) = prefs.edit().putBoolean("oled_mode", v).apply()
    var hapticEnabled: Boolean get() = prefs.getBoolean("haptic", true); set(v) = prefs.edit().putBoolean("haptic", v).apply()
    var dryRunPreviewEnabled: Boolean get() = prefs.getBoolean("dry_run", false); set(v) = prefs.edit().putBoolean("dry_run", v).apply()
    var quietHoursEnabled: Boolean get() = prefs.getBoolean("quiet_hours", false); set(v) = prefs.edit().putBoolean("quiet_hours", v).apply()
    var clipboardWatcherEnabled: Boolean get() = prefs.getBoolean("clip_watch", true); set(v) = prefs.edit().putBoolean("clip_watch", v).apply()
    var interpreterModeEnabled: Boolean get() = prefs.getBoolean("interp_mode", false); set(v) = prefs.edit().putBoolean("interp_mode", v).apply()
    var otpAutoCaptureEnabled: Boolean get() = prefs.getBoolean("otp_auto_capture", false); set(v) = prefs.edit().putBoolean("otp_auto_capture", v).apply()
    var reducedMotionEnabled: Boolean get() = prefs.getBoolean("reduced_motion", false); set(v) = prefs.edit().putBoolean("reduced_motion", v).apply()
    var memoryEnabled: Boolean get() = prefs.getBoolean("memory_enabled", true); set(v) = prefs.edit().putBoolean("memory_enabled", v).apply()
    var dailyRequestBudget: Int get() = prefs.getInt("daily_budget", 300); set(v) = prefs.edit().putInt("daily_budget", v.coerceIn(0, 5000)).apply()
    var bubbleX: Int get() = prefs.getInt("bubble_x", 24); set(v) = prefs.edit().putInt("bubble_x", v).apply()
    var bubbleY: Int get() = prefs.getInt("bubble_y", 300); set(v) = prefs.edit().putInt("bubble_y", v).apply()

    /** v10.0: Encrypted PIN storage (auto-migrates any legacy plaintext PIN). */
    var appPinCode: String
        get() {
            val enc = prefs.getString("app_pin_enc", null)
            if (!enc.isNullOrBlank()) return decryptString(enc)
            val legacy = prefs.getString("app_pin", "").orEmpty()
            if (legacy.isNotEmpty()) {
                // Seamless one-time migration to encrypted storage
                val migrated = encryptString(legacy)
                if (migrated != null) {
                    prefs.edit().putString("app_pin_enc", migrated).remove("app_pin").apply()
                }
            }
            return legacy
        }
        set(v) {
            val clean = v.trim()
            if (clean.isEmpty()) {
                prefs.edit().remove("app_pin_enc").remove("app_pin").apply()
            } else {
                val enc = encryptString(clean)
                if (enc != null) prefs.edit().putString("app_pin_enc", enc).remove("app_pin").apply()
            }
        }

    var iceEmergencyInfo: String get() = prefs.getString("ice_info", "").orEmpty(); set(v) = prefs.edit().putString("ice_info", v.trim()).apply()
    var readingSpeed: Float get() = prefs.getFloat("read_speed", 1.0f); set(v) = prefs.edit().putFloat("read_speed", v.coerceIn(0.6f, 2.0f)).apply()

    var voicePitch: Float get() = prefs.getFloat("voice_pitch", 1.0f); set(v) = prefs.edit().putFloat("voice_pitch", v.coerceIn(0.6f, 1.5f)).apply()
    var streamingTtsEnabled: Boolean get() = prefs.getBoolean("streaming_tts", true); set(v) = prefs.edit().putBoolean("streaming_tts", v).apply()
    var bargeInEnabled: Boolean get() = prefs.getBoolean("barge_in", true); set(v) = prefs.edit().putBoolean("barge_in", v).apply()
    var cursorStepSpeedPx: Int get() = prefs.getInt("cursor_step_px", 72); set(v) = prefs.edit().putInt("cursor_step_px", v.coerceIn(24, 200)).apply()

    /** Optional OpenAI-compatible secondary provider (OpenAI / OpenRouter / Groq) for multi-provider failover. */
    var secondaryApiBaseUrl: String get() = prefs.getString("sec_api_url", "").orEmpty(); set(v) = prefs.edit().putString("sec_api_url", v.trim()).apply()
    var secondaryModel: String get() = prefs.getString("sec_model", "gpt-4o-mini").orEmpty().ifBlank { "gpt-4o-mini" }; set(v) = prefs.edit().putString("sec_model", v.trim()).apply()
    var secondaryApiKey: String
        get() {
            val enc = prefs.getString("sec_api_key_enc", null) ?: return ""
            return decryptString(enc)
        }
        set(v) {
            val clean = v.trim()
            if (clean.isEmpty()) prefs.edit().remove("sec_api_key_enc").apply()
            else encryptString(clean)?.let { prefs.edit().putString("sec_api_key_enc", it).apply() }
        }

    var anonymousMode: Boolean
        get() = prefs.getBoolean("anonymous_mode", false)
        set(v) = prefs.edit().putBoolean("anonymous_mode", v).apply()
}