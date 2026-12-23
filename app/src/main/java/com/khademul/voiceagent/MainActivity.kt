package com.khademul.voiceagent

import android.Manifest
import android.app.Activity
import androidx.appcompat.app.AlertDialog
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.speech.RecognizerIntent
import android.view.View
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.khademul.voiceagent.agent.AgentState
import com.khademul.voiceagent.agent.ExecutionOrigin
import androidx.core.app.ActivityCompat
import com.khademul.voiceagent.agent.ExecutionPlan
import com.khademul.voiceagent.agent.PermissionPreFlightChecker
import com.khademul.voiceagent.service.AgentAccessibilityService
import com.khademul.voiceagent.service.AgentNotificationListener
import com.khademul.voiceagent.client.GeminiClient
import com.khademul.voiceagent.service.AgentOrchestrator
import com.khademul.voiceagent.service.FloatingOstadBubble
import com.khademul.voiceagent.assistant.OstadVoiceInteractionService
import com.khademul.voiceagent.service.HandsFreeBubbleService
import com.khademul.voiceagent.service.OstadWakeWordService
import com.khademul.voiceagent.storage.LocalMemoryDb
import com.khademul.voiceagent.storage.SecurePrefs
import com.khademul.voiceagent.ui.OstadVoiceOrbView
import com.khademul.voiceagent.util.AppUpdateManager
import com.khademul.voiceagent.util.DiagnosticDoctor
import com.khademul.voiceagent.util.EntityDetector
import com.khademul.voiceagent.util.GoalPlanner
import com.khademul.voiceagent.util.HapticHelper
import com.khademul.voiceagent.util.OfflinePackManager
import com.khademul.voiceagent.util.SensitiveActionGuard
import com.khademul.voiceagent.util.SystemControlHelper
import com.khademul.voiceagent.voice.VoicePlayer

class MainActivity : AppCompatActivity(), AgentOrchestrator.Listener {
    private lateinit var prefs: SecurePrefs
    private lateinit var memoryDb: LocalMemoryDb
    private lateinit var voicePlayer: VoicePlayer
    private var bubble: FloatingOstadBubble? = null

    private lateinit var rootContainer: View
    private lateinit var voiceOrbView: OstadVoiceOrbView
    private lateinit var tvLiveBadge: TextView
    private lateinit var tvAgentStatus: TextView
    private lateinit var tvAnswer: TextView
    private lateinit var tvLogs: TextView
    private lateinit var tvPermStatus: TextView
    private lateinit var tvHabitSuggestion: TextView
    private lateinit var etCommand: EditText
    private lateinit var cardOfflinePackBanner: View
    private lateinit var tvOfflinePackMsg: TextView

    private lateinit var tabHome: View
    private lateinit var tabWebHub: View
    private lateinit var tabAuto: View
    private lateinit var tabSettings: View
    private lateinit var btnTabHome: View
    private lateinit var btnTabWeb: View
    private lateinit var btnTabAuto: View
    private lateinit var btnTabSettings: View

    private val logLines = ArrayDeque<String>()
    private var isBanglaTtsReady = false
    private var pinUnlocked = false
    private var checkedCheckpointOnce = false

    private val voiceLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) {
                val finalCmd = if (prefs.interpreterModeEnabled) {
                    "Translate this smoothly between Bangla and English: $spoken"
                } else spoken
                etCommand.setText(finalCmd)
                runCommandWithGuard(finalCmd, ExecutionOrigin.VOICE)
            }
        } else {
            voiceOrbView.setState(OstadVoiceOrbView.OrbState.IDLE)
        }
    }

    private val permsLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        updatePermissionStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = SecurePrefs(this)
        memoryDb = LocalMemoryDb.getInstance(this)
        voicePlayer = VoicePlayer(this)

        if (prefs.lockscreenWakeEnabled) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                setShowWhenLocked(true)
                setTurnScreenOn(true)
            } else {
                @Suppress("DEPRECATION")
                window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
            }
        }

        setContentView(R.layout.activity_main)
        bindViews()
        applyOledTheme()
        voiceOrbView.setReducedMotion(prefs.reducedMotionEnabled)
        setupTabs()
        setupQuickPalette()
        setupWebHub()
        setupAgentTab()
        setupSettingsTab()
        AgentOrchestrator.addListener(this)
        checkOfflinePacksQuietly()
        updateHabitChip()
        updateGlanceStats()
        updatePermissionStatus()

        if (prefs.appPinCode.length == 4 && !pinUnlocked) {
            showPinLockDialog()
        } else {
            pinUnlocked = true
        }

        addPermissionButton()
        handleIncomingIntent(intent)
        handleAssist(intent)
        checkForAppUpdateQuietly()
    }

    private fun handleAssist(i: Intent?) {
        if (!pinUnlocked) return
        if (i?.action == Intent.ACTION_ASSIST || i?.action == Intent.ACTION_VOICE_COMMAND ||
            i?.action == Intent.ACTION_SEARCH_LONG_PRESS || i?.getBooleanExtra("ostad_start_voice", false) == true
        ) {
            window.decorView.post { startVoiceInput() }
        }
    }

    private fun addPermissionButton() {
        val d = resources.displayMetrics.density
        val b = Button(this).apply {
            text = "⚙ Permissions"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 30 * d
                setColor(0xFF6C5CE7.toInt())
            }
            setPadding((16 * d).toInt(), 0, (16 * d).toInt(), 0)
            setOnClickListener { startActivity(Intent(this@MainActivity, PermissionCenterActivity::class.java)) }
        }
        val studioBtn = Button(this).apply {
            text = "✦ Studio v10"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 30 * d
                setColor(0xFF0EA5E9.toInt())
            }
            setPadding((14 * d).toInt(), 0, (14 * d).toInt(), 0)
            setOnClickListener { startActivity(Intent(this@MainActivity, OstadStudioActivity::class.java)) }
        }
        addContentView(
            studioBtn,
            android.widget.FrameLayout.LayoutParams(-2, (44 * d).toInt(), android.view.Gravity.BOTTOM or android.view.Gravity.START).apply {
                setMargins((16 * d).toInt(), 0, 0, (96 * d).toInt())
            }
        )
        addContentView(
            b,
            android.widget.FrameLayout.LayoutParams(-2, (44 * d).toInt(), android.view.Gravity.BOTTOM or android.view.Gravity.END).apply {
                setMargins(0, 0, (16 * d).toInt(), (96 * d).toInt())
            }
        )
        val updateBtn = Button(this).apply {
            text = "⬆ Update"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 30 * d
                setColor(0xFF10B981.toInt())
            }
            setPadding((14 * d).toInt(), 0, (14 * d).toInt(), 0)
            setOnClickListener { startActivity(Intent(this@MainActivity, UpdateCenterActivity::class.java)) }
        }
        addContentView(
            updateBtn,
            android.widget.FrameLayout.LayoutParams(-2, (44 * d).toInt(), android.view.Gravity.BOTTOM or android.view.Gravity.END).apply {
                setMargins(0, 0, (16 * d).toInt(), (148 * d).toInt())
            }
        )
    }

    /** স্টার্টআপে চুপচাপ নতুন রিলিজ চেক — পেলে বাংলা ডায়ালগে জানায়। */
    private fun checkForAppUpdateQuietly() {
        Thread {
            val info = AppUpdateManager.checkForUpdate()
            if (info == null) return@Thread
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                AlertDialog.Builder(this)
                    .setTitle("🎉 ওস্তাদের নতুন আপডেট এসেছে (v${info.versionName})")
                    .setMessage(
                        "নতুন ভার্সন: v${info.versionName} (বিল্ড ${info.versionCode})\n" +
                            "বর্তমান: v${AppUpdateManager.currentVersionName()} (বিল্ড ${AppUpdateManager.currentVersionCode()})\n" +
                            "সাইজ: ${info.sizeMbText()}\n\n${info.changelog.take(600)}"
                    )
                    .setPositiveButton("⬇ আপডেট দেখুন") { _, _ ->
                        startActivity(Intent(this, UpdateCenterActivity::class.java))
                    }
                    .setNegativeButton("পরে", null)
                    .show()
            }
        }.start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
        handleAssist(intent)
    }

    override fun onResume() {
        super.onResume()
        updatePermissionStatus()
        updateHabitChip()
        updateGlanceStats()
        voiceOrbView.setReducedMotion(prefs.reducedMotionEnabled)
        val online = SystemControlHelper.isOnline(this)
        tvLiveBadge.text = if (online) "● ONLINE" else "● OFFLINE"
        tvLiveBadge.setTextColor(Color.parseColor(if (online) "#22D3EE" else "#F59E0B"))
        if (!online && !AgentOrchestrator.isRunning) voiceOrbView.setState(OstadVoiceOrbView.OrbState.OFFLINE)
        checkClipboardSmartHint()
        if (pinUnlocked && !checkedCheckpointOnce) {
            checkedCheckpointOnce = true
            checkPendingCheckpoint()
        }
        PermissionPreFlightChecker.consumeIfReady(this)?.let { resumed ->
            onLog("[PREFLIGHT] পারমিশন পাওয়া গেছে — অটো-রিজিউম: ${resumed.command}")
            Toast.makeText(this, "✓ পারমিশন প্রস্তুত — কাজ অটো চালু হচ্ছে", Toast.LENGTH_SHORT).show()
            AgentOrchestrator.start(this, resumed.command, origin = resumed.origin)
        }
    }

    override fun onDestroy() {
        AgentOrchestrator.removeListener(this)
        try { bubble?.hide() } catch (_: Exception) {}
        bubble = null
        voicePlayer.release()
        super.onDestroy()
    }

    private fun checkPendingCheckpoint() {
        val cp = memoryDb.getLatestPendingCheckpoint() ?: return
        val (taskId, planJson) = cp
        val plan = ExecutionPlan.fromJson(planJson) ?: return
        if (!plan.canSafelyAutoResume()) return
        AlertDialog.Builder(this)
            .setTitle("অসমাপ্ত কাজ পুনরায় শুরু করবেন?")
            .setMessage("আগের কাজ: ${plan.objective}\nসম্পন্ন ধাপ: ${plan.completedCount()}/${plan.steps.size}")
            .setPositiveButton("চালান") { _, _ ->
                etCommand.setText(plan.objective)
                runCommandWithGuard(plan.objective, ExecutionOrigin.MAIN_UI)
            }
            .setNegativeButton("বাদ দিন") { _, _ ->
                memoryDb.clearCheckpoint(taskId)
            }
            .show()
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        voiceOrbView = findViewById(R.id.voiceOrbView)
        tvLiveBadge = findViewById(R.id.tvLiveBadge)
        tvAgentStatus = findViewById(R.id.tvAgentStatus)
        tvAnswer = findViewById(R.id.tvAnswer)
        tvLogs = findViewById(R.id.tvLogs)
        findViewById<TextView>(R.id.btnToggleLogs)?.setOnClickListener { btn ->
            val show = tvLogs.visibility != View.VISIBLE
            tvLogs.visibility = if (show) View.VISIBLE else View.GONE
            (btn as TextView).text = if (show) "Hide Details ▴" else "Show Details ▾"
        }
        tvPermStatus = findViewById(R.id.tvPermStatus)
        tvHabitSuggestion = findViewById(R.id.tvHabitSuggestion)
        etCommand = findViewById(R.id.etCommand)
        cardOfflinePackBanner = findViewById(R.id.cardOfflinePackBanner)
        tvOfflinePackMsg = findViewById(R.id.tvOfflinePackMsg)

        tabHome = findViewById(R.id.tabHome)
        tabWebHub = findViewById(R.id.tabWebHub)
        tabAuto = findViewById(R.id.tabAuto)
        tabSettings = findViewById(R.id.tabSettings)
        btnTabHome = findViewById(R.id.btnTabHome)
        btnTabWeb = findViewById(R.id.btnTabWeb)
        btnTabAuto = findViewById(R.id.btnTabAuto)
        btnTabSettings = findViewById(R.id.btnTabSettings)

        voiceOrbView.setOnClickListener {
            HapticHelper.tick(this)
            startVoiceInput()
        }
        findViewById<Button>(R.id.btnVoice).setOnClickListener {
            HapticHelper.tick(this)
            startVoiceInput()
        }
        findViewById<Button>(R.id.btnRun).setOnClickListener {
            val cmd = etCommand.text.toString().trim()
            if (cmd.isNotEmpty()) {
                HapticHelper.tick(this)
                voicePlayer.interrupt()
                runCommandWithGuard(cmd, ExecutionOrigin.MAIN_UI)
            }
        }
        findViewById<Button>(R.id.btnStop).setOnClickListener {
            HapticHelper.tick(this)
            AgentOrchestrator.stop()
            voicePlayer.interrupt()
            voiceOrbView.setState(OstadVoiceOrbView.OrbState.IDLE)
            tvAgentStatus.text = "Stopped"
        }
        findViewById<Button>(R.id.btnPlayAnswer).setOnClickListener {
            HapticHelper.tick(this)
            voiceOrbView.setState(OstadVoiceOrbView.OrbState.SPEAKING)
            voicePlayer.speak(
                tvAnswer.text.toString(),
                prefs.getApiKeysList(),
                prefs.voiceEngine,
                prefs.voicePersona,
                prefs.language,
                onDone = { runOnUiThread { voiceOrbView.setState(OstadVoiceOrbView.OrbState.IDLE) } }
            )
        }
        findViewById<Button>(R.id.btnStopAudio).setOnClickListener {
            voicePlayer.interrupt()
            voiceOrbView.setState(OstadVoiceOrbView.OrbState.IDLE)
        }
        findViewById<Button>(R.id.btnUndo).setOnClickListener {
            HapticHelper.tick(this)
            runCommandWithGuard("undo", ExecutionOrigin.MAIN_UI)
        }
        findViewById<Button>(R.id.btnInterpreter).setOnClickListener {
            prefs.interpreterModeEnabled = !prefs.interpreterModeEnabled
            val state = if (prefs.interpreterModeEnabled) "ON" else "OFF"
            Toast.makeText(this, "Live Interpreter (BN↔EN): $state", Toast.LENGTH_SHORT).show()
            it.alpha = if (prefs.interpreterModeEnabled) 1.0f else 0.7f
        }
        findViewById<Button>(R.id.btnDownloadVoicePack).setOnClickListener {
            OfflinePackManager.openTtsVoicePackDownloader(this)
        }
    }

    private fun setupTabs() {
        val tvHome = findViewById<TextView>(R.id.tvNavHome)
        val tvWeb = findViewById<TextView>(R.id.tvNavWeb)
        val tvAuto = findViewById<TextView>(R.id.tvNavAuto)
        val tvKeys = findViewById<TextView>(R.id.tvNavSettings)
        fun show(active: View, tabView: View, activeTv: TextView) {
            listOf(tabHome, tabWebHub, tabAuto, tabSettings).forEach { it.visibility = if (it === active) View.VISIBLE else View.GONE }
            listOf(btnTabHome, btnTabWeb, btnTabAuto, btnTabSettings).forEach {
                it.setBackgroundResource(if (it === tabView) R.drawable.bg_nav_active else 0)
            }
            listOf(tvHome, tvWeb, tvAuto, tvKeys).forEach {
                it.setTextColor(Color.parseColor(if (it === activeTv) "#22D3EE" else "#94A3B8"))
            }
            HapticHelper.tick(this)
        }
        btnTabHome.setOnClickListener { show(tabHome, btnTabHome, tvHome) }
        btnTabWeb.setOnClickListener { show(tabWebHub, btnTabWeb, tvWeb) }
        btnTabAuto.setOnClickListener { show(tabAuto, btnTabAuto, tvAuto) }
        btnTabSettings.setOnClickListener { show(tabSettings, btnTabSettings, tvKeys) }
    }

    private fun setupQuickPalette() {
        findViewById<View>(R.id.btnQuickBriefing).setOnClickListener { HapticHelper.tick(this); FeatureHubActivity.launch(this, FeatureHubActivity.FEAT_BRIEFING) }
        findViewById<View>(R.id.btnQuickExpense).setOnClickListener { HapticHelper.tick(this); FeatureHubActivity.launch(this, FeatureHubActivity.FEAT_EXPENSE) }
        findViewById<View>(R.id.btnQuickFocus).setOnClickListener { HapticHelper.tick(this); FeatureHubActivity.launch(this, FeatureHubActivity.FEAT_FOCUS) }
        findViewById<View>(R.id.btnQuickDoctor).setOnClickListener { HapticHelper.tick(this); FeatureHubActivity.launch(this, FeatureHubActivity.FEAT_DOCTOR) }
        findViewById<View>(R.id.btnQuickSleep).setOnClickListener { HapticHelper.tick(this); FeatureHubActivity.launch(this, FeatureHubActivity.FEAT_SLEEP) }
        findViewById<View>(R.id.btnQuickTorch).setOnClickListener { HapticHelper.tick(this); runCommandWithGuard("টর্চ অন") }
        findViewById<View>(R.id.btnQuickQueue).setOnClickListener { HapticHelper.tick(this); FeatureHubActivity.launch(this, FeatureHubActivity.FEAT_QUEUE) }
        findViewById<View>(R.id.tileVoicePack).setOnClickListener { HapticHelper.tick(this); FeatureHubActivity.launch(this, FeatureHubActivity.FEAT_VOICEPACK) }
        findViewById<View>(R.id.tileReplay).setOnClickListener { HapticHelper.tick(this); FeatureHubActivity.launch(this, FeatureHubActivity.FEAT_REPLAY) }
        findViewById<View>(R.id.tileInterpreter).setOnClickListener {
            HapticHelper.tick(this)
            prefs.interpreterModeEnabled = true
            startActivity(Intent(this, AiChatActivity::class.java).apply {
                putExtra(AiChatActivity.EXTRA_OPEN_MODE, AiChatActivity.MODE_TRANSLATE)
            })
        }
        findViewById<View>(R.id.tileDigest).setOnClickListener { HapticHelper.tick(this); FeatureHubActivity.launch(this, FeatureHubActivity.FEAT_DIGEST) }
        findViewById<View>(R.id.tileIce).setOnClickListener { HapticHelper.tick(this); FeatureHubActivity.launch(this, FeatureHubActivity.FEAT_ICE) }
        findViewById<View>(R.id.tileHandsFree).setOnClickListener { HapticHelper.tick(this); FeatureHubActivity.launch(this, FeatureHubActivity.FEAT_HANDSFREE) }
        findViewById<View>(R.id.tileAiChat).setOnClickListener {
            HapticHelper.tick(this)
            startActivity(Intent(this, AiChatActivity::class.java))
        }
        findViewById<View>(R.id.tileTranslator).setOnClickListener {
            HapticHelper.tick(this)
            startActivity(Intent(this, AiChatActivity::class.java).apply {
                putExtra(AiChatActivity.EXTRA_OPEN_MODE, AiChatActivity.MODE_TRANSLATE)
            })
        }
        findViewById<View>(R.id.tileVision).setOnClickListener {
            HapticHelper.tick(this)
            startActivity(Intent(this, AiChatActivity::class.java).apply {
                putExtra(AiChatActivity.EXTRA_OPEN_MODE, AiChatActivity.MODE_CHAT)
                putExtra("AUTO_VISION", true)
            })
        }
    }

    private fun setupWebHub() {
        fun openWeb(url: String, title: String) {
            startActivity(Intent(this, WebHubActivity::class.java).apply {
                putExtra("TARGET_URL", url)
                putExtra("TARGET_TITLE", title)
            })
        }
        findViewById<Button>(R.id.btnOpenGeminiWeb).setOnClickListener { openWeb("https://gemini.google.com", "Gemini Pro Web") }
        findViewById<Button>(R.id.btnOpenFacebookWeb).setOnClickListener { openWeb("https://m.facebook.com", "Facebook") }
        findViewById<Button>(R.id.btnOpenInstagramWeb).setOnClickListener { openWeb("https://www.instagram.com", "Instagram") }
    }

    private fun setupAgentTab() {
        val etSearch = findViewById<EditText>(R.id.etSearchMemory)
        val tvSearch = findViewById<TextView>(R.id.tvSearchResults)
        findViewById<Button>(R.id.btnSearchMemory).setOnClickListener {
            val q = etSearch.text.toString().trim()
            if (q.isNotEmpty()) {
                tvSearch.text = memoryDb.searchAll(q)
                tvSearch.visibility = View.VISIBLE
            }
        }

        findViewById<Button>(R.id.btnEnableAccessibility).setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        findViewById<Button>(R.id.btnEnableOverlay).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        }
        findViewById<Button>(R.id.btnEnableNotif).setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        findViewById<Button>(R.id.btnSpecialPerms).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")))
            }
        }
        findViewById<Button>(R.id.btnGrantAll).setOnClickListener {
            val list = mutableListOf(
                Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_CONTACTS,
                Manifest.permission.CALL_PHONE, Manifest.permission.SEND_SMS,
                Manifest.permission.READ_SMS, Manifest.permission.READ_CALL_LOG
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) list.add(Manifest.permission.POST_NOTIFICATIONS)
            permsLauncher.launch(list.toTypedArray())
        }
        findViewById<Button>(R.id.btnBatteryIgnore).setOnClickListener {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                try {
                    startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
                } catch (_: Exception) {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            }
        }

        findViewById<Button>(R.id.btnCheckOfflinePacks).setOnClickListener {
            OfflinePackManager.checkOfflinePacks(this) { status ->
                runOnUiThread {
                    isBanglaTtsReady = status.banglaTtsReady
                    tvOfflinePackMsg.text = status.summary
                    cardOfflinePackBanner.visibility = if (status.banglaTtsReady) View.GONE else View.VISIBLE
                    AlertDialog.Builder(this)
                        .setTitle("Offline Voice Pack")
                        .setMessage(status.summary)
                        .setPositiveButton("Google Voice Pack") { _, _ -> OfflinePackManager.openTtsVoicePackDownloader(this) }
                        .setNeutralButton("Speech Services") { _, _ -> OfflinePackManager.openGoogleSpeechOfflineDownload(this) }
                        .setNegativeButton("Close", null).show()
                }
            }
        }
        findViewById<Button>(R.id.btnReplayLastTask).setOnClickListener {
            val last = memoryDb.getLastReplayableTask()
            if (last.isNullOrBlank()) Toast.makeText(this, "রিপ্লে করার মতো আগের কাজ নেই", Toast.LENGTH_SHORT).show()
            else { etCommand.setText(last); runCommandWithGuard(last) }
        }
        findViewById<Button>(R.id.btnRunDoctor).setOnClickListener { showDoctorDialog() }

        bindSwitch(R.id.swConversationMode, prefs.conversationMode) { prefs.conversationMode = it }
        bindSwitch(R.id.swHandsFreeBubble, prefs.handsFreeBubbleEnabled || HandsFreeBubbleService.isRunning(this)) {
            prefs.handsFreeBubbleEnabled = it
            val sw = findViewById<Switch>(R.id.swHandsFreeBubble)
            if (it) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(this)) {
                    sw.isChecked = false
                    prefs.handsFreeBubbleEnabled = false
                    Toast.makeText(this, "প্রথমে \"অন্যান্য অ্যাপের উপরে আঁকার\" অনুমতি দিন, তারপর আবার চালু করুন।", Toast.LENGTH_LONG).show()
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } else {
                    HandsFreeBubbleService.start(this)
                    Toast.makeText(this, "🫧 হ্যান্ডস-ফ্রি বাবল চালু — স্ক্রিনের বাবলে ট্যাপ করে বলুন!", Toast.LENGTH_LONG).show()
                }
            } else {
                HandsFreeBubbleService.stop(this)
            }
        }
        bindSwitch(R.id.swFloatingBubble, prefs.floatingBubbleEnabled) {
            prefs.floatingBubbleEnabled = it
            if (it) { bubble = FloatingOstadBubble(this).also { b -> b.show() } } else { bubble?.hide(); bubble = null }
        }
        bindSwitch(R.id.swWakeWord, prefs.wakeWordEnabled) {
            prefs.wakeWordEnabled = it
            if (it) OstadWakeWordService.start(this) else OstadWakeWordService.stop(this)
        }
        bindSwitch(R.id.swLockscreenWake, prefs.lockscreenWakeEnabled) { prefs.lockscreenWakeEnabled = it }
        bindSwitch(R.id.swCallAnnouncer, prefs.callAnnouncerEnabled) { prefs.callAnnouncerEnabled = it }
        bindSwitch(R.id.swScreenVision, prefs.screenVisionEnabled) { prefs.screenVisionEnabled = it }
        bindSwitch(R.id.swAutoSpeak, prefs.autoSpeakEnabled) { prefs.autoSpeakEnabled = it }
        bindSwitch(R.id.swConfirmBeforeSend, prefs.confirmBeforeSend) { prefs.confirmBeforeSend = it }
        bindSwitch(R.id.swDryRunPreview, prefs.dryRunPreviewEnabled) { prefs.dryRunPreviewEnabled = it }
        bindSwitch(R.id.swBatteryRule, prefs.autoBatterySaverRule) { prefs.autoBatterySaverRule = it }
        bindSwitch(R.id.swChargerRule, prefs.chargerAlertRule) { prefs.chargerAlertRule = it }
        bindSwitch(R.id.swOledBlack, prefs.oledBlackMode) { prefs.oledBlackMode = it; applyOledTheme() }
        bindSwitch(R.id.swHaptic, prefs.hapticEnabled) { prefs.hapticEnabled = it }

        findViewById<Button>(R.id.btnExportBackup).setOnClickListener {
            Toast.makeText(this, memoryDb.exportBackupJson(this), Toast.LENGTH_LONG).show()
        }
        findViewById<Button>(R.id.btnRestoreBackup).setOnClickListener {
            Toast.makeText(this, memoryDb.restoreBackupJson(this), Toast.LENGTH_LONG).show()
        }
        findViewById<Button>(R.id.btnClearMemory).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("সব মেমরি মুছে ফেলবেন?")
                .setMessage("টাস্ক হিস্ট্রি, দীর্ঘমেয়াদী মেমরি, ভয়েস হিস্ট্রি এবং রিসার্চ নোট সব মুছে যাবে।")
                .setPositiveButton("হ্যাঁ, মুছুন") { _, _ ->
                    memoryDb.clearAll()
                    updateGlanceStats()
                    Toast.makeText(this, "All local memory cleared.", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("বাতিল", null)
                .show()
        }
    }

    private fun setupSettingsTab() {
        val etApiKeys = findViewById<EditText>(R.id.etApiKeys)
        val spModel = findViewById<Spinner>(R.id.spModel)
        val spLanguage = findViewById<Spinner>(R.id.spLanguage)
        val spVoiceEngine = findViewById<Spinner>(R.id.spVoiceEngine)
        val spVoicePersona = findViewById<Spinner>(R.id.spVoicePersona)
        val etSosContact = findViewById<EditText>(R.id.etSosContact)
        val etIceInfo = findViewById<EditText>(R.id.etIceInfo)
        val etVipContacts = findViewById<EditText>(R.id.etVipContacts)
        val etVoiceMacros = findViewById<EditText>(R.id.etVoiceMacros)
        val etAppPin = findViewById<EditText>(R.id.etAppPin)
        val etPersonality = findViewById<EditText>(R.id.etPersonality)

        val models = listOf("gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-4-hydrogen", "gemini-3.1-flash-lite")
        val langs = listOf("bn-BD", "en-US")
        val vEngines = listOf(SecurePrefs.VOICE_ENGINE_GEMINI_LITE, SecurePrefs.VOICE_ENGINE_GEMINI_PRO, SecurePrefs.VOICE_ENGINE_DEVICE, SecurePrefs.VOICE_ENGINE_BUNDLED)
        val vEngineLabels = listOf("🤖 Gemini Voice (Lite)", "🤖 Gemini Voice (Pro)", "📱 Device TTS", "🎧 অ্যাপের নিজস্ব অফলাইন TTS")
        val vPersonas = listOf(SecurePrefs.PERSONA_CALM_GIRL, SecurePrefs.PERSONA_CALM_BOY)

        spModel.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, models)
        spLanguage.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, langs)
        spVoiceEngine.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, vEngineLabels)
        spVoicePersona.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, vPersonas)

        etApiKeys.setText(prefs.getApiKeysRaw())
        spModel.setSelection(models.indexOf(prefs.model).coerceAtLeast(0))
        spLanguage.setSelection(langs.indexOf(prefs.language).coerceAtLeast(0))
        spVoiceEngine.setSelection(vEngines.indexOf(prefs.voiceEngine).coerceAtLeast(0))
        spVoicePersona.setSelection(vPersonas.indexOf(prefs.voicePersona).coerceAtLeast(0))
        etSosContact.setText(prefs.sosContact)
        etIceInfo.setText(prefs.iceEmergencyInfo)
        etVipContacts.setText(prefs.vipContactsRaw)
        etVoiceMacros.setText(prefs.voiceMacrosRaw)
        etAppPin.setText(prefs.appPinCode)
        etPersonality.setText(prefs.customPersonality)

        findViewById<Button>(R.id.btnSaveSettings).setOnClickListener {
            prefs.saveApiKeysRaw(etApiKeys.text.toString())
            prefs.model = models[spModel.selectedItemPosition]
            prefs.language = langs[spLanguage.selectedItemPosition]
            prefs.voiceEngine = vEngines[spVoiceEngine.selectedItemPosition]
            prefs.voicePersona = vPersonas[spVoicePersona.selectedItemPosition]
            prefs.sosContact = etSosContact.text.toString()
            prefs.iceEmergencyInfo = etIceInfo.text.toString()
            prefs.vipContactsRaw = etVipContacts.text.toString()
            prefs.voiceMacrosRaw = etVoiceMacros.text.toString()
            prefs.appPinCode = etAppPin.text.toString()
            prefs.customPersonality = etPersonality.text.toString()
            GeminiClient.clearModelCache()
            renderApiKeyCards()
            HapticHelper.confirm(this)
            updateGlanceStats()
            Toast.makeText(this, "Encrypted settings saved (${prefs.getApiKeysList().size} keys)!", Toast.LENGTH_SHORT).show()
        }

        renderApiKeyCards()
        findViewById<Button>(R.id.btnAddApiKey).setOnClickListener {
            val etNewKey = EditText(this).apply {
                hint = "Gemini API Key পেস্ট করুন (AIza...)"
                setSingleLine(true)
            }
            AlertDialog.Builder(this)
                .setTitle("＋ নতুন Gemini API Key যোগ করুন")
                .setMessage("একাধিক Key যোগ করলে Key #1-এর সব ফ্রি মডেল শেষ হলে অটোমেটিক Key #2, তারপর Key #3 চলবে।")
                .setView(etNewKey)
                .setPositiveButton("যোগ করুন") { _, _ ->
                    val newKey = etNewKey.text.toString().trim()
                    if (newKey.length >= 10) {
                        val existing = prefs.getApiKeysList().toMutableList()
                        if (!existing.contains(newKey)) existing.add(newKey)
                        val joined = existing.joinToString("\n")
                        prefs.saveApiKeysRaw(joined)
                        etApiKeys.setText(joined)
                        GeminiClient.clearModelCache()
                        renderApiKeyCards()
                        updateGlanceStats()
                        HapticHelper.confirm(this)
                        Toast.makeText(this, "API Key #${existing.size} যোগ হয়েছে!", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "সঠিক API Key দিন", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("বাতিল", null)
                .show()
        }

        findViewById<Button>(R.id.btnFetchFreeModels).setOnClickListener {
            val keys = prefs.getApiKeysList()
            val tvStatus = findViewById<TextView>(R.id.tvFetchedModelsStatus)
            if (keys.isEmpty()) {
                tvStatus.text = "⚠️ আগে কমপক্ষে ১টি API Key যোগ করুন।"
                return@setOnClickListener
            }
            tvStatus.text = "⏳ Key #1 থেকে সব available ফ্রি মডেল ফেচ হচ্ছে..."
            Thread {
                val found = GeminiClient.fetchAvailableModels(keys.first(), prefs.model, forceRefresh = true)
                runOnUiThread {
                    tvStatus.text = "✓ ${found.size}টি মডেল রেডি (Key #1 → #${keys.size}): " + found.take(6).joinToString(" → ")
                    HapticHelper.confirm(this)
                }
            }.start()
        }
    }

    private fun renderApiKeyCards() {
        val box = findViewById<LinearLayout>(R.id.llApiKeyCards) ?: return
        box.removeAllViews()
        val keys = prefs.getApiKeysList()
        if (keys.isEmpty()) {
            box.addView(TextView(this).apply {
                text = "কোনো API Key যোগ করা নেই — উপরের '＋ Add Key' বাটনে ট্যাপ করুন।"
                textSize = 11.5f
                setTextColor(Color.parseColor("#64748B"))
                setPadding(0, 4, 0, 4)
            })
            return
        }
        val d = resources.displayMetrics.density
        keys.forEachIndexed { idx, k ->
            val masked = if (k.length > 10) "${k.take(6)}••••••${k.takeLast(4)}" else "••••••"
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_stat_tile)
                setPadding((12 * d).toInt(), (8 * d).toInt(), (8 * d).toInt(), (8 * d).toInt())
            }
            row.addView(TextView(this).apply {
                text = "Key #${idx + 1}   •   $masked"
                textSize = 12.5f
                setTextColor(Color.parseColor("#F8FAFC"))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Button(this).apply {
                text = "✕"
                setTextColor(Color.parseColor("#FB7185"))
                setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener {
                    val updated = prefs.getApiKeysList().filterNot { it == k }.joinToString("\n")
                    prefs.saveApiKeysRaw(updated)
                    findViewById<EditText>(R.id.etApiKeys)?.setText(updated)
                    GeminiClient.clearModelCache()
                    renderApiKeyCards()
                    updateGlanceStats()
                }
            }, LinearLayout.LayoutParams((36 * d).toInt(), (32 * d).toInt()))
            box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = (6 * d).toInt() })
        }
    }

    private fun bindSwitch(id: Int, initial: Boolean, onChange: (Boolean) -> Unit) {
        val sw = findViewById<Switch>(id)
        sw.isChecked = initial
        sw.setOnCheckedChangeListener { _, checked -> HapticHelper.tick(this); onChange(checked) }
    }

    private fun applyOledTheme() {
        if (prefs.oledBlackMode) rootContainer.setBackgroundColor(Color.BLACK) else rootContainer.setBackgroundResource(R.drawable.bg_hero_ambient)
    }

    private fun startVoiceInput() {
        voicePlayer.interrupt()
        voiceOrbView.setState(OstadVoiceOrbView.OrbState.LISTENING)
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, prefs.language)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "ওস্তাদ শুনছে...")
        }
        try { voiceLauncher.launch(i) } catch (_: Exception) {
            Toast.makeText(this, "Voice input unavailable.", Toast.LENGTH_SHORT).show()
            voiceOrbView.setState(OstadVoiceOrbView.OrbState.IDLE)
        }
    }

    private fun runCommandWithGuard(cmd: String, origin: ExecutionOrigin = ExecutionOrigin.MAIN_UI) {
        val preFlight = PermissionPreFlightChecker.checkMissing(this, cmd)
        if (preFlight.permissions.isNotEmpty()) {
            PermissionPreFlightChecker.savePendingTask(cmd, origin, preFlight.permissions, preFlight.reasonBn)
            onLog("[PREFLIGHT] প্রয়োজনীয় পারমিশন (${preFlight.reasonBn}) চাওয়া হচ্ছে — Allow দিলে অটো চালু হবে।")
            Toast.makeText(this, "${preFlight.reasonBn} পারমিশন Allow করুন — কাজ অটো চালু হবে", Toast.LENGTH_LONG).show()
            ActivityCompat.requestPermissions(this, preFlight.permissions.toTypedArray(), 9102)
            return
        }
        memoryDb.findRelatedContext(cmd)?.let { onLog("[MEMORY] $it") }

        if (prefs.dryRunPreviewEnabled) {
            val steps = GoalPlanner.splitIntoSteps(cmd)
            if (steps.size >= 2) {
                val preview = steps.mapIndexed { idx, s -> "${idx + 1}. $s" }.joinToString("\n")
                AlertDialog.Builder(this)
                    .setTitle("Goal Preview (Dry-Run)")
                    .setMessage(preview)
                    .setPositiveButton("চালান") { _, _ -> executeAfterSensitiveCheck(cmd, origin) }
                    .setNegativeButton("বাতিল", null).show()
                return
            }
        }
        executeAfterSensitiveCheck(cmd, origin)
    }

    private fun executeAfterSensitiveCheck(cmd: String, origin: ExecutionOrigin) {
        if (prefs.confirmBeforeSend) {
            val risk = SensitiveActionGuard.getRiskReason(cmd)
            if (risk != null) {
                AlertDialog.Builder(this)
                    .setTitle("নিশ্চিত করুন")
                    .setMessage("$risk\n\nকমান্ড: $cmd")
                    .setPositiveButton("হ্যাঁ, চালান") { _, _ ->
                        voiceOrbView.setState(OstadVoiceOrbView.OrbState.THINKING)
                        AgentOrchestrator.start(this, cmd, userConfirmedSensitive = true, origin = origin)
                    }
                    .setNegativeButton("বাতিল", null).show()
                return
            }
        }
        voiceOrbView.setState(OstadVoiceOrbView.OrbState.THINKING)
        AgentOrchestrator.start(this, cmd, origin = origin)
    }

    private fun showDoctorDialog() {
        val report = DiagnosticDoctor.runFullCheck(this, isBanglaTtsReady)
        AlertDialog.Builder(this)
            .setTitle("ওস্তাদ Self-Diagnostic Doctor")
            .setMessage(report)
            .setPositiveButton("OK", null).show()
    }

    private fun showPinLockDialog() {
        val input = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("ওস্তাদ PIN Lock")
            .setMessage("আপনার ৪-ডিজিট PIN দিন:")
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("Unlock") { _, _ ->
                if (input.text.toString() == prefs.appPinCode) pinUnlocked = true
                else finish()
            }
            .setNegativeButton("Exit") { _, _ -> finish() }
            .show()
    }

    private fun checkOfflinePacksQuietly() {
        OfflinePackManager.checkOfflinePacks(this) { status ->
            runOnUiThread {
                isBanglaTtsReady = status.banglaTtsReady
                if (!status.banglaTtsReady || !status.googleSpeechInstalled) {
                    tvOfflinePackMsg.text = status.summary
                    cardOfflinePackBanner.visibility = View.VISIBLE
                } else cardOfflinePackBanner.visibility = View.GONE
            }
        }
    }

    private fun updateHabitChip() {
        val top = memoryDb.getTopHabitForNow()
        if (!top.isNullOrBlank()) {
            tvHabitSuggestion.text = "Suggested now: $top (tap)"
            tvHabitSuggestion.visibility = View.VISIBLE
            tvHabitSuggestion.setOnClickListener { runCommandWithGuard(top) }
        } else {
            tvHabitSuggestion.visibility = View.GONE
        }
    }

    private fun checkClipboardSmartHint() {
        if (!prefs.clipboardWatcherEnabled) return
        val clip = SystemControlHelper.readClipboard(this)
        val e = EntityDetector.detect(clip)
        if (e.hasAny()) {
            val hint = when {
                e.otp != null -> "ক্লিপবোর্ডে একটি OTP সনাক্ত হয়েছে।"
                e.phone != null -> "ক্লিপবোর্ডে নম্বর পাওয়া গেছে: ${e.phone}"
                else -> return
            }
            tvAgentStatus.text = hint
        }
    }

    private fun updatePermissionStatus() {
        val acc = AgentAccessibilityService.instance != null
        val ov = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(this)
        val notif = AgentNotificationListener.isConnected
        val dnd = (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).isNotificationPolicyAccessGranted
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val bat = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || pm.isIgnoringBatteryOptimizations(packageName)
        val yn = { b: Boolean -> if (b) "✓" else "✗" }
        val asst = OstadVoiceInteractionService.isActiveDefaultAssistant(this)
        tvPermStatus.text = "Assist ${yn(asst)}  •  Access ${yn(acc)}  •  Overlay ${yn(ov)}  •  Notif ${yn(notif)}  •  DND ${yn(dnd)}  •  Battery ${yn(bat)}"
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            "com.khademul.voiceagent.ACTION_SHORTCUT_HANDSFREE" -> {
                FeatureHubActivity.launch(this, FeatureHubActivity.FEAT_HANDSFREE)
                return
            }
            "com.khademul.voiceagent.ACTION_SHORTCUT_CHAT" -> {
                startActivity(Intent(this, AiChatActivity::class.java))
                return
            }
            "com.khademul.voiceagent.ACTION_SHORTCUT_PERMS" -> {
                startActivity(Intent(this, PermissionCenterActivity::class.java))
                return
            }
        }
        val webTranslate = intent.getStringExtra("WEB_PAGE_TRANSLATE_TEXT")
        if (!webTranslate.isNullOrBlank()) {
            runCommandWithGuard("এই ওয়েব পেজের লেখাটি পরিষ্কার বাংলা ও ইংরেজিতে সারসংক্ষেপ ও অনুবাদ করো:\n$webTranslate", ExecutionOrigin.MAIN_UI)
            return
        }
        if (intent.getBooleanExtra("AUTO_START_VOICE", false)) {
            startVoiceInput()
        }
        intent.getStringExtra("WEB_PAGE_SUMMARY_TEXT")?.takeIf { it.isNotBlank() }?.let { txt ->
            val cmd = "এই ওয়েব পেজের লেখাটি সংক্ষেপে বাংলায় সামারি করে শোনাও: $txt"
            etCommand.setText(cmd)
            runCommandWithGuard(cmd)
        }
        if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }?.let { shared ->
                etCommand.setText(shared)
                runCommandWithGuard("এই লেখাটি সংক্ষেপে বাংলায় বুঝিয়ে বলো: $shared")
            }
        }
    }

    override fun onStateChanged(state: AgentState) {
        runOnUiThread {
            val orbState = when (state) {
                AgentState.IDLE, AgentState.COMPLETED, AgentState.CANCELLED -> OstadVoiceOrbView.OrbState.IDLE
                AgentState.LISTENING -> OstadVoiceOrbView.OrbState.LISTENING
                AgentState.THINKING, AgentState.PLANNING -> OstadVoiceOrbView.OrbState.THINKING
                AgentState.WAITING_FOR_CONFIRMATION -> OstadVoiceOrbView.OrbState.WAITING
                AgentState.EXECUTING, AgentState.VERIFYING, AgentState.RECOVERING -> OstadVoiceOrbView.OrbState.EXECUTING
                AgentState.FAILED -> OstadVoiceOrbView.OrbState.ERROR
            }
            voiceOrbView.setState(orbState)
        }
    }

    override fun onConfirmationRequired(token: String, reason: String, command: String) {
        if (isFinishing || isDestroyed) return
        runOnUiThread {
            AlertDialog.Builder(this)
                .setTitle("নিরাপত্তা নিশ্চিতকরণ")
                .setMessage("$reason\n\nকমান্ড: $command")
                .setPositiveButton("হ্যাঁ, অনুমোদন দিন") { _, _ ->
                    AgentOrchestrator.start(
                        this,
                        command,
                        userConfirmedSensitive = true,
                        origin = ExecutionOrigin.MAIN_UI,
                        confirmationToken = token
                    )
                }
                .setNegativeButton("বাতিল") { _, _ ->
                    voiceOrbView.setState(OstadVoiceOrbView.OrbState.IDLE)
                }
                .show()
        }
    }

    override fun onStatus(status: String, badge: String) {
        runOnUiThread {
            tvAgentStatus.text = status
            tvLiveBadge.text = "● $badge"
            if (badge == "DONE") {
                HapticHelper.confirm(this)
                voiceOrbView.setState(OstadVoiceOrbView.OrbState.IDLE)
            }
        }
    }

    override fun onLog(line: String) {
        runOnUiThread {
            logLines.addLast(line)
            while (logLines.size > 10) logLines.removeFirst()
            tvLogs.text = logLines.joinToString("\n")
        }
    }

    override fun onAnswer(answer: String, autoSpeak: Boolean, askFollowUp: Boolean) {
        runOnUiThread {
            tvAnswer.text = answer
            if (autoSpeak) {
                voiceOrbView.setState(OstadVoiceOrbView.OrbState.SPEAKING)
                voicePlayer.speak(
                    answer,
                    prefs.getApiKeysList(),
                    prefs.voiceEngine,
                    prefs.voicePersona,
                    prefs.language,
                    onDone = { runOnUiThread { voiceOrbView.setState(OstadVoiceOrbView.OrbState.IDLE) } }
                )
            } else {
                voiceOrbView.setState(OstadVoiceOrbView.OrbState.IDLE)
            }
            if (askFollowUp) tvAgentStatus.text = "আর কিছু বলবে? Orb-এ ট্যাপ করো।"
        }
    }

    override fun onMetricsChanged() {
        runOnUiThread {
            updateHabitChip()
            updateGlanceStats()
        }
    }

    private fun updateGlanceStats() {
        val bi = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = bi?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = bi?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val pct = if (level >= 0 && scale > 0) (level * 100 / scale) else 0
        findViewById<TextView>(R.id.tvStatBattery).text = "$pct%"
        findViewById<TextView>(R.id.tvStatKeys).text = prefs.getApiKeysList().size.toString()
        findViewById<TextView>(R.id.tvStatQueue).text = memoryDb.getQueuedCount().toString()
        findViewById<TextView>(R.id.tvStatCalls).text = prefs.getApiCallCountToday().toString()
    }
}