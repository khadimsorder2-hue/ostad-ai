package com.khademul.voiceagent.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.khademul.voiceagent.MainActivity
import com.khademul.voiceagent.agent.ExecutionOrigin
import com.khademul.voiceagent.storage.SecurePrefs
import com.khademul.voiceagent.util.OfflineAsrEngine
import com.khademul.voiceagent.voice.VoicePlayer

/**
 * Ostad v10.0 Wake Word Service (Phase 2, Item 12).
 * Fixes Android 14+ RECORD_AUDIO FGS crash, fixes case-insensitive trailing command
 * extraction, adds configurable wake phrase, exponential backoff, and Stop action.
 */
class OstadWakeWordService : Service() {
    private var recognizer: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var isListeningCommand = false
    private var isDestroyed = false
    private var consecutiveErrors = 0
    private var voicePlayer: VoicePlayer? = null
    // v11.4 — ১০০% অফলাইন ওয়েক-ওয়ার্ড (ডিভাইস-মডেল) লুপ
    private var offlineWake: com.khademul.voiceagent.util.OfflineAsrEngine.MicAsrLoop? = null
    @Volatile private var offlineCommandWindowUntil: Long = 0L

    companion object {
        private const val CHANNEL_ID = "ostad_wake_channel"
        private const val ACTION_STOP = "com.khademul.voiceagent.WAKE_STOP"
        private val DEFAULT_WAKE_TOKENS = listOf("ওস্তাদ", "ওসতাদ", "ওস্তাত", "ostad", "ustad", "ostar")

        @Volatile var isRunning = false
            private set

        fun start(context: Context): Boolean {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                return false
            }
            val i = Intent(context, OstadWakeWordService::class.java)
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(i)
                else context.startService(i)
                true
            } catch (_: Exception) {
                false
            }
        }

        fun stop(context: Context) = context.stopService(Intent(context, OstadWakeWordService::class.java))
    }

    override fun onCreate() {
        super.onCreate()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopSelf()
            return
        }
        isRunning = true
        voicePlayer = VoicePlayer(this)
        val phrase = SecurePrefs(this).wakePhrase
        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        try {
            ServiceCompat.startForeground(this, 401, buildNotification("Listening for \"$phrase\"…"), fgsType)
        } catch (_: Exception) {
            stopSelf()
            return
        }
        mainHandler.post { listenLoop(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            SecurePrefs(this).wakeWordEnabled = false
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isDestroyed = true
        isRunning = false
        mainHandler.removeCallbacksAndMessages(null)
        try { recognizer?.destroy() } catch (_: Exception) {}
        try { offlineWake?.stop() } catch (_: Exception) {}
        offlineWake = null
        voicePlayer?.release()
        super.onDestroy()
    }

    private fun wakeTokens(): List<String> {
        val custom = SecurePrefs(this).wakePhrase.trim().lowercase()
        return (listOf(custom) + DEFAULT_WAKE_TOKENS).filter { it.isNotBlank() }.distinct()
    }

    private fun listenLoop(commandMode: Boolean) {
        if (isDestroyed) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            stopSelf(); return
        }
        // v11.4 — মডেল থাকলে ওয়েক-ওয়ার্ডও ১০০% অফলাইনে চলে (শুধু google মোডে গুগল ব্যবহার হয়)
        val preferOffline = SecurePrefs(this).asrEngineMode != SecurePrefs.ASR_MODE_GOOGLE
        if (OfflineAsrEngine.canUseOffline(this) && preferOffline) {
            startOfflineWakeLoop()
            return
        }
        if (isDestroyed || !SpeechRecognizer.isRecognitionAvailable(this)) return
        isListeningCommand = commandMode
        try {
            recognizer?.destroy()
            recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) { consecutiveErrors = 0 }
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(rmsdB: Float) {}
                    override fun onBufferReceived(buffer: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onError(error: Int) {
                        if (isDestroyed) return
                        consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(5)
                        val delayMs = (900L * (1 shl (consecutiveErrors - 1))).coerceAtMost(8000L)
                        mainHandler.postDelayed({ listenLoop(false) }, delayMs)
                    }
                    override fun onResults(results: Bundle?) {
                        consecutiveErrors = 0
                        handleSpoken(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty())
                    }
                    override fun onPartialResults(partialResults: Bundle?) {}
                    override fun onEvent(eventType: Int, params: Bundle?) {}
                })
            }
            recognizer?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, SecurePrefs(this@OstadWakeWordService).language)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            })
        } catch (_: Exception) {
            if (!isDestroyed) mainHandler.postDelayed({ listenLoop(false) }, 1800)
        }
    }

    private fun handleSpoken(spoken: String) {
        if (isDestroyed) return
        val prefs = SecurePrefs(this)
        if (!isListeningCommand) {
            val lower = spoken.lowercase()
            val matched = wakeTokens().firstOrNull { lower.contains(it) }
            if (matched != null) {
                if (prefs.lockscreenWakeEnabled) wakeScreen()
                // Case-insensitive trailing extraction (fixes v9.1 bug!)
                val idx = lower.indexOf(matched)
                val trailing = if (idx >= 0) spoken.substring(idx + matched.length).trim().removePrefix(",").trim() else ""
                if (trailing.length > 2) {
                    AgentOrchestrator.start(this, trailing, origin = ExecutionOrigin.WAKE_WORD)
                    mainHandler.postDelayed({ listenLoop(false) }, 3000)
                } else {
                    voicePlayer?.speak(
                        if (prefs.language.startsWith("bn")) "জি, বলুন" else "Yes, listening",
                        prefs.getApiKeysList(), prefs.voiceEngine, prefs.voicePersona, prefs.language,
                        onDone = { if (!isDestroyed) mainHandler.postDelayed({ listenLoop(true) }, 300) }
                    )
                }
            } else {
                mainHandler.postDelayed({ listenLoop(false) }, 600)
            }
        } else {
            if (spoken.isNotBlank()) {
                AgentOrchestrator.start(this, spoken, origin = ExecutionOrigin.WAKE_WORD)
            }
            mainHandler.postDelayed({ listenLoop(false) }, 2500)
        }
    }

    /** v11.4 — ডিভাইস-মডেল দিয়ে চলা অফলাইন ওয়েক-ওয়ার্ড লুপ: ইন্টারনেট ছাড়াই "ওস্তাদ" শুনতে পারে। */
    private fun startOfflineWakeLoop() {
        try { recognizer?.destroy() } catch (_: Exception) {}
        recognizer = null
        val prefs = SecurePrefs(this)
        val loop = com.khademul.voiceagent.util.OfflineAsrEngine.MicAsrLoop(
            this,
            onFinal = { heard ->
                if (!isDestroyed && OfflineAsrEngine.isModelReady(this)) handleOfflineWake(heard)
            }
        )
        val ok = try { loop.start() } catch (_: Throwable) { false }
        if (ok) {
            offlineWake = loop
        } else {
            // অফলাইন ইঞ্জিন চালু হয়নি → গুগল লুপে ফলব্যাক
            mainHandler.postDelayed({ listenLoop(false) }, 1500)
        }
    }

    private fun handleOfflineWake(heardRaw: String) {
        if (isDestroyed) return
        val heard = heardRaw.trim()
        if (heard.isBlank() || com.khademul.voiceagent.voice.VoiceEchoGuard.isLikelySelfEcho(heard)) return
        val prefs = SecurePrefs(this)
        val lower = heard.lowercase()
        val matched = wakeTokens().firstOrNull { lower.contains(it) }
        if (matched != null) {
            val idx = lower.indexOf(matched)
            val trailing = if (idx >= 0) heard.substring(idx + matched.length).trim().removePrefix(",").trim() else ""
            if (trailing.length > 2) {
                AgentOrchestrator.start(this, trailing, origin = ExecutionOrigin.WAKE_WORD)
            } else {
                offlineCommandWindowUntil = System.currentTimeMillis() + 12_000L
                voicePlayer?.speak(
                    if (prefs.language.startsWith("bn")) "জি, বলুন" else "Yes, listening",
                    prefs.getApiKeysList(), prefs.voiceEngine, prefs.voicePersona, prefs.language
                )
            }
        } else if (System.currentTimeMillis() < offlineCommandWindowUntil && heard.length > 2) {
            AgentOrchestrator.start(this, heard, origin = ExecutionOrigin.WAKE_WORD)
            offlineCommandWindowUntil = 0L
        }
    }

    private fun wakeScreen() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            @Suppress("DEPRECATION")
            pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "OstadSky:Wake").acquire(4000L)
            startActivity(Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("WAKE_FROM_OSTAD", true)
            })
        } catch (_: Exception) {}
    }

    private fun buildNotification(text: String): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Ostad Wake Word", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val stopPi = PendingIntent.getService(
            this, 402, Intent(this, OstadWakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("ওস্তাদ চালু")
            .setContentText(text)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "বন্ধ করুন", stopPi)
            .setOngoing(true)
            .build()
    }
}
