package com.khademul.voiceagent.voice

import android.content.Context
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import com.khademul.voiceagent.storage.SecurePrefs
import com.khademul.voiceagent.util.OfflineNeuralTts
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.FileOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * Ostad v10.0 VoicePlayer (Phase 2, Items 16-18).
 * - Sentence-level streaming playback (splits Bangla & English punctuation cleanly)
 * - Configurable speaking speed (SecurePrefs.readingSpeed) and pitch (SecurePrefs.voicePitch)
 * - Instant barge-in interrupt() flushing the entire speech queue
 * - Safe pending-init queue + app-scoped SharedVoicePlayer singleton
 */
class VoicePlayer(private val context: Context) : TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false
    @Volatile private var deviceBnReady = false
    @Volatile private var deviceEnReady = false
    @Volatile var isSpeaking: Boolean = false
        private set

    private var pendingDeviceSpeak: (() -> Unit)? = null
    private var mediaPlayer: MediaPlayer? = null
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val utteranceSeq = AtomicLong(0L)
    private val audioFocus = VoiceAudioFocusManager(context)

    companion object {
        @Volatile private var shared: VoicePlayer? = null

        /** v11.5 — শেষ কোন ইঞ্জিন দিয়ে কথা বলা হলো (HUD ব্যাজে দেখানোর জন্য)। */
        @Volatile var lastEngineInfo: String = ""
            private set

        /** শেষ ইঞ্জিন রিপোর্ট সেট করা (internal)। */
        fun reportEngine(info: String) { lastEngineInfo = info }

        // v11.5 — গ্লোবাল ডুপ্লিকেট গার্ড: একই টেক্সট ৫ সেকেন্ডের মধ্যে আবার আসলে বাজবে না
        @Volatile private var lastGlobalSpeakText: String = ""
        @Volatile private var lastGlobalSpeakAtMs: Long = 0L

        /** Shared app-scoped VoicePlayer for Receivers & Listeners (zero TextToSpeech leaks). */
        fun speakOneShot(context: Context, text: String) {
            val appCtx = context.applicationContext
            val player = shared ?: synchronized(this) {
                shared ?: VoicePlayer(appCtx).also { shared = it }
            }
            val prefs = SecurePrefs(appCtx)
            player.speak(text, emptyList(), SecurePrefs.VOICE_ENGINE_DEVICE, prefs.voicePersona, prefs.language)
        }

        /**
         * Splits long responses into natural sentence chunks for low-latency streaming TTS
         * across Bengali (। ? !) and English (. ? ! \n) boundaries.
         */
        fun splitIntoSentences(text: String, maxChunkChars: Int = 220): List<String> {
            val normalized = text.replace(Regex("[ \\t]+"), " ").trim()
            if (normalized.isEmpty()) return emptyList()
            val rawParts = normalized.split(Regex("(?<=[।.!?\\n])\\s+"))
            val result = mutableListOf<String>()
            val buf = StringBuilder()
            for (part in rawParts) {
                val p = part.trim()
                if (p.isEmpty()) continue
                if (buf.isNotEmpty() && buf.length + p.length + 1 > maxChunkChars) {
                    result.add(buf.toString().trim())
                    buf.clear()
                }
                if (p.length > maxChunkChars) {
                    if (buf.isNotEmpty()) {
                        result.add(buf.toString().trim())
                        buf.clear()
                    }
                    var idx = 0
                    while (idx < p.length) {
                        val end = (idx + maxChunkChars).coerceAtMost(p.length)
                        result.add(p.substring(idx, end).trim())
                        idx = end
                    }
                } else {
                    if (buf.isNotEmpty()) buf.append(' ')
                    buf.append(p)
                }
            }
            if (buf.isNotEmpty()) result.add(buf.toString().trim())
            return result
        }
    }

    init {
        tts = TextToSpeech(context.applicationContext, this)
    }

    override fun onInit(status: Int) {
        ttsReady = (status == TextToSpeech.SUCCESS)
        if (ttsReady) {
            try {
                deviceBnReady = (tts?.isLanguageAvailable(Locale("bn", "BD")) ?: -1) >= TextToSpeech.LANG_AVAILABLE ||
                    (tts?.isLanguageAvailable(Locale("bn", "IN")) ?: -1) >= TextToSpeech.LANG_AVAILABLE
                deviceEnReady = (tts?.isLanguageAvailable(Locale.US) ?: -1) >= TextToSpeech.LANG_AVAILABLE
            } catch (_: Exception) {}
            val pending = pendingDeviceSpeak
            pendingDeviceSpeak = null
            if (pending != null) mainHandler.post(pending)
        }
    }

    fun speak(
        text: String, apiKeys: List<String>, voiceEngine: String, voicePersona: String, languageTag: String,
        onStatus: ((String) -> Unit)? = null,
        onDone: (() -> Unit)? = null
    ) {
        val preferBn = !languageTag.startsWith("en", ignoreCase = true)
        val clean = SpeechTextNormalizer.normalizeForSpeech(text, preferBn).ifBlank { text.trim() }
        if (clean.isEmpty()) { onDone?.invoke(); return }
        // v11.5 — গ্লোবাল ডুপ্লিকেট গার্ড (সব কলার সাইট একই টেক্সট ৫ সে এর মধ্যে আবার বললে স্কিপ)
        val now = System.currentTimeMillis()
        synchronized(this@VoicePlayer) {
            if (clean == lastGlobalSpeakText && now - lastGlobalSpeakAtMs < 5_000L) {
                onDone?.invoke(); return
            }
            lastGlobalSpeakText = clean
            lastGlobalSpeakAtMs = now
        }
        stop()
        isSpeaking = true
        audioFocus.requestSpeechFocus()
        VoiceEchoGuard.recordAgentUtterance(clean)

        val wrappedDone: () -> Unit = {
            isSpeaking = false
            audioFocus.abandonSpeechFocus()
            onDone?.invoke()
        }

        val engine = resolveVoiceEngine(voiceEngine)
        if (engine == SecurePrefs.VOICE_ENGINE_NEURAL) {
            speakNeuralSmart(clean, voicePersona, languageTag, onStatus, wrappedDone); return
        }
        if (engine == SecurePrefs.VOICE_ENGINE_BUNDLED) {
            speakBundledTts(clean, voicePersona, languageTag, onStatus, wrappedDone); return
        }
        if (engine == SecurePrefs.VOICE_ENGINE_DEVICE || apiKeys.isEmpty()) {
            speakDeviceWithFallback(clean, voicePersona, languageTag, onStatus, wrappedDone); return
        }
        val isBoy = (voicePersona == SecurePrefs.PERSONA_CALM_BOY)
        val prebuilt = if (isBoy) "Charon" else "Aoede"
        val style = if (isBoy) "calm, gentle, warm, polite Bengali male voice" else "calm, soothing, gentle, polite Bengali female voice"

        ioExecutor.execute {
            onStatus?.invoke("Generating calm ${if (isBoy) "boy" else "girl"} voice...")
            var wav: ByteArray? = null
            for (key in apiKeys) {
                if (!isSpeaking) return@execute
                wav = fetchGeminiTtsWav(key, engine, prebuilt, style, clean.take(600))
                if (wav != null && wav.isNotEmpty()) break
            }
            if (!isSpeaking) return@execute
            if (wav != null && wav.isNotEmpty()) mainHandler.post { playWav(wav, onStatus, wrappedDone) }
            else mainHandler.post { speakDeviceWithFallback(clean, voicePersona, languageTag, onStatus, wrappedDone) }
        }
    }

    /**
     * ভয়েস প্যাক রেজলুশন। AUTO মোডে (ডিফল্ট) ইন্টারনেট থাকলে SecurePrefs.voiceEngineOnline,
     * না থাকলে SecurePrefs.voiceEngineOffline (v11.5 ডিফল্ট: নিউরাল) — ইউজার অফলাইনে কোন প্যাক আর
     * অনলাইনে কোনটা থাকবে তা নিজে নির্ধারণ করতে পারেন। নেট ছাড়া Gemini ইঞ্জিন অসম্ভব,
     * তাই সেক্ষেত্রে নিউরাল অফলাইন ইঞ্জিনে নামানো হয় (মডেল না থাকলে ভেতরেই সিস্টেম→eSpeak ফলব্যাক)।
     */
    private fun resolveVoiceEngine(requested: String): String {
        if (requested != SecurePrefs.VOICE_ENGINE_AUTO) return requested
        val prefs = SecurePrefs(context)
        val online = isInternetAvailable()
        val picked = if (online) prefs.voiceEngineOnline else prefs.voiceEngineOffline
        val isCloud = picked == SecurePrefs.VOICE_ENGINE_GEMINI_LITE || picked == SecurePrefs.VOICE_ENGINE_GEMINI_PRO
        if (isCloud && !online) return SecurePrefs.VOICE_ENGINE_NEURAL
        return picked
    }

    private fun isInternetAvailable(): Boolean = try {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps != null && caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
    } catch (_: Exception) {
        true
    }

    /** Instant barge-in interruption while Ostad is speaking. */
    fun interrupt() {
        stop()
    }

    private fun speakDeviceWithFallback(text: String, persona: String, lang: String, onStatus: ((String) -> Unit)?, onDone: (() -> Unit)?) {
        if (!ttsReady) {
            pendingDeviceSpeak = { speakDeviceWithFallback(text, persona, lang, onStatus, onDone) }
            // v11.5 — ধৈর্য বাড়ানো হলো (1500ms → 4500ms): ধীর ডিভাইসে TTS init শেষ হওয়ার
            // আগেই eSpeak-এ ফেলে যাওয়া ছিল "রোবট গলা" অভিযোগের একটা বড় কারণ।
            mainHandler.postDelayed({
                if (!ttsReady && pendingDeviceSpeak != null) {
                    pendingDeviceSpeak = null
                    speakBundledTts(text, persona, lang, onStatus, onDone)
                }
            }, 4500)
            return
        }
        val langOk = if (lang.startsWith("bn")) deviceBnReady else deviceEnReady
        if (langOk) speakDeviceTts(text, persona, lang, onStatus, onDone)
        else if (OstadOfflineTts.isNativeSupported()) speakBundledTts(text, persona, lang, onStatus, onDone)
        else speakDeviceTts(text, persona, lang, onStatus, onDone)
    }

    /**
     * v11.5 — নিউরাল অফলাইন ভয়েস চেইন: ডিভাইস-মডেল (sherpa-onnx VITS বাংলা) → সিস্টেম ভয়েস
     * → তবেই eSpeak ফলব্যাক। ইউজারের প্রশ্নের উত্তর: ডাউনলোড করা ASR মডেল শুধু শোনে,
     * বলতে এই আলাদা TTS মডেল লাগে — সেটাই এখন প্রথম পছন্দ।
     */
    private fun speakNeuralSmart(text: String, persona: String, lang: String, onStatus: ((String) -> Unit)?, onDone: (() -> Unit)?) {
        if (OfflineNeuralTts.isModelReady(context)) {
            val prefs = SecurePrefs(context)
            val speed = prefs.readingSpeed
            onStatus?.invoke("Speaking (Neural Offline Voice)...")
            val ok = OfflineNeuralTts.speakBlocking(context, text, speed) {
                isSpeaking = false
                audioFocus.abandonSpeechFocus()
                onDone?.invoke()
            }
            if (ok) {
                reportEngine("নিউরাল অফলাইন ভয়েস (ডিভাইস-মডেল)")
                return
            }
            // false = টেক্সট ল্যাটিন-প্রধান / ইঞ্জিন ব্যর্থ — onDone প্রায় সাথে সাথেই ডাকা হবে,
            // সেই onDone এ না গিয়ে এখানে সরাসরি সিস্টেম ভয়েসে ফেলে দিই (বাংলা টেক্সটে)
            val mostlyLatin = text.count { it in 'a'..'z' || it in 'A'..'Z' } > text.count { it in '\u0980'..'\u09FF' }
            if (mostlyLatin) {
                reportEngine("নিউরাল (বাংলা মডেল) — ইংরেজি অংশ সিস্টেম ভয়েসে")
                speakDeviceWithFallback(text, persona, lang, onStatus, onDone)
                return
            }
        } else {
            reportEngine("নিউরাল মডেল নেই — সিস্টেম/eSpeak ফলব্যাক চলছে")
        }
        speakDeviceWithFallback(text, persona, lang, onStatus, onDone)
    }

    private fun speakBundledTts(text: String, persona: String, lang: String, onStatus: ((String) -> Unit)?, onDone: (() -> Unit)?) {
        onStatus?.invoke("Speaking (Offline Engine)...")
        reportEngine("ফলব্যাক eSpeak-ng (রোবট গলা) — সিস্টেমে বাংলা ভয়েস পাওয়া যায়নি")
        val prefs = SecurePrefs(context)
        val speed = prefs.readingSpeed
        val basePitch = if (persona == SecurePrefs.PERSONA_CALM_BOY) 40 else 52
        val pitch = (basePitch * prefs.voicePitch).toInt().coerceIn(20, 85)
        val baseRate = if (lang.startsWith("bn")) 150 else 165
        val rate = (baseRate * speed).toInt().coerceIn(100, 280)
        OstadOfflineTts.get(context).speak(text, lang, rate, pitch, onDone)
    }

    private fun fetchGeminiTtsWav(apiKey: String, model: String, voiceName: String, style: String, text: String): ByteArray? {
        var conn: HttpURLConnection? = null
        return try {
            val part = JSONObject().put("text", text).put("speech_metadata", JSONObject().put("style", style))
            val payload = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(part))))
                put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO"))
                    .put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voiceName)))))
            }
            conn = (URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent").openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"; connectTimeout = 15_000; readTimeout = 30_000; doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8"); setRequestProperty("x-goog-api-key", apiKey)
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()); it.flush() }
            if (conn.responseCode !in 200..299) return null
            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            val parts = JSONObject(body).getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
            for (i in 0 until parts.length()) {
                val b64 = parts.getJSONObject(i).optJSONObject("inlineData")?.optString("data", "").orEmpty()
                if (b64.isNotEmpty()) return Base64.decode(b64, Base64.DEFAULT)
            }
            null
        } catch (_: Exception) { null } finally { conn?.disconnect() }
    }

    private fun playWav(bytes: ByteArray, onStatus: ((String) -> Unit)?, onDone: (() -> Unit)?) {
        val f = File(context.cacheDir, "ostad_sky_reply.wav")
        try {
            FileOutputStream(f).use { it.write(bytes) }
            mediaPlayer = MediaPlayer().apply {
                setDataSource(f.absolutePath)
                setOnCompletionListener { it.release(); mediaPlayer = null; f.delete(); onStatus?.invoke("Status: Ready"); onDone?.invoke() }
                setOnErrorListener { mp, _, _ -> mp.release(); mediaPlayer = null; f.delete(); onDone?.invoke(); true }
                prepare(); start()
            }
            onStatus?.invoke("Playing Calm Voice...")
        } catch (_: Exception) { f.delete(); onDone?.invoke() }
    }

    private fun speakDeviceTts(text: String, persona: String, lang: String, onStatus: ((String) -> Unit)?, onDone: (() -> Unit)?) {
        if (!ttsReady) { onDone?.invoke(); return }
        reportEngine(if (lang.startsWith("bn")) "সিস্টেম বাংলা ভয়েস (ডিভাইস TTS)" else "সিস্টেম ইংরেজি ভয়েস (ডিভাইস TTS)")
        val isBn = lang.startsWith("bn")
        val locale = if (isBn) Locale("bn", "BD") else Locale.US
        val tts = this.tts ?: return
        tts.language = locale
        try {
            val best = com.khademul.voiceagent.util.OfflinePackManager.bestDeviceVoice(tts, lang)
            if (best != null) tts.voice = best
        } catch (_: Exception) {}

        val prefs = SecurePrefs(context)
        val speed = prefs.readingSpeed.coerceIn(0.6f, 2.0f)
        val basePitch = if (persona == SecurePrefs.PERSONA_CALM_BOY) 0.85f else 1.05f
        tts.setSpeechRate((0.90f * speed).coerceIn(0.55f, 2.0f))
        tts.setPitch((basePitch * prefs.voicePitch).coerceIn(0.6f, 1.6f))

        val chunks = if (prefs.streamingTtsEnabled && text.length > 140) {
            splitIntoSentences(text)
        } else {
            listOf(text)
        }
        val batchId = utteranceSeq.incrementAndGet()
        val finalUtteranceId = "ostad_${batchId}_${chunks.lastIndex}"

        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) {
                if (id == finalUtteranceId) mainHandler.post { onDone?.invoke() }
            }
            @Deprecated("Deprecated")
            override fun onError(id: String?) {
                if (id == finalUtteranceId) mainHandler.post { onDone?.invoke() }
            }
        })

        chunks.forEachIndexed { idx, chunk ->
            val mode = if (idx == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            tts.speak(chunk, mode, null, "ostad_${batchId}_$idx")
        }
        onStatus?.invoke("Speaking (Sentence-Streaming TTS)...")
    }

    fun stop() {
        isSpeaking = false
        pendingDeviceSpeak = null
        try { tts?.stop() } catch (_: Exception) {}
        try { mediaPlayer?.stop(); mediaPlayer?.release() } catch (_: Exception) {}
        mediaPlayer = null
        try { OstadOfflineTts.get(context).stop() } catch (_: Exception) {}
        try { com.khademul.voiceagent.util.OfflineNeuralTts.stop() } catch (_: Exception) {}
        audioFocus.abandonSpeechFocus()
    }

    fun release() {
        stop()
        try { tts?.shutdown() } catch (_: Exception) {}
        tts = null
        ioExecutor.shutdownNow()
    }
}