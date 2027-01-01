package com.khademul.voiceagent.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * OfflineAsrEngine — ডিভাইসেই চলা স্পিচ-টু-টেক্সট (Telegram-স্টাইল Whisper পরিবারের
 * মতো on-device মডেল, কিন্তু বাংলার জন্য streaming zipformer — লাইভ পার্শিয়াল দেখায়)।
 *
 * - sherpa-onnx (Apache-2.0) নেটিভ ইঞ্জিন — APK-তে বান্ডেল, ইন্টারনেট ছাড়াই চলে।
 * - বাংলা streaming zipformer মডেল (~৯০MB) একবার ডাউনলোড হয়, তারপর ১০০% অফলাইন।
 * - AudioRecord → 16kHz PCM → OnlineStream feed → endpoint detection → ফাইনাল টেক্সট।
 * - Google SpeechRecognizer না থাকলে/অফলাইনে ফলব্যাক হিসেবে HandsFreeBubbleService এটা ব্যবহার করে।
 */
object OfflineAsrEngine {

    const val MODEL_TAG = "bn-streaming-v1"
    // v11.4 — মুখ্য (HuggingFace) + ব্যাকআপ মিরর: একটা ব্লক হলে আরেকটা থেকে ডাউনলোড হবে
    private val BASE_URLS = listOf(
        "https://huggingface.co/csukuangfj2/sherpa-onnx-streaming-zipformer-bn-vosk-2026-02-09/resolve/main",
        "https://hf-mirror.com/csukuangfj2/sherpa-onnx-streaming-zipformer-bn-vosk-2026-02-09/resolve/main"
    )
    private const val ENCODER = "encoder.onnx"
    private const val DECODER = "decoder.onnx"
    private const val JOINER = "joiner.onnx"
    private const val TOKENS = "tokens.txt"
    val REQUIRED_FILES = listOf(ENCODER, DECODER, JOINER, TOKENS)
    /** v11.4 — পুরো প্যাকের আনুমানিক সাইজ (MB), UI-তে দেখানোর জন্য (encoder 87 + decoder 2 + joiner 1 ≈ 90MB)। */
    const val MODEL_TOTAL_MB = 90

    private const val PREF_KEY = "offline_asr_meta"

    fun modelDir(context: Context): File = File(context.filesDir, "asr/$MODEL_TAG")

    fun isModelReady(context: Context): Boolean =
        REQUIRED_FILES.all { File(modelDir(context), it).let { f -> f.exists() && f.length() > 1024 } }

    /** এখন পর্যন্ত ডাউনলোড সম্পন্ন বাইট (রেজিউমে-সচেতন)। */
    fun downloadedBytes(context: Context): Long = REQUIRED_FILES.sumOf { f ->
        val full = File(modelDir(context), f)
        if (full.exists()) full.length() else File(modelDir(context), "$f.part").takeIf { it.exists() }?.length() ?: 0L
    }

    /** মডেল ডাউনলোড (কানেকশন ভাঙলে পরে আবার চালালে .part ফাইল থেকে রেজিউম হয়; মিরর ফলব্যাকসহ)। */
    fun downloadModel(context: Context, onProgress: (fileName: String, percent: Int, totalPct: Int) -> Unit = { _, _, _ -> }): Boolean {
        val dir = modelDir(context).apply { mkdirs() }
        var ok = true
        for (name in REQUIRED_FILES) {
            val dest = File(dir, name)
            if (dest.exists() && dest.length() > 1024) { onProgress(name, 100, 100); continue }
            val part = File(dir, "$name.part")
            var done = false
            var lastErr: Exception? = null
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
                    if (!part.renameTo(dest) || dest.length() <= 1024) { dest.delete(); }
                    else { done = true; onProgress(name, 100, 100) }
                } catch (e: Exception) {
                    lastErr = e
                }
            }
            if (!done) { ok = false; break }
        }
        saveMeta(context, ok)
        return ok
    }

    private fun saveMeta(context: Context, ready: Boolean) {
        try {
            context.getSharedPreferences("ostad_asr", Context.MODE_PRIVATE).edit()
                .putString(PREF_KEY, JSONObject().put("ready", ready).put("at", System.currentTimeMillis()).toString())
                .apply()
        } catch (_: Exception) {}
    }

    /** নেটিভ রিকগনাইজার তৈরি — নেই/ভাঙা মডেল হলে null (ক্র্যাশ নেই)। */
    fun createRecognizer(context: Context, numThreads: Int = 2): OnlineRecognizer? {
        if (!isModelReady(context)) return null
        return try {
            val dir = modelDir(context).absolutePath
            OnlineRecognizer(
                assetManager = null,
                config = OnlineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                    modelConfig = OnlineModelConfig(
                        transducer = OnlineTransducerModelConfig(
                            encoder = "$dir/$ENCODER",
                            decoder = "$dir/$DECODER",
                            joiner = "$dir/$JOINER",
                        ),
                        tokens = "$dir/$TOKENS",
                        numThreads = numThreads,
                        provider = "cpu",
                    ),
                    endpointConfig = EndpointConfig(),
                    enableEndpoint = true,
                    decodingMethod = "greedy_search",
                ),
            )
        } catch (_: Throwable) { null }
    }

    /**
     * MicAsrLoop — মাইক থেকে ধারাবাহিক শোনা; পার্শিয়াল ও ফাইনাল ফেরে।
     * Google SpeechRecognizer-এর বিকল্প হিসেবে একদম অফলাইনে চলে।
     */
    class MicAsrLoop(
        private val context: Context,
        private val onPartial: (String) -> Unit = {},
        private val onFinal: (String) -> Unit = {},
        private val numThreads: Int = 2,
    ) {
        private val running = AtomicBoolean(false)
        private var recorder: AudioRecord? = null
        private var thread: Thread? = null
        private var recognizer: OnlineRecognizer? = null
        private var stream: OnlineStream? = null
        @Volatile var lastError: String? = null
            private set

        fun start(): Boolean {
            if (running.get()) return true
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
                lastError = "mic-permission"
                return false
            }
            val rec = OfflineAsrEngine.createRecognizer(context, numThreads)
            if (rec == null) { lastError = "model-missing"; return false }
            recognizer = rec
            stream = rec.createStream()
            val minBuf = AudioRecord.getMinBufferSize(16000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minBuf <= 0) { lastError = "audio-init"; return false }
            val audio = try {
                AudioRecord(
                    MediaRecorder.AudioSource.MIC, 16000,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuf, 16000) * 2,
                )
            } catch (_: Exception) { lastError = "audio-init"; return false }
            if (audio.state != AudioRecord.STATE_INITIALIZED) { audio.release(); lastError = "audio-init"; return false }
            recorder = audio
            running.set(true)
            try { audio.startRecording() } catch (_: Exception) { running.set(false); audio.release(); lastError = "audio-start"; return false }
            val buf = ShortArray(1600) // 100ms @ 16kHz
            thread = Thread {
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO)
                var lastPartial = ""
                while (running.get()) {
                    val n = try { audio.read(buf, 0, buf.size) } catch (_: Exception) { -1 }
                    if (n <= 0) continue
                    val rec2 = recognizer ?: break
                    val stm = stream ?: break
                    try {
                        val floats = FloatArray(n) { buf[it] / 32768f }
                        stm.acceptWaveform(floats, 16000)
                        while (rec2.isReady(stm)) rec2.decode(stm)
                        val text = rec2.getResult(stm).text.trim()
                        if (text.isNotBlank() && text != lastPartial) { lastPartial = text; onPartial(text) }
                        if (rec2.isEndpoint(stm)) {
                            if (text.isNotBlank()) onFinal(text)
                            lastPartial = ""
                            rec2.reset(stm)
                        }
                    } catch (t: Throwable) {
                        lastError = "decode:${t.message ?: "err"}"
                        break
                    }
                }
            }.apply { name = "ostad-offline-asr"; start() }
            return true
        }

        fun stop() {
            running.set(false)
            try { recorder?.stop() } catch (_: Exception) {}
            try { recorder?.release() } catch (_: Exception) {}
            recorder = null
            try { recognizer?.release() } catch (_: Exception) {}
            recognizer = null
            stream = null
        }

        val isRunning: Boolean get() = running.get()
    }

    /** অফলাইন মোডে ব্যবহারযোগ্য কি না (মডেল আছে + মাইক পারমিশন আছে)। */
    fun canUseOffline(context: Context): Boolean =
        isModelReady(context) &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun humanSize(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f GB", bytes / 1073741824.0)
        bytes >= 1024L * 1024 -> String.format(java.util.Locale.US, "%.0f MB", bytes / 1048576.0)
        bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
