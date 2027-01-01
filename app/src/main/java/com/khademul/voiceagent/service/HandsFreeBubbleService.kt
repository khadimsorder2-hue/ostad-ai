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
class HandsFreeBubbleService : Service(), AgentOrchestrator.Listener {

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
            if (Settings.canDrawOverlays(this)) showBubble() else stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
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
                        voicePlayer?.interrupt()
                        togglePanel(params.x, params.y)
                    }
                    true
                }
                else -> false
            }
        }
        try { wm?.addView(root, params); bubbleRoot = root } catch (_: Exception) {}
    }

    private fun togglePanel(bx: Int, by: Int) {
        val w = wm ?: return
        if (panelOpen) {
            panelRoot?.visibility = View.GONE
            panelOpen = false
            if (voiceLoopOn) setPanelText(status = "প্যানেল বন্ধ — লুপ চলছে, শুধু বলুন।")
            return
        }
        if (panelRoot == null) buildPanel()
        val p = panelRoot ?: return
        p.visibility = View.VISIBLE
        if (p.parent == null) {
            val d = resources.displayMetrics.density
            val params = newOverlayParams(0, (20 * d).toInt()).apply {
                width = minOf(resources.displayMetrics.widthPixels - (24 * d).toInt(), (420 * d).toInt())
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            }
            try { w.addView(p, params) } catch (_: Exception) {}
        }
        panelOpen = true
    }

    private fun buildPanel() {
        val dm = resources.displayMetrics
        fun dp(v: Int) = (v * dm.density).toInt()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = 30f * dm.density
                orientation = GradientDrawable.Orientation.TL_BR
                colors = intArrayOf(Color.parseColor("#FA141B3A"), Color.parseColor("#FA070B18"))
                setStroke(dp(1), Color.parseColor("#806366F1"))
            }
            setPadding(dp(20), dp(14), dp(20), dp(18))
        }
        panel.addView(View(this).apply {
            background = GradientDrawable().apply { cornerRadius = 4f * dm.density; setColor(Color.parseColor("#475569")) }
        }, LinearLayout.LayoutParams(dp(40), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(8) })

        val titleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        titleRow.addView(TextView(this).apply {
            text = "✦ ওস্তাদ হ্যান্ডস-ফ্রি সহযোগী"
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#F1F5F9"))
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        titleRow.addView(Button(this).apply {
            text = "✕"; textSize = 12f
            setTextColor(Color.parseColor("#F87171"))
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { panelRoot?.visibility = View.GONE; panelOpen = false }
        }, LinearLayout.LayoutParams(dp(34), dp(30)))
        panel.addView(titleRow)

        // রেডিনেস স্ট্রিপ — অ্যাক্সেসিবিলিটি / ওভারলে / মাইক লাইভ স্ট্যাটাস (লাইট ভ্যারিয়েন্ট অ্যাপ চিপসহ প্যানেল)
        val readiness = TextView(this).apply {
            textSize = 11f
            val acc = AgentAccessibilityService.isConnected()
            val ovl = Settings.canDrawOverlays(this@HandsFreeBubbleService)
            val mic = hasMicPermission()
            text = "এজেন্ট পাওয়ার: অ্যাক্সেসিবিলিটি ${if (acc) "✓" else "✗"} · ওভারলে ${if (ovl) "✓" else "✗"} · মাইক ${if (mic) "✓" else "✗"}"
            setTextColor(Color.parseColor(if (acc && ovl && mic) "#34D399" else "#FBBF24"))
            setPadding(0, dp(6), 0, 0)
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
                Thread {
                    val ok = OfflineAsrEngine.downloadModel(this@HandsFreeBubbleService) { _, pct, _ ->
                        mainHandler.post { if (pct < 100) text = "⬇ $pct%" }
                    }
                    mainHandler.post {
                        isEnabled = true
                        if (ok) {
                            visibility = View.GONE
                            updateAsrBadge()
                            setPanelText(status = "⚡ অফলাইন মডেল রেডি — এখন ইন্টারনেট ছাড়াও শুনতে পারব!")
                        } else {
                            text = "⬇ আবার চেষ্টা"
                            setPanelText(status = "❌ মডেল ডাউনলোড হয়নি — ইন্টারনেট দেখে আবার চাপুন (রেজিউম হবে)।")
                        }
                    }
                }.start()
            }
        }
        asrRow.addView(btnAsr, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(28)))
        panel.addView(asrRow)
        mainHandler.post {
            updateAsrBadge()
            if (!OfflineAsrEngine.isModelReady(this@HandsFreeBubbleService)) btnAsr.visibility = View.VISIBLE
        }

        val tvStatus = TextView(this).apply {
            text = "🎙 শুনছি… বলুন"
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#22D3EE"))
            setPadding(0, dp(10), 0, dp(4))
        }
        panel.addView(tvStatus)

        val tvHeard = TextView(this).apply {
            text = ""
            textSize = 14f
            setTextColor(Color.WHITE)
            setPadding(0, dp(2), 0, dp(6))
        }
        panel.addView(tvHeard)

        val tvAnswer = TextView(this).apply {
            text = "ব্রাউজার, অ্যাপ, কল (SIM সহ), সেটিংস — সব বলা যাবে।\nযেমন: \"01XXXXXXXXX এই নম্বরটা SIM 1 থেকে call dao\""
            textSize = 12f
            setTextColor(Color.parseColor("#CBD5E1"))
            setMaxLines(6)
            setPadding(0, dp(2), 0, dp(10))
        }
        panel.addView(tvAnswer)

        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            "👁 স্ক্রিন বুঝিয়ে দাও" to "স্ক্রিনে কী আছে বলো",
            "☀️ ব্রিফিং" to "আজকের ব্রিফিং দাও",
            "🔔 নোটিফিকেশন" to "notification পড়ে শোনাও"
        ).forEach { (label, command) ->
            chips.addView(TextView(this).apply {
                text = label; textSize = 12f
                setTextColor(Color.parseColor("#E2E8F0"))
                setPadding(dp(14), dp(9), dp(14), dp(9))
                background = GradientDrawable().apply {
                    cornerRadius = 20f * dm.density
                    setColor(Color.parseColor("#1E293B")); setStroke(dp(1), Color.parseColor("#334155"))
                }
                setOnClickListener {
                    HapticHelper.tick(this@HandsFreeBubbleService)
                    AgentOrchestrator.start(this@HandsFreeBubbleService, command, origin = ExecutionOrigin.FLOATING_BUBBLE)
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        }
        panel.addView(android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(chips)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(6) })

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
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.WHITE)
            visibility = View.GONE
            background = GradientDrawable().apply { cornerRadius = 24f * dm.density; setColor(Color.parseColor("#059669")) }
            setOnClickListener {
                approvePendingConfirmation()
            }
        }
        panel.addView(confirmBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38)).apply { bottomMargin = dp(8) })
        btnConfirmPending = confirmBtn

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnListen = Button(this).apply {
            text = "🎙 শুনুন"; textSize = 12f; isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { cornerRadius = 30f * dm.density; setColor(Color.parseColor("#6C63FF")) }
            setOnClickListener {
                HapticHelper.tick(this@HandsFreeBubbleService)
                voicePlayer?.interrupt()
                startVoiceLoop("🎙 শুনছি… বলুন")
            }
        }
        val btnStop = Button(this).apply {
            text = "⏹ স্টপ"; textSize = 12f; isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { cornerRadius = 30f * dm.density; setColor(Color.parseColor("#E11D48")) }
            setOnClickListener {
                HapticHelper.tick(this@HandsFreeBubbleService)
                AgentOrchestrator.stop()
                stopVoiceLoopInternal()
                setPanelText(status = "⏹ লুপ স্টপ — \"শুনুন\" চেপে আবার শুরু করুন।", heard = "", answer = tvPanelAnswer?.text?.toString().orEmpty())
            }
        }
        btnRow.addView(btnListen, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(8) })
        btnRow.addView(btnStop, LinearLayout.LayoutParams(0, dp(48), 1f))
        panel.addView(btnRow)

        val translateRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        val btnLiveTrans = Button(this).apply {
            text = if (liveTranslateLoopOn) "🌐 BN⇄EN লুপ: চালু" else "🌐 BN⇄EN লুপ"
            textSize = 12f; isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                cornerRadius = 24f * dm.density
                setColor(Color.parseColor(if (liveTranslateLoopOn) "#0284C7" else "#1E293B"))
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
            background = GradientDrawable().apply {
                cornerRadius = 24f * dm.density
                setColor(Color.parseColor("#0F766E"))
            }
            setOnClickListener {
                HapticHelper.tick(this@HandsFreeBubbleService)
                translateCurrentScreenOverlay()
            }
        }
        translateRow.addView(btnLiveTrans, LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(6) })
        translateRow.addView(btnScreenTrans, LinearLayout.LayoutParams(0, dp(36), 1f))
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
        mainHandler.post { btnConfirmPending?.visibility = View.GONE }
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
            status?.let { tvPanelStatus?.text = it }
            heard?.let { tvPanelHeard?.text = it }
            answer?.let { tvPanelAnswer?.text = it }
        }
    }

    private fun removeViews() {
        mainHandler.removeCallbacksAndMessages(null)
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
            background = GradientDrawable().apply {
                cornerRadius = 26f * dm.density
                setColor(Color.parseColor("#E6141A29"))
            }
            setPadding((12 * dm.density).toInt(), (8 * dm.density).toInt(), (12 * dm.density).toInt(), (8 * dm.density).toInt())
        }
        val badge = TextView(this).apply {
            text = "✦"; textSize = 13f; setTextColor(Color.parseColor("#22D3EE"))
        }
        val tv = TextView(this).apply {
            textSize = 12f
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
        // অফলাইন রিকগনিশন মোড বিশ্লেষণ: auto = গুগল না থাকলে/অফলাইনে ডিভাইস-মডেল,
        // offline = সবসময় ডিভাইস-মডেল, google = শুধু গুগল।
        val mode = SecurePrefs(this).asrEngineMode
        val googleOk = SpeechRecognizer.isRecognitionAvailable(this)
        val offlineOk = OfflineAsrEngine.canUseOffline(this)
        val online = SystemControlHelper.isOnline(this)
        val wantOffline = when (mode) {
            SecurePrefs.ASR_MODE_OFFLINE -> true
            SecurePrefs.ASR_MODE_GOOGLE -> false
            else -> !googleOk || !online || offlineOk // auto: ডিভাইস-মডেল থাকলে সেটাই প্রায়োরিটি (দ্রুত, খরচ শূন্য)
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
        if (!googleOk) {
            setPanelText(status = if (OfflineAsrEngine.isModelReady(this))
                "রিকগনাইজার চালু করা যায়নি — অ্যাপ খুলে অফলাইন ভয়েস প্যাক আবার সেট করুন।"
            else "স্পিচ রিকগনিশন নেই — অ্যাপে গিয়ে Offline Voice Pack ডাউনলোড করুন।")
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
        tvAsrBadge?.text = when {
            offlineAsrActive -> "⚡ অফলাইন শোনা (ডিভাইস-মডেল)"
            OfflineAsrEngine.isModelReady(this) -> "✓ অফলাইন মডেল রেডি"
            else -> "☁ অনলাইন রিকগনিশন (অফলাইন মডেল নেই)"
        }
        tvAsrBadge?.setTextColor(
            Color.parseColor(if (offlineAsrActive) "#34D399" else "#94A3B8")
        )
    }

    private fun resumeListening() {
        if (!voiceLoopOn || (busy && !AgentOrchestrator.isRunning)) return
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, SecurePrefs(this@HandsFreeBubbleService).language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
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
        if (panelOpen) { panelRoot?.visibility = View.GONE; panelOpen = false }
        msgRoot?.visibility = View.GONE
        val hud = card ?: LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = 20f * d
                setColor(Color.parseColor("#EB0A1124"))
            }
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
                background = GradientDrawable().apply {
                    cornerRadius = 16f * d
                    setColor(Color.parseColor("#334155"))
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
                background = GradientDrawable().apply {
                    cornerRadius = 16f * d
                    setColor(Color.parseColor("#E11D48"))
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

    private fun speakAnswer(text: String) {
        val prefs = SecurePrefs(this)
        voicePlayer?.speak(
            text, prefs.getApiKeysList(), prefs.voiceEngine, prefs.voicePersona, prefs.language,
            onDone = {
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
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("ওস্তাদ হ্যান্ডস-ফ্রি")
            .setContentText(text)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }
}
