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
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.Animation
import android.animation.ValueAnimator
import android.view.animation.DecelerateInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.khademul.voiceagent.MainActivity
import com.khademul.voiceagent.agent.AgentState
import com.khademul.voiceagent.agent.ExecutionOrigin
import com.khademul.voiceagent.client.GeminiClient
import com.khademul.voiceagent.storage.SecurePrefs
import com.khademul.voiceagent.util.DeviceAppMap
import com.khademul.voiceagent.util.HapticHelper
import com.khademul.voiceagent.util.OfflineAsrEngine
import com.khademul.voiceagent.util.OfflineNeuralTts
import com.khademul.voiceagent.util.SystemControlHelper
import com.khademul.voiceagent.voice.VoiceActivityDetector
import com.khademul.voiceagent.voice.VoiceEarconPlayer
import com.khademul.voiceagent.voice.VoiceEchoGuard
import com.khademul.voiceagent.voice.VoicePlayer
import com.khademul.voiceagent.voice.VoiceTurnManager

/**
 * Ostad v10.0 Hands-Free Agent Bubble:
 * Persistent floating orb with saved screen position, barge-in interrupt,
 * ExecutionOrigin.FLOATING_BUBBLE security routing, and voice/button confirmation.
 */
class HandsFreeBubbleService : Service(), AgentOrchestrator.Listener, HoloVoiceHud.BridgeListener {

    companion object {
        private const val CHANNEL_ID = "ostad_hands_free"
        private const val NOTIF_ID = 4545
        private val VOICE_STOP_PHRASE = Regex("(?i)(লুপ\\s*বন্ধ|শোনা\\s*বন্ধ|হ্যান্ডস\\s*ফ্রি\\s*বন্ধ|stop\\s*listening|stop\\s*the\\s*loop|ওস্তাদ\\s*থামো)")
        private val TASK_STOP = Regex("(?i)^(?:ওস্তাদ\\s*|ostad\\s*)?(?:থামো|থাম|থামাও|বন্ধ করো|stop|thamo|cancel)[।.!]?$")
        private val CONFIRM_YES = Regex("(?i)^(?:হ্যাঁ|হাঁ|জি|জ্বি|অনুমোদন|yes|confirm|ok|proceed|চালান)[।.!]?$")
        private val CONFIRM_NO = Regex("(?i)^(?:না|বাদ|বাতিল|no|cancel|stop)[।.!]?$")

        @Volatile
        var IS_RUNNING = false
            private set

        const val EXTRA_LIVE_TRANSLATE = "ostad_live_translate_mode"
        // v11.6 — নোটিফিকেশন রিকভারি অ্যাকশন: ওভারলে ব্লক হলেও ইউজার নোটিফিকেশন থেকে
        // বাবল ফেরত আনতে/শুনতে/থামাতে পারবে।
        const val ACTION_REATTACH_BUBBLE = "ostad_hf_reattach_bubble"
        const val ACTION_START_LISTEN = "ostad_hf_start_listen"
        const val ACTION_STOP_ALL = "ostad_hf_stop_all"

        fun start(context: Context, liveTranslateMode: Boolean = false) {
            val i = Intent(context, HandsFreeBubbleService::class.java).apply {
                putExtra(EXTRA_LIVE_TRANSLATE, liveTranslateMode)
            }
            // A microphone foreground service without mic permission crashes on Android 14+.
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                android.widget.Toast.makeText(context, "আগে মাইক্রোফোন অনুমতি দিন", android.widget.Toast.LENGTH_LONG).show()
                try { context.startActivity(Intent(context, com.khademul.voiceagent.PermissionCenterActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
                return
            }
            try { ContextCompat.startForegroundService(context, i) } catch (e: Exception) {
                android.widget.Toast.makeText(context, "হ্যান্ডস-ফ্রি চালু হয়নি: ${e.message}", android.widget.Toast.LENGTH_LONG).show()
            }
        }
        fun stop(context: Context) {
            context.stopService(Intent(context, HandsFreeBubbleService::class.java))
        }
        fun isRunning(context: Context): Boolean = IS_RUNNING
    }

    private var wm: WindowManager? = null
    private var bubbleOrb: com.khademul.voiceagent.ui.PremiumOrbView? = null
    private var bubbleRoot: LinearLayout? = null
    private var panelRoot: LinearLayout? = null
    private var tvPanelStatus: TextView? = null
    private var tvPanelHeard: TextView? = null
    private var tvPanelAnswer: TextView? = null
    private var btnConfirmPending: Button? = null

    private var voicePlayer: VoicePlayer? = null
    private var speech: SpeechRecognizer? = null
    private val vad = VoiceActivityDetector()
    private var voiceLoopOn = false
    /** ডিভাইস-মডেল (sherpa-onnx বাংলা streaming) দিয়ে অফলাইন শোনা চালু কি না। */
    @Volatile private var offlineAsrActive = false
    private var offlineMic: OfflineAsrEngine.MicAsrLoop? = null
    private var tvAsrBadge: TextView? = null
    private var tvTtsBadge: TextView? = null
    private var btnNeuralTts: Button? = null
    /** v11.5 — deepx-স্টাইল হলো HUD (WebView); init ব্যর্থ হলে নেটিভ প্যানেল fallback। */
    private var holoHud: HoloVoiceHud? = null
    @Volatile private var hudStatusText = "🎙 শুনছি… বলুন"
    @Volatile private var hudHeardText = ""
    @Volatile private var hudAnswerText = ""
    @Volatile private var ttsDownloadInProgress = false
    @Volatile private var liveTranslateLoopOn = false
    private var btnLiveTranslateToggle: Button? = null
    private var panelOpen = false
    private var pausedWakeWord = false
    private var busy = false
    private var consecutiveErrors = 0
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var pendingConfirmToken: String? = null
    @Volatile private var pendingConfirmCommand: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        IS_RUNNING = true
        createChannel()
        val notif = buildNotification("স্ক্রিনের বাবলে ট্যাপ করে কমান্ড বলুন")
        val fgsType = if (hasMicPermission() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0
        try { ServiceCompat.startForeground(this, NOTIF_ID, notif, fgsType) } catch (e: Exception) {
            android.util.Log.e("OstadHandsFree", "startForeground failed", e)
            stopSelf()
            return
        }
        AgentOrchestrator.addListener(this)
        // Two speech recognizers cannot share the mic: pause the wake word while hands-free runs.
        if (OstadWakeWordService.isRunning) { pausedWakeWord = true; OstadWakeWordService.stop(this) }
        voicePlayer = VoicePlayer(this)
        mainHandler.post {
            if (Settings.canDrawOverlays(this)) showBubble()
            else {
                // v11.6 — নীরব stopSelf বাদ: ইউজার জানবে কেন বাবল আসেনি আর কী করতে হবে।
                guideOverlayBlocked()
                stopSelf()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_REATTACH_BUBBLE -> {
                mainHandler.post { reattachBubble() }
                return START_NOT_STICKY
            }
            ACTION_START_LISTEN -> {
                mainHandler.post {
                    if (!Settings.canDrawOverlays(this@HandsFreeBubbleService) || bubbleRoot == null) reattachBubble()
                    voicePlayer?.interrupt()
                    openPanelForListening()
                    startVoiceLoop("🎙 শুনছি… বলুন")
                }
                return START_NOT_STICKY
            }
            ACTION_STOP_ALL -> {
                AgentOrchestrator.stop()
                stopVoiceLoopInternal()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (intent?.getBooleanExtra(EXTRA_LIVE_TRANSLATE, false) == true) {
            liveTranslateLoopOn = true
            updateTranslateToggleUi()
        }
        val startMsg = if (liveTranslateLoopOn) "🌐 লাইভ BN⇄EN লুপ চালু — বাংলা বা ইংরেজিতে বলুন!" else "🎙 হ্যান্ডস-ফ্রি চালু — বলুন!"
        if (hasMicPermission()) mainHandler.postDelayed({ startVoiceLoop(startMsg) }, 600)
        else setPanelText(status = "মাইক্রোফোন অনুমতি নেই — অ্যাপে গিয়ে Grant All চাপুন।")
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        IS_RUNNING = false
        if (pausedWakeWord && SecurePrefs(this).wakeWordEnabled) OstadWakeWordService.start(this)
        AgentOrchestrator.removeListener(this)
        stopVoiceLoopInternal()
        try { voicePlayer?.release() } catch (_: Exception) {}
        voicePlayer = null
        removeViews()
        super.onDestroy()
    }

    private fun hasMicPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

    private fun newOverlayParams(x: Int, y: Int): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x; this.y = y
        }

    private fun showBubble() {
        if (bubbleRoot != null) return
        wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = resources.displayMetrics
        val prefs = SecurePrefs(this)

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // প্রিমিয়াম অর্ব: গ্লো ব্লুম + গ্লাস বডি + ঘূর্ণায়মান দ্বৈত আর্ক + ব্রিদিং পালস (v10.2)
        val orbWrap = com.khademul.voiceagent.ui.PremiumOrbView(this, prefs.reducedMotionEnabled)
        bubbleOrb = orbWrap
        val ringSize = (86 * dm.density).toInt()
        root.addView(orbWrap, LinearLayout.LayoutParams(ringSize, ringSize))

        val savedX = prefs.bubbleX.coerceIn(0, (dm.widthPixels - ringSize).coerceAtLeast(0))
        val savedY = prefs.bubbleY.coerceIn(0, (dm.heightPixels - ringSize).coerceAtLeast(0))
        val params = newOverlayParams(savedX, savedY)
        var initX = 0; var initY = 0; var tx = 0f; var ty = 0f; var moved = false
        orbWrap.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { initX = params.x; initY = params.y; tx = ev.rawX; ty = ev.rawY; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - tx).toInt(); val dy = (ev.rawY - ty).toInt()
                    if (dx * dx + dy * dy > 36) moved = true
                    params.x = (initX + dx).coerceIn(0, (dm.widthPixels - ringSize).coerceAtLeast(0))
                    params.y = (initY + dy).coerceIn(0, (dm.heightPixels - ringSize).coerceAtLeast(0))
                    try { wm?.updateViewLayout(root, params) } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        val maxX = (dm.widthPixels - ringSize).coerceAtLeast(0)
                        val snapX = if (params.x + ringSize / 2 < dm.widthPixels / 2) 0 else maxX
                        if (prefs.reducedMotionEnabled) {
                            params.x = snapX
                            prefs.bubbleX = snapX
                            prefs.bubbleY = params.y
                            try { wm?.updateViewLayout(root, params) } catch (_: Exception) {}
                        } else {
                            ValueAnimator.ofInt(params.x, snapX).apply {
                                duration = 220L
                                interpolator = DecelerateInterpolator()
                                addUpdateListener { anim ->
                                    params.x = anim.animatedValue as Int
                                    try { wm?.updateViewLayout(root, params) } catch (_: Exception) {}
                                }
                                start()
                            }
                            prefs.bubbleX = snapX
                            prefs.bubbleY = params.y
                        }
                    } else {
                        HapticHelper.tick(this)
                        orbWrap.triggerRipple()
                        voicePlayer?.interrupt()
                        togglePanel(params.x, params.y)
                    }
                    true
                }
                else -> false
            }
        }
        try {
            wm?.addView(root, params)
            bubbleRoot = root
        } catch (_: Exception) {
            bubbleRoot = null
        }
        if (bubbleRoot == null) {
            // v11.6 — বাবল সংযোগ ব্যর্থ: ২ বার ডিলেড রিট্রাই, তাতেও ব্যর্থ হলে স্পষ্ট গাইড।
            mainHandler.postDelayed({
                if (bubbleRoot == null) {
                    try { wm?.addView(root, params); bubbleRoot = root } catch (_: Exception) { bubbleRoot = null }
                    if (bubbleRoot == null) mainHandler.postDelayed({
                        if (bubbleRoot == null) guideOverlayBlocked()
                    }, 900)
                }
            }, 500)
        }
    }

    /** v11.6 — বাবল ফেরত আনা: নোটিফিকেশন "🫧 বাবল" অ্যাকশন ও প্যানেল-ফেইল পথ দুটোই এটা ব্যবহার করে। */
    private fun reattachBubble() {
        try { bubbleRoot?.let { wm?.removeView(it) } } catch (_: Exception) {}
        bubbleRoot = null
        if (!Settings.canDrawOverlays(this)) { guideOverlayBlocked(); return }
        showBubble()
        if (bubbleRoot != null) {
            showBubbleMessage("🫧 বাবল ফেরত এসেছে — ট্যাপ করে বলুন")
        }
    }

    /** v11.6 — নোটিফিকেশন "🎙 শুনুন" থেকে: প্যানেল খুলে লুপ চালু। */
    private fun openPanelForListening() {
        if (panelOpen) return
        val hudShown = try {
            if (showPanelHud()) holoHud?.isActuallyAttached() == true else false
        } catch (_: Throwable) { false }
        if (hudShown) { panelOpen = true; return }
        if (showNativePanel()) { panelOpen = true; return }
        guideOverlayBlocked()
    }

    private fun togglePanel(bx: Int, by: Int) {
        if (panelOpen) {
            hidePanelHud()
            panelRoot?.visibility = View.GONE
            panelOpen = false
            if (voiceLoopOn) setPanelText(status = "প্যানেল বন্ধ — লুপ চলছে, শুধু বলুন।")
            return
        }
        // v11.6 — deepx-স্টাইল হলো HUD আগে; কিন্তু show() true দিলেও আসল সংযোগ যাচাই করি —
        // সংযোগ না হলে সঙ্গে সঙ্গে নেটিভ গ্লাস প্যানেলে পড়ি (ইউজারের ট্যাপ কখনো মৃত থাকবে না)।
        val hudShown = try {
            if (showPanelHud()) holoHud?.isActuallyAttached() == true else false
        } catch (_: Throwable) { false }
        if (hudShown) { panelOpen = true; return }
        // HUD ব্যর্থ → পুরনো নেটিভ গ্লাস প্যানেল (সবসময় কাজ করে)
        if (showNativePanel()) { panelOpen = true; return }
        // দুটোই ব্যর্থ (ওভারলে ব্লক) → পরিষ্কার গাইড + নোটিফিকেশন বাটন
        panelOpen = false
        guideOverlayBlocked()
    }

    /** ওভারলে ব্লক হলে ডিভাইস-নির্দিষ্ট বাংলা গাইড (MIUI/ColorOS/OxygenOS বিশেষ নির্দেশনা সহ)। */
    private fun guideOverlayBlocked() {
        val manufacturer = (Build.MANUFACTURER ?: "").lowercase()
        val extra = when {
            manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco") ->
                "সেটিংস → অ্যাপস → ওস্তাদ → অন্যান্য অনুমতি → \"পপ-আপ উইন্ডো ব্যাকগ্রাউন্ডে দেখাও\" চালু করুন।"
            manufacturer.contains("oppo") || manufacturer.contains("realme") || manufacturer.contains("oneplus") ->
                "সেটিংস → অ্যাপ ম্যানেজমেন্ট → ওস্তাদ → ফ্লোটিং উইন্ডো অনুমতি চালু করুন।"
            manufacturer.contains("vivo") -> "সেটিংস → অ্যাপস → ওস্তাদ → পপ-আপ অনুমতি চালু করুন।"
            else -> "সেটিংসে গিয়ে \"অন্যান্য অ্যাপের উপরে আঁকার\" অনুমতি আবার যাচাই করুন।"
        }
        val msg = "⚠️ ফ্লোটিং প্যানেল দেখানো যাচ্ছে না। $extra নোটিফিকেশনের \"🎙 শুনুন\" বাটন দিয়ে ভয়েস চালু রাখা যাবে।"
        showBubbleMessage("⚠️ প্যানেল ব্লকড — নোটিফিকেশনে \"🎙 শুনুন\" চাপুন")
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_LONG).show()
        android.util.Log.w("OstadHandsFree", "overlay panel blocked on $manufacturer")
    }

    private fun showNativePanel(): Boolean {
        if (panelRoot == null) buildPanel()
        val p = panelRoot ?: return false
        if (p.parent == null) {
            val d = resources.displayMetrics.density
            val params = newOverlayParams(0, (20 * d).toInt()).apply {
                width = minOf(resources.displayMetrics.widthPixels - (24 * d).toInt(), (420 * d).toInt())
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            }
            val ok = try { wm?.addView(p, params); true } catch (_: Exception) { false }
            if (!ok) return false
        }
        p.visibility = View.VISIBLE
        try {
            val slide = android.view.animation.TranslateAnimation(0f, 0f, (28 * resources.displayMetrics.density).toFloat(), 0f).apply {
                duration = 230L
                interpolator = DecelerateInterpolator()
            }
            val fade = android.view.animation.AlphaAnimation(0f, 1f).apply { duration = 200L }
            p.startAnimation(android.view.animation.AnimationSet(false).apply {
                addAnimation(slide); addAnimation(fade)
            })
        } catch (_: Exception) {}
        return true
    }

    // ───────────────── v11.5 হলো HUD (deepx-স্টাইল WebView) ─────────────────

    private fun showPanelHud(): Boolean = try {
        val hud = holoHud ?: HoloVoiceHud(this, this).also { holoHud = it }
        val ok = hud.show()
        if (ok) {
            updateAsrBadge()
            updateTtsBadge()
            refreshHudState()
            // ওপেন হওয়ার ১.২ সেকেন্ড পরেও একবার স্টেট ধাক্কা (HTML/JS লোড সময় কভার করতে)
            mainHandler.postDelayed({ if (panelOpen) { updateAsrBadge(); updateTtsBadge(); refreshHudState() } }, 1200)
        } else { hud.release(); holoHud = null }
        ok
    } catch (_: Throwable) { holoHud = null; false }

    private fun hidePanelHud() { try { holoHud?.hide() } catch (_: Throwable) {} }

    override fun onHudAction(action: String, payload: String) {
        mainHandler.post {
            when (action) {
                "listen" -> { voicePlayer?.interrupt(); startVoiceLoop("🎙 শুনছি… বলুন") }
                "stop" -> {
                    AgentOrchestrator.stop()
                    stopVoiceLoopInternal()
                    setPanelText(status = "⏹ লুপ স্টপ — “শুনুন” চেপে আবার শুরু করুন।", heard = "", answer = null)
                }
                "translate" -> {
                    liveTranslateLoopOn = !liveTranslateLoopOn
                    updateTranslateToggleUi()
                    if (liveTranslateLoopOn) startVoiceLoop("🌐 লাইভ BN⇄EN লুপ চালু — বাংলা বা ইংরেজিতে বলুন!")
                    else setPanelText(status = "🎙 সাধারণ হ্যান্ডস-ফ্রি মোড চালু")
                }
                "screenTranslate" -> translateCurrentScreenOverlay()
                "chip" -> {
                    if (payload.isNotBlank()) {
                        AgentOrchestrator.start(this, payload, origin = ExecutionOrigin.FLOATING_BUBBLE)
                    }
                }
                "downloadAsr" -> startAsrModelDownload()
                "downloadTts" -> startNeuralTtsDownload()
                "confirm" -> approvePendingConfirmation()
                "close" -> { hidePanelHud(); panelOpen = false }
            }
        }
    }

    /** HUD-এ বর্তমান সব স্টেট একবারে ধাক্কানো। */
    private fun refreshHudState() {
        val hud = holoHud ?: return
        val neuralReady = OfflineNeuralTts.isModelReady(this)
        val lastUsed = VoicePlayer.lastEngineInfo
        hud.pushState(
            status = hudStatusText,
            heard = hudHeardText.takeIf { it.isNotBlank() },
            answer = hudAnswerText.takeIf { it.isNotBlank() },
            asrBadge = when {
                offlineAsrActive -> "⚡ ASR: অফলাইন শোনা (ডিভাইস-মডেল)"
                OfflineAsrEngine.isModelReady(this) -> "✓ ASR: অফলাইন মডেল রেডি"
                else -> "☁ ASR: অনলাইন রিকগনিশন (মডেল নেই)"
            },
            ttsBadge = when {
                neuralReady -> "🔊 ভয়েস: নিউরাল বাংলা (অফলাইন)"
                lastUsed.contains("eSpeak") -> "🔊 ভয়েস: ফলব্যাক eSpeak"
                else -> "🔊 ভয়েস: সিস্টেম ভয়েস"
            },
            ttsBadgeColor = if (neuralReady) "ok" else "warn",
            speaking = voicePlayer?.isSpeaking == true,
            confirmVisible = pendingConfirmToken != null,
            confirmReason = pendingConfirmCommand?.take(90),
            translateOn = liveTranslateLoopOn,
            asrDownloadVisible = !OfflineAsrEngine.isModelReady(this) && !asrDownloadInProgress,
            ttsDownloadVisible = !neuralReady && !ttsDownloadInProgress,
        )
    }

    // ─────────────────────────────────────────────────────────────────────────────
    // v11.4 প্রিমিয়াম প্যানেল — গ্লাসমরফিজম কার্ড, গ্রেডিয়েন্ট বর্ডার, স্টেট-রিবন,
    // স্ক্রলেবল উত্তর কার্ড, গ্রেডিয়েন্ট অ্যাকশন বাটন, স্মুথ ওপেন অ্যানিমেশন।
    // ─────────────────────────────────────────────────────────────────────────────
    private fun glassPanelBg(d: Float): android.graphics.drawable.Drawable =
        android.graphics.drawable.LayerDrawable(arrayOf(
            GradientDrawable().apply { // গ্রেডিয়েন্ট বর্ডার
                orientation = GradientDrawable.Orientation.TL_BR
                colors = intArrayOf(Color.parseColor("#B322D3EE"), Color.parseColor("#966366F1"), Color.parseColor("#8034D399"))
                cornerRadius = 30f * d
            },
            GradientDrawable().apply { // গ্লাস বডি
                orientation = GradientDrawable.Orientation.TL_BR
                colors = intArrayOf(Color.parseColor("#F30D1526"), Color.parseColor("#F5121D36"))
                cornerRadius = 29.4f * d
            }
        )).apply { setLayerInset(1, (1.4f * d).toInt(), (1.4f * d).toInt(), (1.4f * d).toInt(), (1.4f * d).toInt()) }

    private fun innerCard(d: Float, fillColor: String = "#1A2236"): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = 16f * d
            setColor(Color.parseColor(fillColor))
            setStroke((0.8f * d).toInt(), Color.parseColor("#2B3A5C"))
        }

    private fun pillBtn(text: String, gradientColors: Array<String>, d: Float, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            textSize = 12.5f; isAllCaps = false
            setTextColor(Color.WHITE)
            stateListAnimator = null
            setOnClickListener { HapticHelper.tick(this@HandsFreeBubbleService); onClick() }
            background = GradientDrawable().apply {
                orientation = GradientDrawable.Orientation.TL_BR
                cornerRadius = 24f * d
                colors = gradientColors.map { Color.parseColor(it) }.toIntArray()
                setStroke((0.8f * d).toInt(), Color.parseColor("#4C5F82"))
            }
        }

    private fun buildPanel() {
        val dm = resources.displayMetrics
        fun dp(v: Int) = (v * dm.density).toInt()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassPanelBg(dm.density)
            setPadding(dp(18), dp(12), dp(18), dp(16))
            elevation = dp(8).toFloat()
        }
        panel.addView(View(this).apply {
            background = GradientDrawable().apply { cornerRadius = 4f * dm.density; setColor(Color.parseColor("#5B729A")) }
        }, LinearLayout.LayoutParams(dp(44), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(8) })

        // হেডার: গ্রেডিয়েন্ট অর্ব ডট + টাইটেল + ইঞ্জিন চিপ + গ্লাস ক্লোজ
        val titleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val orbDot = TextView(this).apply {
            text = "✦"; textSize = 15f; setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                orientation = GradientDrawable.Orientation.TL_BR
                colors = intArrayOf(Color.parseColor("#22D3EE"), Color.parseColor("#6366F1"))
                cornerRadius = 20f * dm.density
            }
            gravity = Gravity.CENTER
        }
        titleRow.addView(orbDot, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(9) })
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = "ওস্তাদ হ্যান্ডস-ফ্রি"
            textSize = 15f; setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.parseColor("#F1F5F9"))
        })
        titleCol.addView(TextView(this).apply {
            text = "স্ক্রিনের উপরেই সম্পূর্ণ ভয়েস এজেন্ট"
            textSize = 10f; setTextColor(Color.parseColor("#7C8DB0")); setPadding(0, dp(1), 0, 0)
        })
        titleRow.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(Button(this).apply {
            text = "✕"; textSize = 12f
            setTextColor(Color.parseColor("#F87171"))
            background = innerCard(dm.density, "#1A1228")
            setOnClickListener { panelRoot?.visibility = View.GONE; panelOpen = false }
        }, LinearLayout.LayoutParams(dp(32), dp(32)))
        panel.addView(titleRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        // রেডিনেস স্ট্রিপ — অ্যাক্সেসিবিলিটি / ওভারলে / মাইক লাইভ স্ট্যাটাস
        val readiness = TextView(this).apply {
            textSize = 10.5f
            val acc = AgentAccessibilityService.isConnected()
            val ovl = Settings.canDrawOverlays(this@HandsFreeBubbleService)
            val mic = hasMicPermission()
            text = "এজেন্ট পাওয়ার: অ্যাক্সেসিবিলিটি ${if (acc) "✓" else "✗"} · ওভারলে ${if (ovl) "✓" else "✗"} · মাইক ${if (mic) "✓" else "✗"}"
            setTextColor(Color.parseColor(if (acc && ovl && mic) "#34D399" else "#FBBF24"))
            setPadding(0, dp(8), 0, 0)
        }
        panel.addView(readiness)

        // অফলাইন ASR ব্যাজ — ডিভাইস-মডেল রেডি কি না + ডাউনলোড বাটন
        val asrRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
        val asrBadge = TextView(this).apply {
            textSize = 11f
            text = "☁ অফলাইন মডেল চেক হচ্ছে…"
            setTextColor(Color.parseColor("#94A3B8"))
        }
        tvAsrBadge = asrBadge
        asrRow.addView(asrBadge, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val btnAsr = Button(this).apply {
            text = "⬇ অফলাইন মডেল"
            textSize = 10f; isAllCaps = false
            setTextColor(Color.WHITE)
            visibility = View.GONE
            background = GradientDrawable().apply { cornerRadius = 16f * dm.density; setColor(Color.parseColor("#0284C7")) }
            setOnClickListener {
                HapticHelper.tick(this@HandsFreeBubbleService)
                if (OfflineAsrEngine.isModelReady(this@HandsFreeBubbleService)) return@setOnClickListener
                isEnabled = false
                text = "⬇ ০%"
                startAsrModelDownload()
                mainHandler.postDelayed({
                    isEnabled = true
                    text = if (OfflineAsrEngine.isModelReady(this@HandsFreeBubbleService)) "⬇" else "⬇ আবার চেষ্টা"
                }, 1500)
            }
        }
        asrRow.addView(btnAsr, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)))
        panel.addView(asrRow)
        mainHandler.post {
            updateAsrBadge()
            if (!OfflineAsrEngine.isModelReady(this@HandsFreeBubbleService)) btnAsr.visibility = View.VISIBLE
        }

        // v11.5 — TTS ইঞ্জিন ব্যাজ + নিউরাল ভয়েস মডেল ডাউনলোড বাটন
        val ttsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(6), 0, 0) }
        val ttsBadge = TextView(this).apply {
            textSize = 11f
            text = "🔊 ভয়েস চেক হচ্ছে…"
            setTextColor(Color.parseColor("#94A3B8"))
        }
        tvTtsBadge = ttsBadge
        ttsRow.addView(ttsBadge, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val btnTts = Button(this).apply {
            text = "⬇ নিউরাল ভয়েস (~${OfflineNeuralTts.MODEL_TOTAL_MB}MB)"
            textSize = 10f; isAllCaps = false
            setTextColor(Color.WHITE)
            visibility = View.GONE
            background = GradientDrawable().apply { cornerRadius = 16f * dm.density; setColor(Color.parseColor("#B45309")) }
            setOnClickListener {
                HapticHelper.tick(this@HandsFreeBubbleService)
                if (OfflineNeuralTts.isModelReady(this@HandsFreeBubbleService)) return@setOnClickListener
                isEnabled = false
                text = "⬇ ০%"
                startNeuralTtsDownload()
                mainHandler.postDelayed({ isEnabled = true }, 1500)
            }
        }
        btnNeuralTts = btnTts
        ttsRow.addView(btnTts, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)))
        panel.addView(ttsRow)
        mainHandler.post {
            updateTtsBadge()
            if (!OfflineNeuralTts.isModelReady(this@HandsFreeBubbleService)) btnTts.visibility = View.VISIBLE
        }

        // v11.4 স্টেট রিবন — সামনে ডট + স্ট্যাটাস টেক্সট (গ্লাস পিল)
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = innerCard(dm.density, "#12203B")
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val statusDot = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#22D3EE")) }
        }
        statusRow.addView(statusDot, LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(8) })
        val tvStatus = TextView(this).apply {
            text = "🎙 শুনছি… বলুন"
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#22D3EE"))
        }
        statusRow.addView(tvStatus, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        panel.addView(statusRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })

        // শোনা কথার চিপ
        val heardCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = innerCard(dm.density, "#16263F")
            setPadding(dp(12), dp(8), dp(12), dp(9))
        }
        heardCard.addView(TextView(this).apply {
            text = "🎙 আপনি বললেন"
            textSize = 9.5f; setTextColor(Color.parseColor("#6EE7F9")); setTypeface(Typeface.DEFAULT_BOLD)
        })
        val tvHeard = TextView(this).apply {
            text = ""
            textSize = 14.5f
            setTextColor(Color.WHITE)
            setPadding(0, dp(3), 0, 0)
        }
        heardCard.addView(tvHeard)
        panel.addView(heardCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        // উত্তর কার্ড — স্ক্রলেবল, সর্বোচ্চ উচ্চতা সীমিত
        val answerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = innerCard(dm.density)
            setPadding(dp(12), dp(8), dp(12), dp(10))
        }
        answerCard.addView(TextView(this).apply {
            text = "✦ ওস্তাদের উত্তর"
            textSize = 9.5f; setTextColor(Color.parseColor("#A5B4FC")); setTypeface(Typeface.DEFAULT_BOLD)
        })
        val tvAnswer = TextView(this).apply {
            text = "ব্রাউজার, অ্যাপ, কল (SIM সহ), সেটিংস — সব বলা যাবে।\nযেমন: \"01XXXXXXXXX এই নম্বরটা SIM 1 থেকে call dao\""
            textSize = 12.5f
            setTextColor(Color.parseColor("#D8E2F5"))
            setPadding(0, dp(3), 0, 0)
        }
        val answerScroll = android.widget.ScrollView(this).apply {
            isVerticalScrollBarEnabled = false; addView(tvAnswer)
        }
        answerCard.addView(answerScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(120)))
        panel.addView(answerCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            "👁 স্ক্রিন বুঝিয়ে দাও" to "স্ক্রিনে কী আছে বলো",
            "☀️ ব্রিফিং" to "আজকের ব্রিফিং দাও",
            "🔔 নোটিফিকেশন" to "notification পড়ে শোনাও"
        ).forEach { (label, command) ->
            chips.addView(TextView(this).apply {
                text = label; textSize = 11.5f
                setTextColor(Color.parseColor("#CFE9FF"))
                setPadding(dp(13), dp(8), dp(13), dp(8))
                background = GradientDrawable().apply {
                    cornerRadius = 20f * dm.density
                    setColor(Color.parseColor("#152441")); setStroke(dp(1), Color.parseColor("#2C4A7C"))
                }
                setOnClickListener {
                    HapticHelper.tick(this@HandsFreeBubbleService)
                    AgentOrchestrator.start(this@HandsFreeBubbleService, command, origin = ExecutionOrigin.FLOATING_BUBBLE)
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(7) })
        }
        panel.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(chips)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8); bottomMargin = dp(4) })

        // অ্যাপ-ম্যাপ কুইক চিপ — ডিভাইসের অ্যাপ এক ট্যাপে (FB Lite/IG Lite সহ সব অ্যাপ ইনডেক্সড)
        // ইনডেক্সিং ব্যাকগ্রাউন্ডে — মেইন থ্রেড জ্যাঙ্ক নেই
        val appChipHost = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        panel.addView(appChipHost, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })
        Thread {
            val chips = try { DeviceAppMap.quickChips(this, 8) } catch (_: Exception) { emptyList() }
            if (chips.isEmpty()) return@Thread
            mainHandler.post {
                if (panelRoot !== panel) return@post
                val appChips = LinearLayout(this@HandsFreeBubbleService).apply { orientation = LinearLayout.HORIZONTAL }
                chips.forEach { app ->
                    appChips.addView(TextView(this@HandsFreeBubbleService).apply {
                        text = app.label
                        textSize = 11f
                        setTextColor(Color.parseColor("#BAE6FD"))
                        setPadding(dp(12), dp(7), dp(12), dp(7))
                        background = GradientDrawable().apply {
                            cornerRadius = 18f * dm.density
                            setColor(Color.parseColor("#121E33")); setStroke(dp(1), Color.parseColor("#1E3A5F"))
                        }
                        setOnClickListener {
                            HapticHelper.tick(this@HandsFreeBubbleService)
                            DeviceAppMap.launch(this@HandsFreeBubbleService, app.label)
                        }
                    }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) })
                }
                appChipHost.addView(appChips)
            }
        }.start()
        panel.addView(TextView(this).apply {
            text = "📱 আপনার ডিভাইসের অ্যাপ ম্যাপ লোড হচ্ছে… (নাম বললেই খুলবে/কাজ করবে)"
            textSize = 10f
            setTextColor(Color.parseColor("#64748B"))
            setPadding(0, dp(4), 0, dp(3))
        }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(2) })

        val confirmBtn = Button(this).apply {
            text = "✅ অনুমোদন দিন (Confirm)"
            textSize = 12.5f
            isAllCaps = false
            setTextColor(Color.WHITE)
            stateListAnimator = null
            visibility = View.GONE
            background = GradientDrawable().apply {
                orientation = GradientDrawable.Orientation.TL_BR
                cornerRadius = 24f * dm.density
                colors = intArrayOf(Color.parseColor("#10B981"), Color.parseColor("#059669"))
            }
            setOnClickListener {
                approvePendingConfirmation()
            }
        }
        panel.addView(confirmBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(40)).apply { topMargin = dp(8); bottomMargin = dp(8) })
        btnConfirmPending = confirmBtn

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnListen = pillBtn("🎙 শুনুন", arrayOf("#7C7CFF", "#5B5BE8"), dm.density) {
            voicePlayer?.interrupt()
            startVoiceLoop("🎙 শুনছি… বলুন")
        }
        val btnStop = pillBtn("⏹ স্টপ", arrayOf("#F43F5E", "#CF1140"), dm.density) {
            AgentOrchestrator.stop()
            stopVoiceLoopInternal()
            setPanelText(status = "⏹ লুপ স্টপ — \"শুনুন\" চেপে আবার শুরু করুন।", heard = "", answer = tvPanelAnswer?.text?.toString().orEmpty())
        }
        btnRow.addView(btnListen, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginEnd = dp(8) })
        btnRow.addView(btnStop, LinearLayout.LayoutParams(0, dp(46), 1f))
        panel.addView(btnRow)

        val translateRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        val btnLiveTrans = Button(this).apply {
            text = if (liveTranslateLoopOn) "🌐 BN⇄EN লুপ: চালু" else "🌐 BN⇄EN লুপ"
            textSize = 12f; isAllCaps = false
            setTextColor(Color.WHITE)
            stateListAnimator = null
            background = GradientDrawable().apply {
                orientation = GradientDrawable.Orientation.TL_BR
                cornerRadius = 24f * dm.density
                colors = intArrayOf(Color.parseColor("#0EA5E9"), Color.parseColor("#0369A1"))
                setStroke((0.8f * dm.density).toInt(), Color.parseColor("#3A5F8A"))
            }
            setOnClickListener {
                HapticHelper.tick(this@HandsFreeBubbleService)
                liveTranslateLoopOn = !liveTranslateLoopOn
                updateTranslateToggleUi()
                if (liveTranslateLoopOn) {
                    startVoiceLoop("🌐 লাইভ BN⇄EN লুপ চালু — বাংলা বা ইংরেজিতে বলুন!")
                } else {
                    setPanelText(status = "🎙 সাধারণ হ্যান্ডস-ফ্রি মোড চালু")
                }
            }
        }
        btnLiveTranslateToggle = btnLiveTrans
        val btnScreenTrans = Button(this).apply {
            text = "👁️ স্ক্রিন অনুবাদ"
            textSize = 12f; isAllCaps = false
            setTextColor(Color.WHITE)
            stateListAnimator = null
            background = GradientDrawable().apply {
                orientation = GradientDrawable.Orientation.TL_BR
                cornerRadius = 24f * dm.density
                colors = intArrayOf(Color.parseColor("#14B8A6"), Color.parseColor("#0F766E"))
                setStroke((0.8f * dm.density).toInt(), Color.parseColor("#2C5F5A"))
            }
            setOnClickListener {
                HapticHelper.tick(this@HandsFreeBubbleService)
                translateCurrentScreenOverlay()
            }
        }
        translateRow.addView(btnLiveTrans, LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) })
        translateRow.addView(btnScreenTrans, LinearLayout.LayoutParams(0, dp(38), 1f))
        panel.addView(translateRow)

        panelRoot = panel
        tvPanelStatus = tvStatus
        tvPanelHeard = tvHeard
        tvPanelAnswer = tvAnswer
    }

    private fun approvePendingConfirmation() {
        val tok = pendingConfirmToken ?: return
        val cmd = pendingConfirmCommand ?: return
        pendingConfirmToken = null
        pendingConfirmCommand = null
        mainHandler.post {
            btnConfirmPending?.visibility = View.GONE
            if (panelOpen) holoHud?.pushState(confirmVisible = false)
        }
        AgentOrchestrator.start(
            this,
            cmd,
            userConfirmedSensitive = true,
            origin = ExecutionOrigin.FLOATING_BUBBLE,
            confirmationToken = tok
        )
    }

    private fun setPanelText(status: String? = null, heard: String? = null, answer: String? = null) {
        mainHandler.post {
            status?.let { tvPanelStatus?.text = it; hudStatusText = it }
            heard?.let { tvPanelHeard?.text = it; hudHeardText = it }
            answer?.let { tvPanelAnswer?.text = it; hudAnswerText = it }
            if (panelOpen) {
                holoHud?.pushState(
                    status = status, heard = heard?.takeIf { it.isNotBlank() }, answer = answer?.takeIf { it.isNotBlank() },
                    speaking = voicePlayer?.isSpeaking == true
                )
            }
        }
    }

    private fun removeViews() {
        mainHandler.removeCallbacksAndMessages(null)
        try { holoHud?.release() } catch (_: Exception) {}
        holoHud = null
        try { card?.let { wm?.removeView(it) } } catch (_: Exception) {}
        card = null; tvCardBody = null; btnHudPause = null
        try { bubbleRoot?.let { wm?.removeView(it) } } catch (_: Exception) {}
        try { panelRoot?.let { wm?.removeView(it) } } catch (_: Exception) {}
        try { msgRoot?.let { wm?.removeView(it) } } catch (_: Exception) {}
        bubbleRoot = null; panelRoot = null; bubbleOrb = null; msgRoot = null; btnConfirmPending = null
        panelOpen = false
    }

    private var msgRoot: LinearLayout? = null
    private var tvMsg: TextView? = null
    private val msgHideRunnable = Runnable { msgRoot?.visibility = View.GONE }

    private fun showBubbleMessage(text: String) {
        val w = wm ?: return
        val v = msgRoot ?: buildMessageBubble()
        tvMsg?.text = text
        if (v.parent == null) {
            val dm = resources.displayMetrics
            val params = WindowManager.LayoutParams(
                minOf(dm.widthPixels - (32 * dm.density).toInt(), (320 * dm.density).toInt()),
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP; y = (44 * resources.displayMetrics.density).toInt() }
            try { w.addView(v, params) } catch (_: Exception) {}
        }
        v.visibility = View.VISIBLE
        mainHandler.removeCallbacks(msgHideRunnable)
        mainHandler.postDelayed(msgHideRunnable, 3600)
    }

    private fun buildMessageBubble(): LinearLayout {
        val dm = resources.displayMetrics
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            elevation = (6 * dm.density).toFloat()
            // v11.4 — গ্লাস মেসেজ বাবল + সায়ান অ্যাকসেন্ট বার
            background = android.graphics.drawable.LayerDrawable(arrayOf(
                GradientDrawable().apply {
                    cornerRadius = 24f * dm.density
                    setColor(Color.parseColor("#22D3EE"))
                },
                GradientDrawable().apply {
                    cornerRadius = 24f * dm.density
                    colors = intArrayOf(Color.parseColor("#F4111B30"), Color.parseColor("#F41A2547"))
                    orientation = GradientDrawable.Orientation.TL_BR
                }
            )).apply { setLayerInset(1, (2.5f * dm.density).toInt(), 0, 0, 0) }
            setPadding((12 * dm.density).toInt(), (9 * dm.density).toInt(), (12 * dm.density).toInt(), (9 * dm.density).toInt())
        }
        val badge = TextView(this).apply {
            text = "✦"; textSize = 13f; setTextColor(Color.parseColor("#67E8F9"))
        }
        val tv = TextView(this).apply {
            textSize = 12.5f
            setTextColor(Color.WHITE)
            setMaxLines(3)
        }
        box.addView(badge, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = (8 * dm.density).toInt() })
        box.addView(tv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        msgRoot = box; tvMsg = tv
        return box
    }

    private fun startVoiceLoop(statusText: String) {
        if (!hasMicPermission()) {
            setPanelText(status = "মাইক্রোফোন অনুমতি দরকার — অ্যাপ খুলে Grant All চাপুন।")
            return
        }
        // অফলাইন রিকগনিশন মোড বিশ্লেষণ: auto = ডিভাইস-মডেল সর্বদা প্রথম পছন্দ (v11.4 offline-first),
        // offline = সবসময় ডিভাইস-মডেল, google = শুধু গুগল।
        val mode = SecurePrefs(this).asrEngineMode
        val googleOk = SpeechRecognizer.isRecognitionAvailable(this)
        val offlineOk = OfflineAsrEngine.canUseOffline(this)
        val online = SystemControlHelper.isOnline(this)
        // v11.4: auto মোডে এখন ডিভাইস-মডেল থাকলে ইন্টারনেট থাকলেও সেটাই ব্যবহার হয় —
        // অফলাইন ইঞ্জিন দ্রুত, নিঃশব্দ-নির্ভর, আর গুগল bn-BD অফলাইন মডেল না থাকলে ফাঁকি দেয়।
        val wantOffline = when (mode) {
            SecurePrefs.ASR_MODE_OFFLINE -> true
            SecurePrefs.ASR_MODE_GOOGLE -> false
            else -> offlineOk || !googleOk || !online
        }
        if (wantOffline && offlineOk) {
            if (startOfflineMic()) {
                voiceLoopOn = true
                busy = false
                updateAsrBadge()
                setPanelText(status = "⚡ অফলাইন শোনা চালু (ডিভাইস-মডেল) — বলুন", heard = "")
                return
            }
            // অফলাইন শুরু ব্যর্থ হলে গুগলে ফলব্যাক
        }
        if (wantOffline && !offlineOk && online && googleOk) {
            // v11.4: মডেল নেই + ইন্টারনেট আছে → সাথে সাথে অটো-ডাউনলোড শুরু (ব্যাকগ্রাউন্ড),
            // আর এর মধ্যে গুগল দিয়ে শোনা চালু থাকে। ডাউনলোড শেষ হলে লুপ অফলাইনে স্যুইচ হবে।
            beginAutoModelDownload()
        }
        if (!googleOk) {
            setPanelText(status = if (OfflineAsrEngine.isModelReady(this))
                "রিকগনাইজার চালু করা যায়নি — অ্যাপ খুলে অফলাইন ভয়েস প্যাক আবার সেট করুন।"
            else if (online) "অফলাইন ভয়েস মডেল ডাউনলোড হচ্ছে — একবার ইন্টারনেট লাগবে, তারপর সবসময় অফলাইন।"
            else "স্পিচ রিকগনিশন নেই — একবার ইন্টারনেট দিয়ে অফলাইন ভয়েস প্যাক ডাউনলোড করুন।")
            return
        }
        voiceLoopOn = true
        busy = false
        offlineAsrActive = false
        updateAsrBadge()
        if (speech == null) {
            speech = SpeechRecognizer.createSpeechRecognizer(this).apply { setRecognitionListener(voiceListener) }
        }
        setPanelText(status = statusText, heard = "")
        resumeListening()
    }

    // v11.4 — অফলাইন মডেল অটো-ডাউনলোড (একবার): ব্যবহারকারীকে বাটন খুঁজতে হবে না।
    // v11.5 — এখন একটাই গার্ডড ডাউনলোড পাথ (HUD বাটন ও অটো দুটোই এখানে)।
    private fun beginAutoModelDownload() {
        if (OfflineAsrEngine.isModelReady(this)) return
        if (!SystemControlHelper.isOnline(this)) return
        startAsrModelDownload()
        setPanelText(status = "⬇ অফলাইন ভয়েস মডেল ডাউনলোড হচ্ছে (একবার) — এর মধ্যে গুগল দিয়ে শুনছি…")
    }

    /** ডিভাইস-মডেল দিয়ে মাইক লুপ শুরু — ১০০% অফলাইন। */
    private fun startOfflineMic(): Boolean {
        stopOfflineMicInternal()
        val loop = OfflineAsrEngine.MicAsrLoop(
            this,
            onPartial = { part ->
                mainHandler.post {
                    if (panelOpen && part.isNotBlank()) setPanelText(heard = part)
                }
            },
            onFinal = { heard ->
                mainHandler.post {
                    if (!voiceLoopOn) return@post
                    if (heard.isBlank()) return@post
                    if (VoiceEchoGuard.isLikelySelfEcho(heard)) return@post
                    consecutiveErrors = 0
                    VoiceEarconPlayer.playHeardConfirm(this@HandsFreeBubbleService)
                    setPanelText(heard = heard)
                    showBubbleMessage("🎙 $heard")
                    handleSpokenCommand(heard)
                }
            },
        )
        val ok = try { loop.start() } catch (_: Throwable) { false }
        if (ok) {
            offlineMic = loop
            offlineAsrActive = true
        } else {
            tvAsrBadge?.let {
                it.text = when (loop.lastError) {
                    "mic-permission" -> "⚠ মাইক অনুমতি নেই"
                    "model-missing" -> "⚠ অফলাইন মডেল নেই — ডাউনলোড করুন"
                    else -> "⚠ অফলাইন ইঞ্জিন চালু হয়নি"
                }
            }
        }
        return ok
    }

    private fun stopOfflineMicInternal() {
        try { offlineMic?.stop() } catch (_: Exception) {}
        offlineMic = null
        offlineAsrActive = false
    }

    private fun updateAsrBadge() {
        val text = when {
            offlineAsrActive -> "⚡ ASR: অফলাইন শোনা (ডিভাইস-মডেল)"
            OfflineAsrEngine.isModelReady(this) -> "✓ ASR: অফলাইন মডেল রেডি"
            else -> "☁ ASR: অনলাইন রিকগনিশন (মডেল নেই)"
        }
        tvAsrBadge?.text = text
        tvAsrBadge?.setTextColor(
            Color.parseColor(if (offlineAsrActive) "#34D399" else "#94A3B8")
        )
        holoHud?.pushState(asrBadge = text)
    }

    /**
     * v11.5 — TTS ইঞ্জিন ব্যাজ: ইউজার সরাসরি দেখবে কোন গলা চলছে এবং কেন।
     * নিউরাল মডেল → সিস্টেম বাংলা → eSpeak ফলব্যাক — এই চেইনই VoicePlayer মানে।
     */
    private fun updateTtsBadge() {
        val neuralReady = OfflineNeuralTts.isModelReady(this)
        val lastUsed = VoicePlayer.lastEngineInfo
        val text = when {
            neuralReady -> "🔊 ভয়েস: নিউরাল বাংলা (অফলাইন)"
            lastUsed.contains("eSpeak") -> "🔊 ভয়েস: ফলব্যাক eSpeak — নিউরাল মডেল নামালেই প্রিমিয়াম গলা"
            else -> "🔊 ভয়েস: সিস্টেম ভয়েস (নিউরাল মডেল নেই)"
        }
        val color = when {
            neuralReady -> "ok"
            lastUsed.contains("eSpeak") -> "warn"
            else -> "warn"
        }
        if (panelOpen) {
            holoHud?.pushState(
                ttsBadge = text,
                ttsBadgeColor = color,
                ttsDownloadVisible = !neuralReady && !ttsDownloadInProgress,
            )
        } else holoHud?.pushState(ttsBadge = text, ttsBadgeColor = color)
    }

    /** HUD/বাটন থেকে ASR মডেল ডাউনলোড (রেজিউম + মিরর)। একাধিক সমান্তরাল ডাউনলোড গার্ড। */
    @Volatile private var asrDownloadInProgress = false
    private fun startAsrModelDownload() {
        if (OfflineAsrEngine.isModelReady(this) || asrDownloadInProgress) return
        asrDownloadInProgress = true
        updateAsrBadge()
        setPanelText(status = "⬇ ASR মডেল ডাউনলোড হচ্ছে — একবার ইন্টারনেট লাগবে, তারপর সবসময় অফলাইন।")
        Thread {
            val ok = try {
                OfflineAsrEngine.downloadModel(this) { _, pct, _ ->
                    mainHandler.post {
                        if (panelOpen) holoHud?.pushState(asrProgress = pct)
                        tvAsrBadge?.text = "⬇ অফলাইন মডেল $pct%"
                    }
                }
            } catch (_: Throwable) { false }
            mainHandler.post {
                asrDownloadInProgress = false
                updateAsrBadge()
                if (ok) {
                    setPanelText(status = "⚡ ASR মডেল রেডি — এখন ইন্টারনেট ছাড়াও শুনতে পারব!")
                    if (voiceLoopOn && !offlineAsrActive) startOfflineMic()
                } else {
                    setPanelText(status = "❌ ASR মডেল ডাউনলোড হয়নি — ইন্টারনেট দেখে আবার চাপুন (রেজিউম হবে)।")
                }
            }
        }.start()
    }

    /** v11.5 — নিউরাল বাংলা ভয়েস মডেল ডাউনলোড (~110MB, একবার; এরপর ১০০% অফলাইন TTS)। */
    private fun startNeuralTtsDownload() {
        if (OfflineNeuralTts.isModelReady(this) || ttsDownloadInProgress) return
        ttsDownloadInProgress = true
        updateTtsBadge()
        setPanelText(status = "⬇ নিউরাল বাংলা ভয়েস মডেল ডাউনলোড হচ্ছে (~${OfflineNeuralTts.MODEL_TOTAL_MB}MB) — এরপর eSpeak আর লাগবে না।")
        Thread {
            val ok = try {
                OfflineNeuralTts.downloadModel(this) { _, pct, _ ->
                    mainHandler.post {
                        if (panelOpen) holoHud?.pushState(ttsProgress = pct)
                    }
                }
            } catch (_: Throwable) { false }
            mainHandler.post {
                ttsDownloadInProgress = false
                updateTtsBadge()
                if (ok) {
                    setPanelText(status = "🔊 নিউরাল ভয়েস রেডি! এবার থেকে অফলাইনেও প্রিমিয়াম বাংলা গলা।")
                    if (panelOpen) holoHud?.pushState(ttsProgress = 100)
                } else {
                    setPanelText(status = "❌ নিউরাল মডেল ডাউনলোড হয়নি — ইন্টারনেট দেখে আবার চাপুন (রেজিউম হবে)।")
                }
            }
        }.start()
    }

    private fun resumeListening() {
        if (!voiceLoopOn || (busy && !AgentOrchestrator.isRunning)) return
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, SecurePrefs(this@HandsFreeBubbleService).language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // v11.4 — অফলাইনে গুগলের ডাউনলোড-করা অফলাইন মডেল ব্যবহার করতে বলা হয় (Android 6+),
            // অনলাইনে বারবার "কথা শুনতে পারছি না" লুপ এড়াতে কারেন্ট-ইনপুট অডিও শর্ত শিথিল।
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, !SystemControlHelper.isOnline(this@HandsFreeBubbleService))
        }
        try {
            speech?.startListening(i)
            if (panelOpen) setPanelText(status = "🎙 শুনছি… বলুন")
        } catch (_: Exception) {}
    }

    private val voiceListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            consecutiveErrors = 0
            VoiceEarconPlayer.playListenStart(this@HandsFreeBubbleService)
            if (panelOpen) setPanelText(status = "🎙 শুনছি… বলুন")
        }
        override fun onBeginningOfSpeech() {
            // Barge-in: interrupt ongoing TTS when user starts speaking
            if (voicePlayer?.isSpeaking == true) voicePlayer?.interrupt()
        }
        override fun onRmsChanged(rmsdB: Float) {
            val ev = vad.onRmsSample(rmsdB, System.currentTimeMillis(), voicePlayer?.isSpeaking == true)
            // v11.4 — অর্ব মাইক লেভেলে সাড়া দেয় (লাইভ ভিজ্যুয়াল ফিডব্যাক)
            val mic = ((rmsdB + 55f) / 45f).coerceIn(0f, 1f)
            bubbleOrb?.setMicLevel(mic)
            // v11.5 — হলো HUD ওয়েভফর্ম
            if (panelOpen) holoHud?.pushMicLevel(mic)
            if (ev == VoiceActivityDetector.Event.BARGE_IN && SecurePrefs(this@HandsFreeBubbleService).bargeInEnabled) {
                voicePlayer?.interrupt()
            }
        }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() { if (panelOpen) setPanelText(status = "…প্রসেস করছি") }
        override fun onError(error: Int) {
            if (!voiceLoopOn) return
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    voiceLoopOn = false
                    VoiceEarconPlayer.playErrorCue(this@HandsFreeBubbleService)
                    setPanelText(status = "মাইক্রোফোন অনুমতি দরকার — অ্যাপে গিয়ে Grant All চাপুন।")
                }
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> {
                    consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(4)
                    mainHandler.postDelayed({ resumeListening() }, 900L * consecutiveErrors)
                }
                else -> {
                    consecutiveErrors = (consecutiveErrors + 1).coerceAtMost(4)
                    val delayMs = (600L * consecutiveErrors).coerceAtMost(2400L)
                    mainHandler.postDelayed({ resumeListening() }, delayMs)
                }
            }
        }
        override fun onResults(results: Bundle?) {
            val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (!voiceLoopOn) return
            if (heard.isBlank()) { mainHandler.postDelayed({ resumeListening() }, 500); return }
            if (VoiceEchoGuard.isLikelySelfEcho(heard)) {
                mainHandler.postDelayed({ resumeListening() }, 350)
                return
            }
            consecutiveErrors = 0
            VoiceEarconPlayer.playHeardConfirm(this@HandsFreeBubbleService)
            setPanelText(heard = heard)
            showBubbleMessage("🎙 $heard")
            handleSpokenCommand(heard)
        }
        override fun onPartialResults(partialResults: Bundle?) {
            val part = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (part.isNotBlank() && panelOpen) setPanelText(heard = part)
        }
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun handleSpokenCommand(spoken: String) {
        val trimmed = spoken.trim()
        // Handle pending voice confirmation if active
        if (pendingConfirmToken != null) {
            when {
                CONFIRM_YES.matches(trimmed) -> {
                    approvePendingConfirmation()
                    return
                }
                CONFIRM_NO.matches(trimmed) -> {
                    pendingConfirmToken = null
                    pendingConfirmCommand = null
                    mainHandler.post { btnConfirmPending?.visibility = View.GONE }
                    setPanelText(status = "বাতিল করা হয়েছে।")
                    speakAnswer("বাতিল করা হয়েছে।")
                    return
                }
            }
        }

        if (AgentOrchestrator.isRunning) {
            // v10.3: এজেন্ট প্রশ্ন করে উত্তরের অপেক্ষায় থাকলে সব কথা (হ্যাঁ/না/নাম) উত্তর হিসেবে যাবে
            if (AgentOrchestrator.awaitingClarification) {
                if (VOICE_STOP_PHRASE.containsMatchIn(trimmed)) {
                    AgentOrchestrator.stop()
                    showBubbleMessage("⏹ কাজ থামানো হয়েছে।")
                } else {
                    AgentOrchestrator.injectLiveSteering(trimmed)
                    showBubbleMessage("💬 উত্তর নেওয়া হয়েছে: ${trimmed.take(48)}")
                }
                mainHandler.postDelayed({ resumeListening() }, 300)
                return
            }
            when (VoiceTurnManager.classifyDuringActiveTask(trimmed, AgentOrchestrator.isPaused)) {
                VoiceTurnManager.MidTaskIntent.STOP_TASK -> {
                    AgentOrchestrator.stop()
                    showBubbleMessage("⏹ কাজ থামানো হয়েছে।")
                }
                VoiceTurnManager.MidTaskIntent.PAUSE_TASK -> {
                    AgentOrchestrator.pause()
                    updatePauseButtonLabel()
                    showBubbleMessage("⏸ পজ করা হয়েছে — চালিয়ে যেতে 'চালিয়ে যাও' বলুন")
                    mainHandler.postDelayed({ resumeListening() }, 350)
                }
                VoiceTurnManager.MidTaskIntent.RESUME_TASK -> {
                    AgentOrchestrator.resume()
                    updatePauseButtonLabel()
                    showBubbleMessage("▶ কাজ আবার চালু হয়েছে")
                    mainHandler.postDelayed({ resumeListening() }, 350)
                }
                VoiceTurnManager.MidTaskIntent.BACKCHANNEL_IGNORE -> {
                    mainHandler.postDelayed({ resumeListening() }, 250)
                }
                VoiceTurnManager.MidTaskIntent.STEER_TASK -> {
                    AgentOrchestrator.injectLiveSteering(trimmed)
                    updatePauseButtonLabel()
                    showBubbleMessage("🧭 লাইভ নির্দেশনা যুক্ত: ${trimmed.take(60)}")
                    mainHandler.postDelayed({ resumeListening() }, 350)
                }
            }
            return
        }
        if (VOICE_STOP_PHRASE.containsMatchIn(spoken)) {
            stopVoiceLoopInternal()
            setPanelText(status = "⏹ হ্যান্ডস-ফ্রি লুপ বন্ধ করেছি।", heard = spoken)
            speakAnswer("হ্যান্ডস-ফ্রি লুপ বন্ধ করেছি।")
            return
        }
        if (liveTranslateLoopOn) {
            runLiveVoiceTranslationLoop(trimmed)
            return
        }
        busy = true
        setPanelText(status = "⚡ চালাচ্ছি: $spoken")
        AgentOrchestrator.start(this, spoken, origin = ExecutionOrigin.FLOATING_BUBBLE)
        mainHandler.postDelayed({ if (AgentOrchestrator.isRunning) resumeListening() }, 800)
        mainHandler.removeCallbacks(watchdog)
        mainHandler.postDelayed(watchdog, 20_000)
    }

    private val watchdog = Runnable {
        if (voiceLoopOn && busy && !AgentOrchestrator.isRunning) { busy = false; resumeListening() }
    }

    private var card: LinearLayout? = null
    private var tvCardBody: TextView? = null
    private var btnHudPause: Button? = null
    private val hideCard = Runnable { card?.visibility = View.GONE }

    private fun updatePauseButtonLabel() {
        mainHandler.post {
            btnHudPause?.text = if (AgentOrchestrator.isPaused) "▶ চালু" else "⏸ পজ"
        }
    }

    override fun onCapture(active: Boolean) {
        val a = if (active) 0f else 1f
        card?.alpha = a; msgRoot?.alpha = a; bubbleRoot?.alpha = a
    }

    override fun onPlan(plan: String, step: String) {
        val w = wm ?: return
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        if (panelOpen) { hidePanelHud(); panelRoot?.visibility = View.GONE; panelOpen = false }
        msgRoot?.visibility = View.GONE
        val hud = card ?: LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(12), dp(15), dp(12))
            elevation = dp(7).toFloat()
            // v11.4 — টাস্ক HUD: গ্লাস কার্ড + গ্রেডিয়েন্ট বর্ডার
            background = android.graphics.drawable.LayerDrawable(arrayOf(
                GradientDrawable().apply {
                    orientation = GradientDrawable.Orientation.TL_BR
                    colors = intArrayOf(Color.parseColor("#9B22D3EE"), Color.parseColor("#8A6366F1"))
                    cornerRadius = 22f * d
                },
                GradientDrawable().apply {
                    orientation = GradientDrawable.Orientation.TL_BR
                    colors = intArrayOf(Color.parseColor("#F30C1428"), Color.parseColor("#F4141C38"))
                    cornerRadius = 21.4f * d
                }
            )).apply { setLayerInset(1, (1.4f * d).toInt(), (1.4f * d).toInt(), (1.4f * d).toInt(), (1.4f * d).toInt()) }
            val body = TextView(this@HandsFreeBubbleService).apply {
                textSize = 12.5f
                setTextColor(Color.WHITE)
                maxLines = 9
            }
            addView(body)
            tvCardBody = body

            val actionsRow = LinearLayout(this@HandsFreeBubbleService).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, 0)
            }
            val pauseBtn = Button(this@HandsFreeBubbleService).apply {
                text = "⏸ পজ"
                textSize = 12f
                isAllCaps = false
                setTextColor(Color.WHITE)
                stateListAnimator = null
                background = GradientDrawable().apply {
                    orientation = GradientDrawable.Orientation.TL_BR
                    cornerRadius = 17f * d
                    colors = intArrayOf(Color.parseColor("#475569"), Color.parseColor("#293548"))
                }
                setOnClickListener {
                    HapticHelper.tick(this@HandsFreeBubbleService)
                    if (AgentOrchestrator.isPaused) AgentOrchestrator.resume() else AgentOrchestrator.pause()
                    updatePauseButtonLabel()
                }
            }
            val stopHudBtn = Button(this@HandsFreeBubbleService).apply {
                text = "⏹ স্টপ"
                textSize = 12f
                isAllCaps = false
                setTextColor(Color.WHITE)
                stateListAnimator = null
                background = GradientDrawable().apply {
                    orientation = GradientDrawable.Orientation.TL_BR
                    cornerRadius = 17f * d
                    colors = intArrayOf(Color.parseColor("#F43F5E"), Color.parseColor("#BE123C"))
                }
                setOnClickListener {
                    HapticHelper.tick(this@HandsFreeBubbleService)
                    AgentOrchestrator.stop()
                }
            }
            btnHudPause = pauseBtn
            actionsRow.addView(pauseBtn, LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(8) })
            actionsRow.addView(stopHudBtn, LinearLayout.LayoutParams(0, dp(34), 1f))
            addView(actionsRow)

            val p = newOverlayParams(0, dp(76)).apply {
                width = resources.displayMetrics.widthPixels - dp(32)
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                alpha = 0.94f
            }
            try { w.addView(this, p); card = this } catch (_: Exception) {}
        }
        mainHandler.removeCallbacks(hideCard)
        if (startedAt == 0L) { startedAt = System.currentTimeMillis(); history.clear(); stepNo = 0 }
        stepNo++
        history.add(step)
        while (history.size > 3) history.removeAt(0)
        val lines = history.mapIndexed { i, h -> if (i == history.lastIndex) "▶  $h" else "✓  $h" }.joinToString("\n")
        val planPreview = plan.lineSequence().take(3).joinToString("\n").take(140)
        val pauseTag = if (AgentOrchestrator.isPaused) " • ⏸ পজড" else ""
        tvCardBody?.text = "✦ ওস্তাদ$pauseTag  •  ধাপ $stepNo  •  ${elapsed()}s\n$planPreview\n\n$lines\n🎙 বলুন “পজ”, “থামো” বা নতুন নির্দেশনা"
        updatePauseButtonLabel()
        hud.visibility = View.VISIBLE
    }

    private var startedAt = 0L
    private var stepNo = 0
    private var lastAnswer = ""
    private val history = mutableListOf<String>()
    private fun elapsed() = (System.currentTimeMillis() - startedAt) / 1000

    private fun finishCard(badge: String) {
        if (startedAt == 0L) return
        val title = when (badge) {
            "DONE" -> "✅ কাজ শেষ"
            "CONFIRM" -> "❓ আপনার অনুমতি দরকার"
            "STOPPED" -> "⏹ থামানো হয়েছে"
            else -> "⚠️ কাজ শেষ হয়নি"
        }
        val body = if (badge == "STOPPED") "" else lastAnswer.take(220)
        tvCardBody?.text = "$title  •  $stepNo ধাপ  •  ${elapsed()}s\n$body".trim()
        startedAt = 0L
        lastAnswer = ""
        mainHandler.removeCallbacks(hideCard)
        mainHandler.postDelayed(hideCard, 6000)
    }

    // v11.4 — একই টেক্সট পরপর ২ বার এলে দ্বিতীয়বার TTS বাজবে না (ডুপ্লিকেট ভয়েস গার্ড)।
    @Volatile private var lastSpokenTtsText: String = ""
    @Volatile private var lastSpokenTtsAtMs: Long = 0L

    private fun speakAnswer(text: String) {
        val clean = text.trim()
        val now = System.currentTimeMillis()
        if (clean.isNotEmpty() && clean == lastSpokenTtsText && now - lastSpokenTtsAtMs < 8_000L) {
            busy = false
            if (voiceLoopOn) mainHandler.postDelayed({ resumeListening() }, 300)
            return
        }
        if (clean.isNotEmpty()) { lastSpokenTtsText = clean; lastSpokenTtsAtMs = now }
        bubbleOrb?.setSpeaking(true)
        if (panelOpen) holoHud?.pushState(speaking = true)
        val prefs = SecurePrefs(this)
        voicePlayer?.speak(
            text, prefs.getApiKeysList(), prefs.voiceEngine, prefs.voicePersona, prefs.language,
            onDone = {
                bubbleOrb?.setSpeaking(false)
                if (panelOpen) holoHud?.pushState(speaking = false)
                // v11.5 — ব্যাজ রিফ্রেশ: ঠিক কোন ইঞ্জিন চলল তা দেখাও
                if (panelOpen) updateTtsBadge()
                busy = false
                if (voiceLoopOn) mainHandler.postDelayed({ resumeListening() }, 450)
            }
        )
    }

    private fun updateTranslateToggleUi() {
        mainHandler.post {
            val dm = resources.displayMetrics
            btnLiveTranslateToggle?.apply {
                text = if (liveTranslateLoopOn) "🌐 BN⇄EN লুপ: চালু" else "🌐 BN⇄EN লুপ"
                background = GradientDrawable().apply {
                    cornerRadius = 24f * dm.density
                    setColor(Color.parseColor(if (liveTranslateLoopOn) "#0284C7" else "#1E293B"))
                }
            }
        }
    }

    private fun isMostlyBengali(text: String): Boolean {
        val bnCount = text.count { it in '\u0980'..'\u09FF' }
        val enCount = text.count { it in 'a'..'z' || it in 'A'..'Z' }
        return bnCount >= enCount
    }

    private fun runLiveVoiceTranslationLoop(spoken: String) {
        busy = true
        val isBn = isMostlyBengali(spoken)
        val targetLangName = if (isBn) "English" else "Bengali"
        val targetLocale = if (isBn) "en-US" else "bn-BD"
        val badge = if (isBn) "BN ➔ EN" else "EN ➔ BN"
        setPanelText(status = "🌐 লাইভ অনুবাদ ($badge)...", heard = spoken)
        Thread {
            val prefs = SecurePrefs(this)
            val keys = prefs.getApiKeysList()
            val translated = if (keys.isEmpty()) {
                "API Key সেট করা নেই — Settings থেকে Gemini API Key দিন।"
            } else {
                GeminiClient().translate(keys, prefs.model, spoken, targetLangName)
            }
            val splitCard = "[$badge]\nমূল: $spoken\nঅনুবাদ: $translated"
            mainHandler.post {
                setPanelText(status = "🌐 লাইভ $badge প্রস্তুত (লুপ চালু)", heard = spoken, answer = splitCard)
                showBubbleMessage("🌐 $translated")
                voicePlayer?.speak(
                    translated, keys, prefs.voiceEngine, prefs.voicePersona, targetLocale,
                    onDone = {
                        busy = false
                        if (voiceLoopOn) mainHandler.postDelayed({ resumeListening() }, 450)
                    }
                ) ?: run {
                    busy = false
                    if (voiceLoopOn) mainHandler.postDelayed({ resumeListening() }, 600)
                }
            }
        }.start()
    }

    private fun translateCurrentScreenOverlay() {
        val acc = AgentAccessibilityService.instance
        if (acc == null) {
            setPanelText(status = "⚠️ স্ক্রিন অনুবাদের জন্য Accessibility চালু করুন।")
            showBubbleMessage("⚠️ Accessibility চালু নেই")
            return
        }
        val (screenText, _) = acc.readCompactScreen()
        val trimmedScreen = screenText.trim().take(2400)
        if (trimmedScreen.isBlank()) {
            setPanelText(status = "👁️ স্ক্রিনে অনুবাদযোগ্য টেক্সট পাওয়া যায়নি।")
            return
        }
        val isBn = isMostlyBengali(trimmedScreen)
        val targetLangName = if (isBn) "English" else "Bengali"
        val badge = if (isBn) "স্ক্রিন BN ➔ EN" else "স্ক্রিন EN ➔ BN"
        setPanelText(status = "👁️ $badge অনুবাদ হচ্ছে...", answer = "অপেক্ষা করুন…")
        Thread {
            val prefs = SecurePrefs(this)
            val keys = prefs.getApiKeysList()
            val translated = if (keys.isEmpty()) {
                "API Key সেট করা নেই — Settings থেকে Gemini API Key দিন।"
            } else {
                GeminiClient().translate(keys, prefs.model, trimmedScreen, targetLangName)
            }
            mainHandler.post {
                setPanelText(status = "👁️ $badge সম্পূর্ণ", answer = translated)
                showBubbleMessage("👁️ ${translated.take(140)}")
            }
        }.start()
    }

    private fun stopVoiceLoopInternal() {
        voiceLoopOn = false
        busy = false
        stopOfflineMicInternal()
        try { speech?.stopListening() } catch (_: Exception) {}
        try { speech?.destroy() } catch (_: Exception) {}
        speech = null
        try { voicePlayer?.interrupt() } catch (_: Exception) {}
    }

    override fun onStateChanged(state: AgentState) {
        mainHandler.post {
            val symbol = when (state) {
                AgentState.LISTENING -> "🎙"
                AgentState.THINKING, AgentState.PLANNING -> "…"
                AgentState.EXECUTING, AgentState.VERIFYING -> "⚡"
                AgentState.WAITING_FOR_CONFIRMATION -> "?"
                AgentState.FAILED -> "!"
                else -> "✦"
            }
            val isActive = state != AgentState.IDLE
            bubbleOrb?.setSymbol(symbol, isActive)
        }
    }

    override fun onConfirmationRequired(token: String, reason: String, command: String) {
        pendingConfirmToken = token
        pendingConfirmCommand = command
        mainHandler.post {
            btnConfirmPending?.visibility = View.VISIBLE
            setPanelText(status = "❓ অনুমোদন দরকার: 'হ্যাঁ' বলুন বা বাটন চাপুন", answer = "$reason\n$command")
            if (panelOpen) holoHud?.pushState(confirmVisible = true, confirmReason = "$reason\n$command".take(120))
            showBubbleMessage("❓ $reason — অনুমোদন দিতে 'হ্যাঁ' বলুন")
        }
    }

    override fun onStatus(status: String, badge: String) {
        if (panelOpen) setPanelText(status = "✦ $status")
        if (badge in setOf("DONE", "FAIL", "ERROR", "STOPPED", "CONFIRM", "INCOMPLETE")) finishCard(badge)
        if (badge == "STOPPED" && !AgentOrchestrator.isRunning) {
            busy = false
            if (voiceLoopOn) mainHandler.postDelayed({ resumeListening() }, 500)
        }
    }

    override fun onLog(line: String) {
        val clean = line.removePrefix("[LOCAL] ").removePrefix(">>> ").removePrefix("<<< ").trim()
        if (clean.isNotBlank() && card?.visibility != View.VISIBLE) showBubbleMessage(clean.take(140))
    }

    override fun onAnswer(answer: String, autoSpeak: Boolean, askFollowUp: Boolean) {
        mainHandler.removeCallbacks(watchdog)
        lastAnswer = answer
        try { speech?.cancel() } catch (_: Exception) {}
        setPanelText(status = if (askFollowUp) "✅ সম্পন্ন — আরও বলুন" else "✅ সম্পন্ন", answer = answer)
        if (answer.isNotBlank()) showBubbleMessage(answer.take(200))
        if (answer.isNotBlank()) speakAnswer(answer)
        else { busy = false; if (voiceLoopOn) mainHandler.postDelayed({ resumeListening() }, 300) }
    }

    override fun onMetricsChanged() {}

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "ওস্তাদ হ্যান্ডস-ফ্রি", NotificationManager.IMPORTANCE_LOW)
            ch.description = "স্ক্রিনের উপর বাবলসহ হ্যান্ডস-ফ্রি ভয়েস এজেন্ট"
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(text: String): Notification {
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // v11.6 — রিকভারি বাটন: বাবল/প্যানেল কখনো ব্লক হলেও ইউজার নোটিফিকেশন থেকে
        // বাবল ফেরত আনতে পারবে, সরাসরি শুনতে শুরু করতে পারবে, বা পুরো মোড বন্ধ করতে পারবে।
        val reattachPi = PendingIntent.getService(
            this, 11,
            Intent(this, HandsFreeBubbleService::class.java).setAction(ACTION_REATTACH_BUBBLE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val listenPi = PendingIntent.getService(
            this, 12,
            Intent(this, HandsFreeBubbleService::class.java).setAction(ACTION_START_LISTEN),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopPi = PendingIntent.getService(
            this, 13,
            Intent(this, HandsFreeBubbleService::class.java).setAction(ACTION_STOP_ALL),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("ওস্তাদ হ্যান্ডস-ফ্রি")
            .setContentText(text)
            .setContentIntent(openApp)
            .addAction(0, "🎙 শুনুন", listenPi)
            .addAction(0, "🫧 বাবল আনো", reattachPi)
            .addAction(0, "⏹ বন্ধ", stopPi)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text + "\n\nবাবল না দেখা গেলে \"🫧 বাবল আনো\" চাপুন।"))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }
}