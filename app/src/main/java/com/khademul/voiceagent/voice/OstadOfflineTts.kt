package com.khademul.voiceagent.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import java.io.File
import java.util.concurrent.Executors

/**
 * Ostad v10.0 Bundled Offline TTS Engine (espeak-ng 1.52.0 core, GPLv3).
 * Hardened with ABI/UnsatisfiedLinkError crash protection so non-ARM32 devices
 * fall back cleanly without crashing, and dispatches callbacks on the main thread.
 */
class OstadOfflineTts private constructor(private val context: Context) {

    companion object {
        private const val ESPEAK_RATE = 1
        private const val ESPEAK_PITCH = 2

        @Volatile private var nativeLibLoaded = false
        @Volatile private var initialized = false
        @Volatile private var initFailed = false
        @Volatile private var sampleRate = 22050

        init {
            nativeLibLoaded = try {
                System.loadLibrary("ostad_espeak")
                true
            } catch (_: Throwable) {
                initFailed = true
                false
            }
        }

        @JvmStatic external fun nativeInit(dataPath: String): Int
        @JvmStatic external fun nativeSetVoiceByName(name: String): Int
        @JvmStatic external fun nativeSetParameter(type: Int, value: Int): Int
        @JvmStatic external fun nativeSynth(text: String): ShortArray?
        @JvmStatic external fun nativeStop()
        @JvmStatic external fun nativeTerminate()

        @Volatile private var inst: OstadOfflineTts? = null
        fun get(context: Context): OstadOfflineTts =
            inst ?: synchronized(this) { inst ?: OstadOfflineTts(context.applicationContext).also { inst = it } }

        fun isNativeSupported(): Boolean = nativeLibLoaded
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var playing: AudioTrack? = null
    @Volatile private var stopped = false

    fun ensureReady(onReady: (Boolean) -> Unit) {
        if (!nativeLibLoaded || initFailed) {
            mainHandler.post { onReady(false) }
            return
        }
        executor.execute {
            if (initialized) { mainHandler.post { onReady(true) }; return@execute }
            if (initFailed) { mainHandler.post { onReady(false) }; return@execute }
            val ok = try {
                val dir = File(context.filesDir, "espeak-ng-data")
                extractDataIfNeeded(dir)
                val rate = nativeInit(dir.absolutePath)
                if (rate > 0) { sampleRate = rate; initialized = true } else initFailed = true
                rate > 0
            } catch (_: Throwable) {
                initFailed = true
                false
            }
            mainHandler.post { onReady(ok) }
        }
    }

    fun isProbablyReady(): Boolean = nativeLibLoaded && initialized

    private fun extractDataIfNeeded(dir: File) {
        val marker = File(context.filesDir, ".espeak-data-v85")
        if (dir.isDirectory && dir.list()?.isNotEmpty() == true && marker.exists()) return
        dir.deleteRecursively()
        dir.mkdirs()
        copyAssetDir("espeak-ng-data", dir)
        marker.createNewFile()
    }

    private fun copyAssetDir(assetPath: String, target: File) {
        val am = context.assets
        for (name in am.list(assetPath).orEmpty()) {
            val child = File(target, name)
            val sub = "$assetPath/$name"
            if (am.list(sub).orEmpty().isNotEmpty()) { child.mkdirs(); copyAssetDir(sub, child) }
            else am.open(sub).use { inp -> child.outputStream().use { inp.copyTo(it) } }
        }
    }

    fun speak(text: String, langTag: String, rateWpm: Int = 160, pitch: Int = 52, onDone: (() -> Unit)? = null) {
        val clean = text.trim()
        if (clean.isEmpty() || !nativeLibLoaded) {
            mainHandler.post { onDone?.invoke() }
            return
        }
        stopped = false
        ensureReady { ok ->
            if (!ok || stopped) {
                onDone?.invoke()
                return@ensureReady
            }
            executor.execute {
                if (stopped) { mainHandler.post { onDone?.invoke() }; return@execute }
                try {
                    nativeSetVoiceByName(if (langTag.startsWith("bn")) "bn" else "en-US")
                    nativeSetParameter(ESPEAK_RATE, rateWpm.coerceIn(100, 280))
                    nativeSetParameter(ESPEAK_PITCH, pitch.coerceIn(20, 90))
                    val pcm = nativeSynth(clean.take(1500))
                    if (pcm == null || pcm.isEmpty()) {
                        mainHandler.post { onDone?.invoke() }
                        return@execute
                    }
                    playPcm(pcm, onDone)
                } catch (_: Throwable) {
                    mainHandler.post { onDone?.invoke() }
                }
            }
        }
    }

    private fun playPcm(pcm: ShortArray, onDone: (() -> Unit)?) {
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
            mainHandler.post { onDone?.invoke() }
            return
        }
        track.setNotificationMarkerPosition(pcm.size)
        track.setPlaybackPositionUpdateListener(object : AudioTrack.OnPlaybackPositionUpdateListener {
            override fun onMarkerReached(t: AudioTrack?) {
                try { t?.release() } catch (_: Throwable) {}
                playing = null
                mainHandler.post { onDone?.invoke() }
            }
            override fun onPeriodicNotification(t: AudioTrack?) {}
        })
        track.play()
    }

    fun stop() {
        stopped = true
        if (nativeLibLoaded) {
            try { nativeStop() } catch (_: Throwable) {}
        }
        try { playing?.pause(); playing?.flush(); playing?.release() } catch (_: Throwable) {}
        playing = null
    }
}
