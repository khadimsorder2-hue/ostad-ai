package com.khademul.voiceagent.util

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Ostad v11.5 — OfflineNeuralTts: ডিভাইসেই চলা নিউরাল বাংলা ভয়েস (sherpa-onnx VITS)।
 *
 * কেন দরকার ছিল: আগে অফলাইনে eSpeak-ng ফলব্যাক চলত (রোবট গলার মতো)। ইউজার ASR মডেল
 * ডাউনলোড করেও ভাবত সেটাই TTS চালাবে — কিন্তু ASR মডেল শুধু শোনে, কথা বলে না। তাই
 * এখন একটি আলাদা নিউরাল বাংলা TTS মডেল (~114MB, একবার ডাউনলোড) ডিভাইসে নামালেই
 * ১০০% অফলাইনে প্রাকৃতিক বাংলা কণ্ঠে ওস্তাদ কথা বলবে।
 *
 * - মডেল: banglatts বাংলা VITS (male news-presenter), sherpa-onnx সামঞ্জস্যপূর্ণ,
 *   গ্রাফিম-টোকেন (tokens.txt) — কোনো lexicon/espeak-data লাগে না, 22050 Hz।
 * - ডাউনলোড: HuggingFace + hf-mirror ব্যাকআপ, .part রেজিউম, প্রগ্রেস কলব্যাক।
 * - সিন্থেসিস: generate() → FloatArray → PCM16 AudioTrack, বাক্য-ধারাবাহিক প্লে।
 * - টেক্সট নরমালাইজ: সংখ্যা→বাংলা শব্দ (কোটি/লক্ষ/হাজার), ফোন নম্বর→অঙ্কে অঙ্কে,
 *   ল্যাটিন-প্রধান অংশ unsupported রিপোর্ট (VoicePlayer সিস্টেম ভয়েসে ফেলবে)।
 */
object OfflineNeuralTts {

    const val MODEL_TAG = "bn-neural-vits-v1"
    private val BASE_URLS = listOf(
        "https://huggingface.co/demoqqq/banglatts-eleven-new/resolve/main",
        "https://hf-mirror.com/demoqqq/banglatts-eleven-new/resolve/main"
    )
    private const val MODEL_FILE = "model.onnx"
    private const val TOKENS_FILE = "tokens.txt"
    val REQUIRED_FILES = listOf(MODEL_FILE, TOKENS_FILE)
    /** UI-তে দেখানোর জন্য আনুমানিক সাইজ (model.onnx ≈ 109MB + tokens ≈ 1KB)। */
    const val MODEL_TOTAL_MB = 110

    private const val PREF_KEY = "neural_tts_meta"

    fun modelDir(context: Context): File = File(context.filesDir, "tts/$MODEL_TAG")

    fun isModelReady(context: Context): Boolean =
        REQUIRED_FILES.all { File(modelDir(context), it).let { f -> f.exists() && f.length() > 1024 } }

    fun downloadedBytes(context: Context): Long = REQUIRED_FILES.sumOf { f ->
        val full = File(modelDir(context), f)
        if (full.exists()) full.length() else File(modelDir(context), "$f.part").takeIf { it.exists() }?.length() ?: 0L
    }

    /** মডেল ডাউনলোড (রেজিউম + মিরর ফলব্যাক; OfflineAsrEngine.downloadModel এর মতোই)। */
    fun downloadModel(context: Context, onProgress: (fileName: String, percent: Int, totalPct: Int) -> Unit = { _, _, _ -> }): Boolean {
        val dir = modelDir(context).apply { mkdirs() }
        var ok = true
        for (name in REQUIRED_FILES) {
            val dest = File(dir, name)
            if (dest.exists() && dest.length() > 1024) { onProgress(name, 100, 100); continue }
            val part = File(dir, "$name.part")
            var done = false
            for (base in BASE_URLS) {
                if (done) break
                try {
                    val url = URL("$base/$name")
                    val conn = (url.openConnection() as HttpURLConnection).apply {
                        connectTimeout = 20000; readTimeout = 30000; instanceFollowRedirects = true
                    }
                    if (part.exists() && part.length() > 0) conn.setRequestProperty("Range", "bytes=${part.length()}-")
                    conn.connect()
                    val remaining = conn.contentLength
                    val total = if (remaining > 0) part.length() + remaining else -1L
                    FileOutputStream(part, part.exists() && part.length() > 0).use { out ->
                        conn.inputStream.use { input ->
                            val buf = ByteArray(64 * 1024)
                            var downloaded = part.length()
                            var lastPct = -1
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                downloaded += n
                                if (total > 0) {
                                    val pct = ((downloaded * 100L) / total).toInt().coerceIn(0, 100)
                                    if (pct != lastPct) { lastPct = pct; onProgress(name, pct, pct) }
                                }
                            }
                        }
                    }
                    if (dest.exists()) dest.delete()
                    if (!part.renameTo(dest) || dest.length() <= 1024) dest.delete()
                    else { done = true; onProgress(name, 100, 100) }
                } catch (_: Exception) { /* পরের মিরর চেষ্টা হবে */ }
            }
            if (!done) { ok = false; break }
        }
        try {
            context.getSharedPreferences("ostad_tts", Context.MODE_PRIVATE).edit()
                .putString(PREF_KEY, org.json.JSONObject().put("ready", ok).put("at", System.currentTimeMillis()).toString())
                .apply()
        } catch (_: Exception) {}
        return ok
    }

    // ───────────────────────── সিন্থেসাইজার ─────────────────────────

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val synthLock = Any()

    @Volatile private var ttsInstance: OfflineTts? = null
    @Volatile private var ttsFailed = false
    @Volatile private var stopped = false
    @Volatile private var playing: AudioTrack? = null

    /** নেটিভ ইঞ্জিন তৈরি — ভাঙা/নেই মডেল হলে null (ক্র্যাশ নেই)। */
    private fun obtainTts(context: Context): OfflineTts? {
        synchronized(synthLock) {
            ttsInstance?.let { return it }
            if (ttsFailed) return null
            if (!isModelReady(context)) return null
            return try {
                val dir = modelDir(context).absolutePath
                val tts = OfflineTts(
                    assetManager = null,
                    config = OfflineTtsConfig(
                        model = OfflineTtsModelConfig(
                            vits = OfflineTtsVitsModelConfig(
                                model = "$dir/$MODEL_FILE",
                                tokens = "$dir/$TOKENS_FILE",
                                noiseScale = 0.667f,
                                noiseScaleW = 0.8f,
                                lengthScale = 1.0f,
                            ),
                            numThreads = 2,
                            debug = false,
                            provider = "cpu",
                        ),
                        maxNumSentences = 1,
                    ),
                )
                ttsInstance = tts
                tts
            } catch (_: Throwable) {
                ttsFailed = true
                null
            }
        }
    }

    fun isProbablyReady(context: Context): Boolean = ttsInstance != null || (isModelReady(context) && !ttsFailed)

    /**
     * একবারে পুরো টেক্সট বলা — ব্লকিং সিন্থ + প্লেব্যাক, ফাংশন সাথে সাথে রিটার্ন করে।
     * onDone সবসময় মেইন থ্রেডে ডাকা হয়।
     * @return false = শুরুই হয়নি (মডেল/ইঞ্জিন নেই বা টেক্সট বাংলা-অযোগ্য) — এই ক্ষেত্রে
     *          onDone ডাকা হয় না, কলার নিজে ফলব্যাক চালাবে (ডাবল কলব্যাক নেই)।
     */
    fun speakBlocking(context: Context, text: String, speed: Float = 1.0f, onDone: (() -> Unit)? = null): Boolean {
        val normalized = normalizeForBnTts(text)
        if (normalized.isNullOrBlank()) return false
        val tts = obtainTts(context) ?: return false
        stopped = false
        executor.execute {
            try {
                // লম্বা টেক্সট বাক্যে ভাগ করে ধারাবাহিক সিন্থ — প্রথম সাউন্ড দ্রুত আসে
                val chunks = splitForSynth(normalized)
                for (chunk in chunks) {
                    if (stopped) break
                    val audio = try { tts.generate(text = chunk, sid = 0, speed = speed.coerceIn(0.7f, 1.6f)) } catch (_: Throwable) { null }
                    if (audio == null || audio.samples.isEmpty()) break
                    playPcm(audio.samples, audio.sampleRate)
                }
            } catch (_: Throwable) { /* ইঞ্জিন ব্যর্থ — onDone এ কলার পরের পালা চালাবে */ }
            mainHandler.post { onDone?.invoke() }
        }
        return true
    }

    /** বন্ধ করতে বললে চলমান সিন্থ ও অডিও দুটোই থামে। */
    fun stop() {
        stopped = true
        try { playing?.pause(); playing?.flush(); playing?.release() } catch (_: Throwable) {}
        playing = null
    }

    fun releaseEngine() {
        stop()
        executor.execute {
            try { ttsInstance?.release() } catch (_: Throwable) {}
            ttsInstance = null
            ttsFailed = false
        }
    }

    private fun playPcm(samples: FloatArray, sampleRate: Int) {
        // Float [-1,1] → PCM16
        val pcm = ShortArray(samples.size)
        for (i in samples.indices) {
            val v = samples[i].coerceIn(-1f, 1f)
            pcm[i] = (v * 32767f).toInt().toShort()
        }
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC)
            .setBufferSizeInBytes(maxOf(pcm.size * 2, 4096))
            .build()
        playing = track
        track.write(pcm, 0, pcm.size)
        if (stopped) {
            try { track.release() } catch (_: Throwable) {}
            playing = null
            return
        }
        val marker = java.util.concurrent.CountDownLatch(1)
        track.setNotificationMarkerPosition(pcm.size)
        track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(t: AudioTrack?) {
                try { t?.release() } catch (_: Throwable) {}
                if (playing === t) playing = null
                marker.countDown()
            }
            override fun onPeriodicNotification(t: AudioTrack?) {}
        })
        track.play()
        try { marker.await() } catch (_: InterruptedException) {}
    }

    // ───────────────────────── টেক্সট নরমালাইজেশন ─────────────────────────

    private val BN_DIGIT_WORDS = arrayOf("শূন্য", "এক", "দুই", "তিন", "চার", "পাঁচ", "ছয়", "সাত", "আট", "নয়")
    private val BN_TEENS = arrayOf("", "এগারো", "বারো", "তেরো", "চৌদ্দ", "পনেরো", "ষোলো", "সতেরো", "আঠারো", "উনিশ")
    private val BN_TENS = arrayOf("", "দশ", "বিশ", "ত্রিশ", "চল্লিশ", "পঞ্চাশ", "ষাট", "সত্তর", "আশি", "নব্বই")

    private fun tensToWords(n: Int): String = when {
        n == 10 -> "দশ"
        n in 11..19 -> BN_TEENS[n - 10]
        n in 20..99 -> BN_TENS[n / 10] + (if (n % 10 > 0) " " + BN_DIGIT_WORDS[n % 10] else "")
        else -> ""
    }

    private fun intToBnWords(n: Long): String = when {
        n == 0L -> "শূন্য"
        n < 100L -> tensToWords(n.toInt())
        n < 1000L -> twoPart(n / 100L, "শো", n % 1000L, "একশো")
        n < 100000L -> twoPart(n / 1000L, "হাজার", n % 1000L, "এক হাজার")
        n < 10000000L -> twoPart(n / 100000L, "লক্ষ", n % 100000L, "এক লক্ষ")
        else -> twoPart(n / 10000000L, "কোটি", n % 10000000L, "এক কোটি")
    }

    private fun twoPart(head: Long, unit: String, rest: Long, oneCase: String): String {
        val headPart = if (head == 1L) oneCase else intToBnWords(head) + " " + unit
        val restPart = if (rest > 0) " " + intToBnWords(rest) else ""
        return headPart + restPart
    }

    /**
     * বাংলা TTS-যোগ্য টেক্সট বানায়। null রিটার্ন = টেক্সট ল্যাটিন/অপরিচিত-প্রধান,
     * নিউরাল বাংলা ভয়েসে বলা যাবে না — কলার সিস্টেম/অন্য ইঞ্জিনে ফেলবে।
     */
    fun normalizeForBnTts(text: String): String? {
        var t = text.trim()
        if (t.isEmpty()) return ""
        val latinCount = t.count { it in 'a'..'z' || it in 'A'..'Z' }
        val bnCount = t.count { it in '\u0980'..'\u09FF' }
        val letters = latinCount + bnCount
        if (letters > 0 && latinCount * 100 / letters > 30) return null

        // সংখ্যা ক্রম: ফোন/আইডি (>=10 ডিজিট) → অঙ্কে অঙ্কে; বাকি → পূর্ণসংখ্যা শব্দ
        val sb = StringBuilder()
        var i = 0
        while (i < t.length) {
            val c = t[i]
            if (c.isDigit()) {
                var j = i
                while (j < t.length && t[j].isDigit()) j++
                val seq = t.substring(i, j)
                val phone = seq.length >= 10 || (seq.length >= 6 && t.getOrNull(i - 1) == '0')
                sb.append(digitsToBn(seq, phone)).append(' ')
                i = j
                continue
            }
            sb.append(c)
            i++
        }
        t = sb.toString()

        // টোকেন-সেটের বাইরের সব প্রতীক ফেলা (ইমোজি, ল্যাটিন অবশিষ্ট, অন্য স্ক্রিপ্ট)
        t = t.filter { ch ->
            ch in '\u0980'..'\u09FF' || ch.isWhitespace() ||
                ch in "।,.!?-—‘’\"'|:()%"
        }.replace(Regex("[ \\t\\u00A0]+"), " ").trim()
        return if (t.isBlank()) "" else t
    }

    private fun digitsToBn(seq: String, digitByDigit: Boolean): String = try {
        val value = seq.toLong()
        if (digitByDigit) seq.map { BN_DIGIT_WORDS[it - '0'] }.joinToString(" ")
        else intToBnWords(value)
    } catch (_: Exception) {
        seq.take(12).map { BN_DIGIT_WORDS.getOrNull(it - '0') ?: "" }.joinToString(" ")
    }

    /** সিন্থ বাক্য ভাগ (বাংলা দাঁড়ি/প্রশ্ন/বিস্ময়) — প্রতি বাক্য আলাদা সিন্থ, প্রথম সাউন্ড দ্রুত। */
    private fun splitForSynth(text: String, maxChars: Int = 260): List<String> {
        val raw = text.split(Regex("(?<=[।!?\\n])\\s+"))
        val out = mutableListOf<String>()
        val buf = StringBuilder()
        for (p in raw) {
            val part = p.trim()
            if (part.isEmpty()) continue
            if (buf.isNotEmpty() && buf.length + part.length + 1 > maxChars) { out.add(buf.toString().trim()); buf.clear() }
            if (buf.isNotEmpty()) buf.append(' ')
            buf.append(part)
        }
        if (buf.isNotEmpty()) out.add(buf.toString().trim())
        return if (out.isEmpty()) listOf(text) else out
    }

    fun humanSize(bytes: Long): String = OfflineAsrEngine.humanSize(bytes)
}