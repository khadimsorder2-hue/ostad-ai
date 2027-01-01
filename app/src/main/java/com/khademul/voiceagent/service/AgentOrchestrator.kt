package com.khademul.voiceagent.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.khademul.voiceagent.agent.ActionReflector
import com.khademul.voiceagent.agent.AgentState
import com.khademul.voiceagent.agent.AdaptiveStepPacer
import com.khademul.voiceagent.agent.HonestReportBuilder
import com.khademul.voiceagent.agent.StuckPolicy
import com.khademul.voiceagent.agent.SelfEvolutionEngine
import com.khademul.voiceagent.agent.RuntimeAnomalyGuard
import com.khademul.voiceagent.agent.SensitiveScreenGuard
import com.khademul.voiceagent.agent.TaskNotetaker
import com.khademul.voiceagent.agent.AgentStateMachine
import com.khademul.voiceagent.agent.ErrorCategory
import com.khademul.voiceagent.agent.ErrorRecoveryEngine
import com.khademul.voiceagent.agent.ExecutionOrigin
import com.khademul.voiceagent.agent.ExecutionPlan
import com.khademul.voiceagent.agent.ExecutionStatus
import com.khademul.voiceagent.agent.RecoveryStrategy
import com.khademul.voiceagent.agent.MemoryLearningEngine
import com.khademul.voiceagent.agent.ResearchAgent
import com.khademul.voiceagent.agent.RiskLevel
import com.khademul.voiceagent.agent.SecurityGateway
import com.khademul.voiceagent.agent.SpecialistRouter
import com.khademul.voiceagent.agent.TaskPlanner
import com.khademul.voiceagent.agent.TaskCompletionGate
import com.khademul.voiceagent.agent.BlockageDetector
import com.khademul.voiceagent.agent.TaskStateTracker
import com.khademul.voiceagent.agent.MacroTrajectoryCache
import com.khademul.voiceagent.agent.OperationalPlaybookEngine
import com.khademul.voiceagent.agent.TemporalUiStalenessGuard
import com.khademul.voiceagent.util.AppCapabilityRouter
import com.khademul.voiceagent.agent.ToolDispatcher
import com.khademul.voiceagent.agent.ToolRegistry
import com.khademul.voiceagent.agent.ToolSpec
import com.khademul.voiceagent.agent.ToolValidationResult
import com.khademul.voiceagent.agent.VerificationEngine
import com.khademul.voiceagent.assistant.AssistantScreenContextStore
import com.khademul.voiceagent.client.GeminiClient
import com.khademul.voiceagent.model.UiNodeRef
import com.khademul.voiceagent.storage.LocalMemoryDb
import com.khademul.voiceagent.storage.SecurePrefs
import com.khademul.voiceagent.util.AppLauncher
import com.khademul.voiceagent.util.ContactsHelper
import com.khademul.voiceagent.util.DeepTaskRouter
import com.khademul.voiceagent.util.DeviceHealthGuard
import com.khademul.voiceagent.util.DeviceProfileIndexer
import com.khademul.voiceagent.util.WebControlBridge
import com.khademul.voiceagent.util.DeviceInfoHelper
import com.khademul.voiceagent.util.FileManagerHelper
import com.khademul.voiceagent.util.FileReaderHelper
import com.khademul.voiceagent.util.LocalIntentRouter
import com.khademul.voiceagent.util.LoopDetector
import com.khademul.voiceagent.util.SystemControlHelper
import com.khademul.voiceagent.util.UndoManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Ostad v10.0 Autonomous Agent Orchestrator.
 * Executes the full loop: PLAN -> EXECUTE -> OBSERVE -> VERIFY -> RECOVER -> COMPLETE.
 * Integrates AgentStateMachine, SecurityGateway, dynamic ToolRegistry/ToolDispatcher,
 * TaskPlanner checkpoints, ErrorRecoveryEngine, SpecialistRouter, and Execution Analytics.
 */
object AgentOrchestrator {
    // v10.5 বাজেট-সিন্থেসিস (deep research: smolagents max_steps=20 / CrewAI max_iter=25 /
    // Mobile-Agent-v3 max_step=25 / android_world ≈2× human time): আগের 80 ধাপ = অসীম লুপের আমলাতন্ত্র।
    private const val MAX_STEPS = 30
    // v10.5: ১২ মিনিট ওয়াল-ক্লক (paused সময় বাদ) — UI-স্টল স্টেপ-বাজেট না খেয়েও থামে।
    private const val MAX_RUNTIME_MS = 720_000L
    // v10.5: mobile-use "budget reserve" — শেষ ৪ ধাপ শুধু যাচাইয়ের জন্য; নতুন সাব-টাস্ক নয়।
    private const val VERIFY_RESERVE_STEPS = 4
    private const val STEP_DELAY_MS = 950L
    private val UI_ACTIONS = setOf(
        "CLICK", "DOUBLE_CLICK", "LONG_PRESS", "CLICK_BY_TEXT", "SCROLL_TO_TEXT",
        "TYPE", "KEYBOARD_TYPE", "CLICK_AND_TYPE", "PRESS_ENTER",
        "SCROLL_DOWN", "SCROLL_UP", "BACK", "HOME", "SWIPE_LEFT", "SWIPE_RIGHT",
        "DRAG_DROP", "PINCH_ZOOM", "OPEN_NOTIFICATIONS", "DISMISS_NOTIFICATION_SHADE",
        "OPEN_QUICK_SETTINGS", "POWER_DIALOG", "TOGGLE_SPLIT_SCREEN", "RECENTS", "LOCK_SCREEN"
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val geminiClient = GeminiClient()
    private val chatHistory = ArrayDeque<String>()
    private val loopDetector = LoopDetector()
    private val actionReflector = ActionReflector()
    private val taskNotetaker = TaskNotetaker()
    private val anomalyGuard = RuntimeAnomalyGuard()
    private val taskStateTracker = TaskStateTracker()
    private val stalenessGuard = TemporalUiStalenessGuard()
    val stateMachine = AgentStateMachine()

    @Volatile private var activeJob: Job? = null
    @Volatile private var stopPill: FloatingStopPill? = null
    @Volatile private var currentRefs: List<UiNodeRef> = emptyList()
    @Volatile var isPaused: Boolean = false
        private set
    /** v10.3: এজেন্ট এখন ইউজারের উত্তরের অপেক্ষায় (ASK_CONFIRM লুপ) — বাবল সব কথা উত্তর হিসেবে পাঠাবে। */
    @Volatile var awaitingClarification: Boolean = false
        private set
    private val pendingSteeringQueue = java.util.concurrent.ConcurrentLinkedQueue<String>()

    /** ASK_CONFIRM উত্তরের অপেক্ষার সর্বোচ্চ সময় (৩০ সেকেন্ড)। */
    private const val ASK_TIMEOUT_MS = 30_000L

    /** ASK_CONFIRM লুপ: pendingSteeringQueue থেকে ইউজারের উত্তর অপেক্ষা করে (ক্যান্সেল-সচেতন)। */
    private suspend fun waitForUserAnswer(timeoutMs: Long): String? {
        val start = SystemClock.elapsedRealtime()
        while (SystemClock.elapsedRealtime() - start < timeoutMs) {
            if (!isRunning) return null
            pendingSteeringQueue.poll()?.let { return it }
            delay(400L)
        }
        return null
    }

    interface Listener {
        fun onStatus(status: String, badge: String)
        fun onLog(line: String)
        fun onAnswer(answer: String, autoSpeak: Boolean, askFollowUp: Boolean)
        fun onMetricsChanged()
        fun onCapture(active: Boolean) {}
        fun onPlan(plan: String, step: String) {}
        fun onStateChanged(state: AgentState) {}
        fun onConfirmationRequired(token: String, reason: String, command: String) {}
    }

    private val listeners = CopyOnWriteArrayList<Listener>()

    init {
        stateMachine.addListener(object : AgentStateMachine.Listener {
            override fun onStateChanged(transition: com.khademul.voiceagent.agent.StateTransition) {
                mainHandler.post { listeners.forEach { it.onStateChanged(transition.to) } }
            }
        })
    }

    fun addListener(l: Listener) { listeners.addIfAbsent(l) }
    fun removeListener(l: Listener) { listeners.remove(l) }

    fun broadcastSystemMessage(message: String) { postAnswer(message, false, false) }

    val isRunning: Boolean get() = activeJob?.isActive == true

    private val OPEN_APP_VOICE = Regex("(?i)^(?:(?:open|launch)\\s+(.+)|(.+?)\\s+(?:open|chalu|চালু|ওপেন|খোলো|খুলো|খুলে|খোল)(?:\\s*(?:koro|kor|korun|dao|করো|কর|করুন|দাও))?)[।.!]?$")

    /** Drains queued offline commands sequentially without cancelling earlier items. */
    fun drainOfflineQueue(context: Context, commands: List<String>) {
        if (commands.isEmpty()) return
        val appContext = context.applicationContext
        stop()
        activeJob = scope.launch {
            for (cmd in commands) {
                if (!isActive) break
                val local = LocalIntentRouter.tryHandleLocally(appContext, cmd)
                if (local != null) {
                    LocalMemoryDb.getInstance(appContext).addTask(cmd, "DONE_QUEUE", local, 0)
                    postLog("[QUEUE-LOCAL] $cmd → $local")
                    postAnswer(local, SecurePrefs(appContext).autoSpeakEnabled, false)
                    delay(900)
                } else {
                    mainHandler.post { start(appContext, cmd, origin = ExecutionOrigin.BACKGROUND) }
                    return@launch
                }
            }
        }
    }

    fun start(
        context: Context,
        command: String,
        userConfirmedSensitive: Boolean = false,
        origin: ExecutionOrigin = ExecutionOrigin.MAIN_UI,
        confirmationToken: String? = null
    ) {
        val appContext = context.applicationContext
        stop()
        val prefs = SecurePrefs(appContext)
        val memoryDb = LocalMemoryDb.getInstance(appContext)

        stateMachine.transitionTo(AgentState.THINKING, "Received command")
        if (prefs.memoryEnabled) {
            MemoryLearningEngine.extractFacts(command).forEach { f ->
                memoryDb.upsertLongTermMemory(f.key, f.value, f.category, f.importance, "auto_learned")
            }
        }

        // 1. Central Security Gateway check for EVERY entry point
        val secDecision = SecurityGateway.evaluateCommand(
            command = command,
            origin = origin,
            confirmBeforeSendEnabled = prefs.confirmBeforeSend,
            userConfirmed = userConfirmedSensitive,
            confirmationToken = confirmationToken
        )
        if (!secDecision.allowed) {
            stateMachine.transitionTo(AgentState.WAITING_FOR_CONFIRMATION, secDecision.reason)
            postStatus("Confirmation required", "CONFIRM")
            secDecision.confirmationToken?.let { tok ->
                mainHandler.post { listeners.forEach { it.onConfirmationRequired(tok, secDecision.reason, command) } }
            }
            postAnswer("${secDecision.reason}\nঅনুমোদন দিতে নিশ্চিত করুন।", prefs.autoSpeakEnabled, false)
            memoryDb.addVoiceHistory(command, "SECURITY_CONFIRM", secDecision.reason)
            return
        }

        // 2. Complex vs Fast-Path Routing
        val complex = Regex("(?i)quiz|কুইজ|form|ফর্ম|compare|তুলনা|research").containsMatchIn(command) ||
            com.khademul.voiceagent.util.GoalPlanner.splitIntoSteps(command).size > 1 ||
            command.trim().split(Regex("\\s+")).size > 8

        val deep = if (complex) null else DeepTaskRouter.match(appContext, command)
        if (deep != null) {
            stateMachine.transitionTo(AgentState.EXECUTING, "DeepTask:${deep.appSpoken}")
            postStatus("Deep Task: ${deep.appSpoken}", "AGENT"); postLog(">>> DEEP: $command")
            DeepTaskRouter.run(appContext, deep) { msg, final ->
                if (final) {
                    memoryDb.addTask(command, "DONE_DEEP", msg, 0)
                    memoryDb.addVoiceHistory(command, "DEEP_TASK", msg)
                    stateMachine.transitionTo(AgentState.COMPLETED, "DeepTask done")
                    postStatus("Done (Deep Task)", "DONE")
                }
                postAnswer(msg, prefs.autoSpeakEnabled || prefs.conversationMode, false)
            }
            return
        }

        VoiceControl.handle(command)?.let { msg ->
            stateMachine.transitionTo(AgentState.COMPLETED, "VoiceControl")
            memoryDb.addVoiceHistory(command, "VOICE_CONTROL", msg)
            postStatus("Done", "DONE"); postAnswer(msg, false, prefs.conversationMode)
            return
        }

        val appName = OPEN_APP_VOICE.find(command.trim())?.let { m -> m.groupValues[1].ifBlank { m.groupValues[2] }.trim() }
        if (!complex && appName != null && AppLauncher.launchExact(appContext, appName)) {
            val msg = "$appName খুলে দিয়েছি।"
            memoryDb.addTask(command, "DONE_LOCAL", msg, 0)
            memoryDb.addVoiceHistory(command, "OPEN_APP", msg)
            stateMachine.transitionTo(AgentState.COMPLETED, "App launched")
            postStatus("Done", "DONE"); postAnswer(msg, prefs.autoSpeakEnabled, prefs.conversationMode)
            return
        }

        val localResult = if (complex) null else LocalIntentRouter.tryHandleLocally(appContext, command)
        if (localResult != null) {
            postLog("[LOCAL] $command → $localResult")
            memoryDb.addTask(command, "DONE_LOCAL", localResult, 0)
            memoryDb.addVoiceHistory(command, "LOCAL_FAST_PATH", localResult)
            stateMachine.transitionTo(AgentState.COMPLETED, "Local fast path")
            postStatus("Done (Offline Fast Path)", "DONE")
            postAnswer(localResult, prefs.autoSpeakEnabled, prefs.conversationMode)
            return
        }

        // 3. Offline detection + Checkpoint saving
        if (!SystemControlHelper.isOnline(appContext)) {
            val initialPlan = TaskPlanner.buildInitialPlan(command)
            memoryDb.enqueueOfflineCommand(command)
            memoryDb.saveCheckpoint(initialPlan.id, command, initialPlan.toJson(), "NETWORK_INTERRUPTED", initialPlan.riskLevel.name)
            val msg = "ইন্টারনেট নেই—কমান্ড ও চেকপয়েন্ট অফলাইন কিউতে সেভ হয়েছে (${memoryDb.getQueuedCount()}টি পেন্ডিং)। অফলাইনে ক্যালকুলেটর, অ্যাপ খোলা, টর্চ, রিমাইন্ডার বা নোট ব্যবহার করতে পারবেন।"
            postLog("[QUEUED] $command")
            stateMachine.transitionTo(AgentState.FAILED, "Offline")
            postStatus("Queued Offline", "QUEUE")
            postAnswer(msg, prefs.autoSpeakEnabled, false)
            return
        }

        if (!prefs.isWithinDailyBudget()) {
            stateMachine.transitionTo(AgentState.FAILED, "Daily API budget reached")
            postStatus("Daily Budget Reached", "ERROR")
            postAnswer("আজকের দৈনিক API বাজেট (${prefs.dailyRequestBudget} কল) পূর্ণ হয়েছে। অফলাইন কমান্ড এখনো ব্যবহার করা যাবে।", false, false)
            return
        }

        val apiKeys = prefs.getApiKeysList()
        if (apiKeys.isEmpty()) {
            stateMachine.transitionTo(AgentState.FAILED, "Missing API key")
            postStatus("API Key missing", "ERROR")
            postAnswer("Keys ট্যাবে গিয়ে কমপক্ষে একটি ফ্রি Gemini API Key দিন।", false, false)
            return
        }

        val specialist = SpecialistRouter.route(command)
        var executionPlan = TaskPlanner.buildInitialPlan(command)
        stateMachine.transitionTo(AgentState.PLANNING, specialist.displayName)

        val registry = buildToolRegistry(appContext, memoryDb)
        val dispatcher = ToolDispatcher(registry) { res ->
            memoryDb.recordToolAnalytics(res.toolName, res.status.name, res.latencyMs)
        }

        val service = AgentAccessibilityService.instance
        val installedApps = AppLauncher.listInstalledAppNames(appContext)
        val deviceProfile = DeviceProfileIndexer.getCompactProfile(appContext)
        val relevantMem = if (prefs.memoryEnabled) {
            val lt = memoryDb.retrieveRelevantMemory(command, 5).joinToString("\n") { "${it.key}: ${it.value}" }
            val notes = memoryDb.getPersonalNotesSummary(8)
            listOf(lt, notes).filter { it.isNotBlank() && it != "No notes saved." }.joinToString("\n")
        } else ""

        stopPill = FloatingStopPill(appContext)
        val pill = stopPill
        mainHandler.post { pill?.show { stop() } }

        activeJob = scope.launch {
            val recentSteps = mutableListOf<String>()
            val toolOutputs = mutableListOf<String>()
            var finalStatus = "INCOMPLETE"
            var finalSummary = "$MAX_STEPS ধাপেও কাজ শেষ হয়নি।"
            var stepCount = 0
            var planText = executionPlan.formatCompact()
            var progress = ""
            var taskStartedAt = SystemClock.elapsedRealtime()
            var apiFails = 0
            var doneRejects = 0   // v10.3: কতবার ভুয়া DONE রিজেক্ট হয়েছে
            var askRounds = 0     // v10.3: কতবার ইউজারকে প্রশ্ন করা হয়েছে
            var lastBlockageSig = "" // v10.4: সর্বশেষ ধরা-পড়া ব্লকেজ প্যাটার্ন (ডুপ্লিকেট রোধ)
            // v10.5: Reflexion-স্টাইল ব্যর্থতা-স্মৃতি (শেষ ৩টি শিক্ষা প্রতি ধাপে brain-প্রম্পটে যায়)
            val failureLessons = ArrayDeque<String>()
            var lastGoodToolLine = ""    // v10.5: শেষ সফল টুল-প্রমাণ (HonestReportBuilder "প্রমাণ" সেকশন)
            var lastStuckNote = ""       // v10.5: ডুপ্লিকেট stuck-নোট রোধ
            var stuckAskCooldown = 0     // v10.5: ask-এর পর নতুন পথ প্রমাণের ২ ধাপ সুযোগ
            var pausedAccumMs = 0L       // v10.5: paused সময় ওয়াল-ক্লক বাজেট থেকে বাদ
            var pauseSegStart = -1L
            val addFailureLesson = { key: String, lesson: String ->
                val l = "${key.trim().take(20)}: ${lesson.trim().take(140)}"
                if (l.length > 4 && !failureLessons.contains(l)) {
                    failureLessons.addLast(l)
                    while (failureLessons.size > 3) failureLessons.removeFirst()
                }
            }
            loopDetector.reset()
            actionReflector.reset()
            taskNotetaker.clear()
            isPaused = false
            pendingSteeringQueue.clear()
            anomalyGuard.reset()
            lastBlockageSig = ""
            taskStateTracker.start(command, executionPlan.currentStep()?.description.orEmpty())
            stalenessGuard.reset()
            val recordedTrajectory = mutableListOf<MacroTrajectoryCache.MacroStep>()
            val capabilityHints = AppCapabilityRouter.matchCapabilitiesForPrompt(command)
            val macroHint = if (prefs.anonymousMode) "" else MacroTrajectoryCache.buildMacroHintForPrompt(appContext, command)
            var lastExecutedAction = ""
            var lastReflectionNote = ""
            var lastActivePkg = ""
            var cachedExperiencePkg = "__INIT__"
            var experienceTips = ""

            postStatus("Running (${specialist.displayName}): $command", "AGENT")
            postLog(">>> [${specialist.displayName}] $command")

            val batteryPct = DeviceInfoHelper.getBatteryPercent(appContext)
            val healthPolicy = DeviceHealthGuard.evaluate(appContext, batteryPct)
            if (healthPolicy.advisoryNote.isNotBlank()) postLog("[HEALTH] ${healthPolicy.advisoryNote}")
            val useVision = (prefs.screenVisionEnabled || origin == ExecutionOrigin.FLOATING_BUBBLE) && healthPolicy.allowScreenshotVision

            try {
                for (step in 1..MAX_STEPS) {
                    if (!isActive) {
                        finalStatus = "STOPPED"; finalSummary = "Stopped."
                        stateMachine.transitionTo(AgentState.CANCELLED, "User cancelled")
                        break
                    }
                    if (SystemClock.elapsedRealtime() - taskStartedAt - pausedAccumMs > MAX_RUNTIME_MS) {
                        finalStatus = "TIMEOUT"
                        finalSummary = HonestReportBuilder.buildFailure(
                            baseSummary = "নিরাপত্তার জন্য সময়সীমা (১২ মিনিট) পেরিয়ে কাজটি থামানো হয়েছে। চেকপয়েন্ট সেভ করা হয়েছে।",
                            blocker = "সময়সীমা শেষ।",
                            milestones = taskStateTracker.milestonesSnapshot(),
                            stepsUsed = stepCount, stepsBudget = MAX_STEPS, questionsAsked = askRounds
                        )
                        memoryDb.saveCheckpoint(executionPlan.id, command, executionPlan.toJson(), "PAUSED", executionPlan.riskLevel.name)
                        stateMachine.transitionTo(AgentState.FAILED, "Timeout")
                        postAnswer(finalSummary, true, false)
                        break
                    }
                    if (!SystemControlHelper.isOnline(appContext)) {
                        finalStatus = "OFFLINE"
                        finalSummary = "মাঝপথে ইন্টারনেট সংযোগ বিচ্ছিন্ন হয়েছে। কাজের চেকপয়েন্ট সেভ রাখা হয়েছে—সংযোগ ফিরলে আবার চালু করতে পারবেন।"
                        memoryDb.saveCheckpoint(executionPlan.id, command, executionPlan.toJson(), "NETWORK_INTERRUPTED", executionPlan.riskLevel.name)
                        stateMachine.transitionTo(AgentState.FAILED, "Network lost")
                        postAnswer(finalSummary, prefs.autoSpeakEnabled, false)
                        break
                    }

                    // v10.5: paused সময় ওয়াল-ক্লক বাজেট থেকে বাদ — ইউজার pause করলে বাজেট নষ্ট হয় না
                    if (isPaused && isActive) {
                        if (pauseSegStart < 0) pauseSegStart = SystemClock.elapsedRealtime()
                        while (isPaused && isActive) {
                            delay(250L)
                        }
                        pausedAccumMs += SystemClock.elapsedRealtime() - pauseSegStart
                        pauseSegStart = -1L
                    }
                    if (!isActive) {
                        finalStatus = "STOPPED"; finalSummary = "Stopped."
                        stateMachine.transitionTo(AgentState.CANCELLED, "User cancelled")
                        break
                    }
                    while (true) {
                        val steer = pendingSteeringQueue.poll() ?: break
                        toolOutputs.add("USER_LIVE_STEERING: $steer")
                        taskNotetaker.recordFact("live_steering", steer)
                        postLog("[STEERING] $steer")
                        postPlan(executionPlan.formatCompact(), "🧭 নতুন নির্দেশনা: ${steer.take(60)}")
                    }

                    stepCount = step
                    val assistSnap = if (step == 1) AssistantScreenContextStore.peekFreshSnapshot() else null
                    val currentPkg = service?.getCurrentPackageName().orEmpty().ifBlank { assistSnap?.packageName.orEmpty() }
                    val (rawScreenText, refs) = service?.readCompactScreen() ?: ("NO_ACCESSIBILITY" to emptyList())
                    val assistExtra = assistSnap?.let {
                        AssistantScreenContextStore.formatAssistContext(it.packageName, it.screenSummary, it.webUri, it.structuredData)
                    }.orEmpty()
                    val baseScreenText = if (assistExtra.isNotBlank()) {
                        "$rawScreenText\n\n$assistExtra"
                    } else rawScreenText
                    val privacy = SensitiveScreenGuard.inspect(currentPkg, baseScreenText)
                    val screenText = if (privacy.isSensitive) {
                        postLog("[PRIVACY_GUARD] ${privacy.reason} — screenshot redacted")
                        "[PRIVACY_GUARD: ${privacy.reason}. Screenshot redacted. Use ASK_CONFIRM before any tap/type.]\n$baseScreenText"
                    } else baseScreenText
                    currentRefs = refs
                    val jumpAlert = anomalyGuard.checkAppJump(lastExecutedAction, currentPkg)
                    if (jumpAlert.isNotBlank()) {
                        toolOutputs.add(jumpAlert)
                        postLog("[ANOMALY] Unexpected app jump -> $currentPkg")
                    }
                    val popupHint = RuntimeAnomalyGuard.findSafePopupDismissHint(refs)
                    if (popupHint.isNotBlank()) {
                        toolOutputs.add(popupHint)
                    }

                    postCapture(true); delay(150)
                    val shot = if (privacy.isSensitive) null else {
                        (if (useVision && service != null) service.captureCompactScreenshotBase64(refs) else null)
                            ?: assistSnap?.screenshotBase64
                    }
                    postCapture(false)
                    if (step == 1 && assistSnap != null) AssistantScreenContextStore.clear()

                    stateMachine.transitionTo(AgentState.THINKING, "Step $step")
                    postStatus("Step $step/$MAX_STEPS • Thinking...", "THINK")

                    loopDetector.recordScreen(screenText)

                    // v10.5: ডিটারমিনিস্টিক Stuck-Policy (mobile-use loop detector + Reflexion 3-cycle +
                    // CrewAI 5-guard সিন্থেসিস) — লুপ ধরলে ইউজারকে জিজ্ঞেস, নয়তো সৎ FAIL;
                    // নিঃশব্দ অসীম সার্চ-লুপ (WhatsApp contact ঘটনা) এখানেই বন্ধ হয়।
                    val stuckVerdict = StuckPolicy.evaluate(
                        StuckPolicy.StuckState(
                            screenNoChangeCount = loopDetector.consecutiveSameScreens,
                            oscillating = loopDetector.oscillating,
                            toolRepeatCount = loopDetector.toolRepeatStreak,
                            errorStreak = loopDetector.errorStreak,
                            asksUsed = askRounds,
                            stepsRemaining = MAX_STEPS - step
                        )
                    )
                    when (stuckVerdict.first) {
                        StuckPolicy.Verdict.HARD_STOP -> {
                            finalStatus = "FAIL"
                            finalSummary = HonestReportBuilder.buildFailure(
                                baseSummary = "একই অবস্থা/অ্যাকশন বারবার পুনরাবৃত্তি হচ্ছিল — নিরাপত্তার জন্য থামানো হলো।",
                                blocker = "অটোমেশন এই স্ক্রিন থেকে আর এগোতে পারছিল না।",
                                milestones = taskStateTracker.milestonesSnapshot(),
                                stepsUsed = stepCount, stepsBudget = MAX_STEPS, questionsAsked = askRounds
                            )
                            stateMachine.transitionTo(AgentState.FAILED, "Stuck hard stop")
                            postAnswer(finalSummary, true, false)
                            break
                        }
                        StuckPolicy.Verdict.ASK_USER -> {
                            if (stuckAskCooldown > 0) {
                                // ইউজার এইমাত্র পথ বদলানোর নির্দেশ দিয়েছে — নতুন পথ প্রমাণের সুযোগ
                                stuckAskCooldown--
                                if ("RETRY_AFTER_HELP" != lastStuckNote) {
                                    lastStuckNote = "RETRY_AFTER_HELP"
                                    toolOutputs.add("RETRY_AFTER_HELP: the user just redirected you — try the new approach on this screen; if it is STILL unchanged after this attempt, ASK_CONFIRM with a specific question.")
                                }
                            } else {
                                val q = "আমি এই কাজে আটকে গেছি — ${loopDetector.consecutiveSameScreens} ধাপে স্ক্রিনে কোনো বদল হচ্ছিল না। আপনি কি সঠিক নাম/নম্বর বা নির্দেশনা বলতে পারবেন? কিছু না বললে কাজটি থামিয়ে বাস্তব ফলাফল জানাব।"
                                stateMachine.transitionTo(AgentState.WAITING_FOR_CONFIRMATION, q)
                                chatHistory.addLast("U: $command\nA (stuck, asking user): $q")
                                while (chatHistory.size > 6) chatHistory.removeFirst()
                                askRounds++
                                postAnswer(q, prefs.autoSpeakEnabled || prefs.conversationMode || origin == ExecutionOrigin.FLOATING_BUBBLE, true)
                                postStatus("আটকে গেছি — আপনার নির্দেশনা লাগবে (${ASK_TIMEOUT_MS / 1000} সেকেন্ড)", "ASK")
                                awaitingClarification = true
                                val answer = waitForUserAnswer(ASK_TIMEOUT_MS)
                                awaitingClarification = false
                                stuckAskCooldown = 2
                                if (answer != null) {
                                    postLog("[STUCK-ASK] User answered: ${answer.take(80)}")
                                    toolOutputs.add("USER_ANSWER: $answer")
                                    toolOutputs.add("STRATEGY_SWITCH_REQUIRED: previous approach got stuck (no screen change). With the user's answer, take a visibly different approach.")
                                    taskNotetaker.recordFact("user_answer", answer)
                                    addFailureLesson("stuck", "screen stuck; user redirected: ${answer.take(60)}")
                                    lastReflectionNote = "The user answered after you were stuck: \"$answer\". Continue the SAME task with a visibly DIFFERENT approach; never invent data."
                                    postStatus("উত্তর পাওয়া গেছে — নতুন পথে চালু", "AGENT")
                                    continue
                                }
                                finalStatus = "FAIL"
                                finalSummary = HonestReportBuilder.buildFailure(
                                    baseSummary = "স্ক্রিনে বারবার একই অবস্থা — অগ্রগতি হচ্ছিল না।",
                                    blocker = "আটকে পড়ার খবর দিয়েছিলাম, আপনার উত্তর পাওয়া যায়নি।",
                                    milestones = taskStateTracker.milestonesSnapshot(),
                                    stepsUsed = stepCount, stepsBudget = MAX_STEPS, questionsAsked = askRounds
                                )
                                stateMachine.transitionTo(AgentState.FAILED, "Stuck + no answer")
                                postAnswer(finalSummary, true, false)
                                break
                            }
                        }
                        StuckPolicy.Verdict.STRATEGY_SWITCH -> {
                            if (stuckVerdict.second != lastStuckNote) {
                                lastStuckNote = stuckVerdict.second
                                toolOutputs.add(stuckVerdict.second)
                                postLog("[STUCK] strategy switch (screen=${loopDetector.consecutiveSameScreens}x, toolRep=${loopDetector.toolRepeatStreak}, err=${loopDetector.errorStreak})")
                                addFailureLesson("strategy", "same approach repeated without progress")
                            }
                        }
                        StuckPolicy.Verdict.NOTE -> {
                            if (stuckVerdict.second != lastStuckNote) {
                                lastStuckNote = stuckVerdict.second
                                toolOutputs.add(stuckVerdict.second)
                            }
                        }
                        StuckPolicy.Verdict.NONE -> {}
                    }

                    // v10.5: mobile-use "budget reserve" — শেষ ধাপগুলোতে নতুন সাব-টাস্ক নয়, শুধু যাচাই
                    if (step == MAX_STEPS - VERIFY_RESERVE_STEPS) {
                        toolOutputs.add("BUDGET_RESERVE: only $VERIFY_RESERVE_STEPS steps remain. Do NOT start new sub-tasks; verify the current state — DONE if the goal is fully verified on screen, otherwise FAIL with the exact blocker.")
                    }

                    // v10.4: যেকোনো অ্যাপের ব্যর্থতা-স্ক্রিন ধরা — মডেলকে স্পষ্ট নির্দেশনা
                    if (step > 1 && screenText.isNotBlank() && !screenText.startsWith("NO_ACCESSIBILITY")) {
                        val blockage = BlockageDetector.detect(screenText)
                        if (blockage != null && blockage.signature != lastBlockageSig) {
                            lastBlockageSig = blockage.signature
                            toolOutputs.add(blockage.hint)
                            postLog("[BLOCKAGE] ${blockage.matched.take(90)}")
                        }
                    }

                    if (currentPkg.isNotBlank()) { lastActivePkg = currentPkg; taskStateTracker.recordAppVisit(currentPkg) }
                    if (prefs.memoryEnabled && currentPkg != cachedExperiencePkg) {
                        experienceTips = SelfEvolutionEngine.buildExperienceContext(memoryDb, command, currentPkg)
                        cachedExperiencePkg = currentPkg
                    }

                    val perceivedFp = stalenessGuard.computeFingerprint(currentPkg, screenText)
                    val playbookText = listOf(
                        OperationalPlaybookEngine.retrievePlaybookBlock(appContext, currentPkg, command),
                        macroHint
                    ).filter { it.isNotBlank() }.joinToString("\n")
                    val result = geminiClient.decideNextAction(
                        apiKeys, prefs.model, prefs.customPersonality,
                        "$command\nSTEP: $step/$MAX_STEPS\nPLAN: $planText\nPROGRESS: $progress",
                        currentPkg, installedApps, relevantMem, chatHistory.toList(),
                        screenText, shot, toolOutputs, TaskPlanner.compressStepHistory(recentSteps, 6), prefs.confirmBeforeSend, specialist,
                        prefs.secondaryApiBaseUrl, prefs.secondaryApiKey, prefs.secondaryModel,
                        experienceTips = if (prefs.anonymousMode) "" else experienceTips,
                        scratchpad = taskNotetaker.buildScratchpadBlock(),
                        reflectionNote = lastReflectionNote,
                        failureLessons = if (failureLessons.isEmpty()) "" else failureLessons.joinToString("\n") { "- $it" },
                        taskStateBlock = taskStateTracker.buildStateBlock(MAX_STEPS - step),
                        anonymousMode = prefs.anonymousMode,
                        deviceProfile = deviceProfile,
                        playbookBlock = playbookText,
                        capabilityHints = capabilityHints
                    )
                    lastReflectionNote = ""
                    prefs.incrementApiCallCount()
                    postMetrics()

                    val a = result.action
                    if (a == null) {
                        val errCat = result.errorCategory ?: ErrorCategory.EXECUTION_ERROR
                        val recovery = ErrorRecoveryEngine.decideRecovery(errCat, apiFails)
                        postLog("API Error ($errCat): ${result.error}")
                        if (recovery.canRetry) {
                            apiFails++
                            stateMachine.transitionTo(AgentState.RECOVERING, recovery.strategy.name)
                            delay(recovery.retryDelayMs)
                            continue
                        }
                        if (recovery.strategy == RecoveryStrategy.OFFLINE_CHECKPOINT) {
                            memoryDb.saveCheckpoint(executionPlan.id, command, executionPlan.toJson(), "NETWORK_INTERRUPTED", executionPlan.riskLevel.name)
                        }
                        finalStatus = "ERROR"
                        finalSummary = recovery.userMessage
                        stateMachine.transitionTo(AgentState.FAILED, errCat.name)
                        postAnswer(finalSummary, true, false)
                        break
                    }

                    apiFails = 0
                    if (a.plan.isNotBlank()) {
                        planText = a.plan.take(1200)
                        executionPlan = TaskPlanner.updateFromModelPlan(executionPlan, planText)
                    }
                    if (a.progress.isNotBlank()) {
                        progress = a.progress.take(800)
                        taskNotetaker.recordProgressNote(progress)
                    }

                    // v10.5: repeated tool-call ladder — ৩ তম হুবহু একই কল আর অন্ধভাবে execute হয় না:
                    // ২ তম একই কল → strategy note; ৩ তম → প্রশ্ন-বাজেট থাকলে ইউজারকে জিজ্ঞেস, নাহলে সৎ FAIL।
                    val toolLoop = loopDetector.recordToolCall(a.action, "${a.targetId}:${a.appName}:${a.text.take(40)}")
                    if (toolLoop >= 1 && a.action != "WAIT") {
                        lastReflectionNote = "Your previous action repeated an identical call. Change the element, tool, or approach now."
                    }
                    if (toolLoop >= 2 && a.action != "WAIT") {
                        if (askRounds < StuckPolicy.MAX_QUESTIONS_PER_TASK) {
                            val q = "একই অ্যাকশন (${label(a.action)}) কয়েকবার ব্যর্থ হয়েছে। ${a.reason.ifBlank { "এই পদ্ধতিতে অগ্রগতি হচ্ছিল না।" }} আপনি কি সঠিক নাম/নির্দেশনা বলতে পারবেন? না বললে কাজটি বন্ধ করে ফলাফল জানাব।"
                            stateMachine.transitionTo(AgentState.WAITING_FOR_CONFIRMATION, q)
                            chatHistory.addLast("U: $command\nA (repeated action failed, asking user): $q")
                            while (chatHistory.size > 6) chatHistory.removeFirst()
                            askRounds++
                            postAnswer(q, prefs.autoSpeakEnabled || prefs.conversationMode || origin == ExecutionOrigin.FLOATING_BUBBLE, true)
                            postStatus("আটকে গেছি — আপনার উত্তর লাগবে (${ASK_TIMEOUT_MS / 1000} সেকেন্ড)", "ASK")
                            awaitingClarification = true
                            val answer = waitForUserAnswer(ASK_TIMEOUT_MS)
                            awaitingClarification = false
                            loopDetector.resetToolRepeat()
                            stuckAskCooldown = 2
                            if (answer != null) {
                                postLog("[TOOLLOOP-ASK] User answered: ${answer.take(80)}")
                                toolOutputs.add("USER_ANSWER: $answer")
                                taskNotetaker.recordFact("user_answer", answer)
                                addFailureLesson("tool_loop", "identical ${a.action} failed repeatedly; user said: ${answer.take(60)}")
                                lastReflectionNote = "The user answered: \"$answer\". Continue the SAME task with a visibly DIFFERENT approach; never invent data."
                                postStatus("উত্তর পাওয়া গেছে — নতুন পথে চালু", "AGENT")
                                continue
                            }
                        }
                        finalStatus = "FAIL"
                        finalSummary = HonestReportBuilder.buildFailure(
                            baseSummary = "একই অ্যাকশন (${a.action}) বারবার ব্যর্থ হচ্ছিল — নিরাপত্তার জন্য থামানো হলো।",
                            blocker = "একই পদ্ধতিতে অগ্রগতি সম্ভব নয়।",
                            milestones = taskStateTracker.milestonesSnapshot(),
                            stepsUsed = stepCount, stepsBudget = MAX_STEPS, questionsAsked = askRounds
                        )
                        stateMachine.transitionTo(AgentState.FAILED, "Tool call loop")
                        postAnswer(finalSummary, true, false)
                        break
                    }

                    if (service == null && a.action in UI_ACTIONS) {
                        finalStatus = "FAIL"; finalSummary = "Accessibility বন্ধ আছে। Permission Center থেকে চালু করুন।"
                        stateMachine.transitionTo(AgentState.FAILED, "Accessibility off")
                        postAnswer(finalSummary, prefs.autoSpeakEnabled, false)
                        break
                    }

                    postLog("[$step] ${a.action} (${result.usedModel})")
                    postPlan(executionPlan.formatCompact().ifBlank { planText }, "${label(a.action)} ${a.appName} ${a.reason}".trim().take(90))
                    lastExecutedAction = a.action
                    recentSteps.add("${a.action} id=${a.targetId} app=${a.appName} txt=${a.text.take(25)}")

                    val actionSig = "${a.action}:${a.targetId}:${a.text.take(24)}"
                    if (a.action in UI_ACTIONS) {
                        val pruneCheck = stalenessGuard.checkCandidatePruned(perceivedFp, actionSig)
                        if (pruneCheck.shouldPrune) {
                            postLog("[CANDID] ${pruneCheck.escalationHint}")
                            lastReflectionNote = pruneCheck.escalationHint
                            toolOutputs.add(pruneCheck.escalationHint)
                            continue
                        }
                        if (service != null) {
                            val (liveScreen, _) = service.readCompactScreen()
                            val livePkg = service.getCurrentPackageName()
                            val liveFp = stalenessGuard.computeFingerprint(livePkg, liveScreen)
                            val stale = stalenessGuard.checkPreDispatchStaleness(currentPkg, perceivedFp, livePkg, liveFp, a.action)
                            if (stale.isStale) {
                                postLog("[TEMPORAL] ${stale.reason}")
                                toolOutputs.add("TEMPORAL_RETRY: ${stale.reason}")
                                continue
                            }
                        }
                        stalenessGuard.recordBeforeAction(perceivedFp, actionSig)
                    }

                    when (a.action) {
                        "ASK_CONFIRM" -> {
                            // v10.3: ইন্টার‌্যাক্টিভ ক্লারিফিকেশন — প্রশ্ন বলে ইউজারের ভয়েস উত্তরের অপেক্ষা;
                            // উত্তর পেলে একই টাস্ক চালু থাকে (আগে প্রশ্ন করলেই টাস্ক বন্ধ হয়ে যেত)
                            val question = a.text.ifBlank { a.reason }.ifBlank { "আপনার কাছে কিছু জানতে চাই।" }
                            stateMachine.transitionTo(AgentState.WAITING_FOR_CONFIRMATION, question)
                            chatHistory.addLast("U: $command\nA (question to user): $question")
                            while (chatHistory.size > 6) chatHistory.removeFirst()
                            askRounds++
                            postAnswer(question, prefs.autoSpeakEnabled || prefs.conversationMode || origin == ExecutionOrigin.FLOATING_BUBBLE, true)
                            postStatus("আপনার উত্তরের অপেক্ষায় — বলুন বা লিখুন (${ASK_TIMEOUT_MS / 1000} সেকেন্ড)", "ASK")
                            awaitingClarification = true
                            val answer = waitForUserAnswer(ASK_TIMEOUT_MS)
                            awaitingClarification = false
                            if (answer != null) {
                                postLog("[ASK] User answered: ${answer.take(80)}")
                                toolOutputs.add("USER_ANSWER: $answer")
                                taskNotetaker.recordFact("user_answer", answer)
                                chatHistory.addLast("U (answer): $answer")
                                while (chatHistory.size > 6) chatHistory.removeFirst()
                                lastReflectionNote = "The user answered your question: \"$answer\". Continue the SAME task using this answer; never invent data the user did not give."
                                stuckAskCooldown = 1   // v10.5: নতুন পথ প্রমাণের সুযোগ — সাথে সাথে stuck-ask নয়
                                postStatus("উত্তর পাওয়া গেছে — একই কাজ চালু", "AGENT")
                                continue
                            }
                            if (askRounds >= 2) {
                                finalStatus = "ASK_TIMEOUT"
                                finalSummary = "আপনার উত্তর পাওয়া যায়নি, তাই কাজটি থামিয়ে দিয়েছি। আমার প্রশ্ন ছিল: $question — চাইলে আবার কমান্ড দিন।"
                                stateMachine.transitionTo(AgentState.FAILED, "Ask timeout")
                                postAnswer(finalSummary, true, false)
                                break
                            }
                            toolOutputs.add("ASK_TIMEOUT: user did not answer within ${ASK_TIMEOUT_MS / 1000}s.")
                            lastReflectionNote = "User did not answer. If the task cannot proceed without the answer, ASK_CONFIRM once more or FAIL honestly with the exact blocker — never pretend success."
                            continue
                        }
                        "DONE" -> {
                            // v10.3 Honest-Completion Gate: প্রমাণ ছাড়া DONE গ্রহণ নয় — ভুয়া "টাস্ক কমপ্লিট" বন্ধ
                            val gate = TaskCompletionGate.evaluate(command, toolOutputs, doneRejects, stepCount)
                            if (gate.first == TaskCompletionGate.Decision.REJECT && doneRejects < 1) {
                                doneRejects++
                                postLog("[DONE-GATE] ${gate.second.take(140)}")
                                toolOutputs.add("DONE_REJECTED: ${gate.second}")
                                addFailureLesson("gate", "fake DONE rejected: ${gate.second.take(70)}")
                                lastReflectionNote = "${gate.second} NEVER claim DONE without on-screen or tool proof."
                                postStatus("যাচাই চলছে — সফল হওয়ার প্রমাণ পাইনি", "VERIFY")
                                continue
                            }
                            if (gate.first == TaskCompletionGate.Decision.REJECT) {
                                finalStatus = "FAIL"
                                finalSummary = "কাজটি সত্যিই সম্পন্ন হয়েছে কিনা যাচাই করা যায়নি, তাই সফল ঘোষণা করছি না। ${gate.second.take(180)}"
                                stateMachine.transitionTo(AgentState.FAILED, "Unverified completion")
                                postAnswer(finalSummary, true, false)
                                break
                            }
                            finalStatus = "DONE"
                            // v10.5: সৎ রিপোর্ট — ফলাফল + যাচাইকৃত প্রমাণ (OpenAI/OpenAdapt স্কিমা)
                            finalSummary = HonestReportBuilder.buildDone(
                                baseSummary = a.answer.ifBlank { a.reason.ifBlank { "কাজ সম্পন্ন হয়েছে।" } },
                                evidence = lastGoodToolLine,
                                stepsUsed = stepCount
                            )
                            stateMachine.transitionTo(AgentState.COMPLETED, "Verified done")
                            memoryDb.clearCheckpoint(executionPlan.id)
                            if (!prefs.anonymousMode && recordedTrajectory.isNotEmpty()) {
                                MacroTrajectoryCache.recordSuccessfulTrajectory(appContext, command, recordedTrajectory)
                            }
                            chatHistory.addLast("U: $command\nA: $finalSummary")
                            while (chatHistory.size > 6) chatHistory.removeFirst()
                            postAnswer(finalSummary, prefs.autoSpeakEnabled, prefs.conversationMode)
                            break
                        }
                        "FAIL" -> {
                            finalStatus = "FAIL"
                            // v10.5: সৎ ব্যর্থতা-রিপোর্ট — যতদূর হয়েছে + বাধা + পরের ধাপ
                            finalSummary = HonestReportBuilder.buildFailure(
                                baseSummary = a.answer.ifBlank { a.reason.ifBlank { "কাজটি করা যায়নি।" } },
                                blocker = a.reason,
                                milestones = taskStateTracker.milestonesSnapshot(),
                                stepsUsed = stepCount, stepsBudget = MAX_STEPS, questionsAsked = askRounds
                            )
                            stateMachine.transitionTo(AgentState.FAILED, finalSummary)
                            postAnswer(finalSummary, prefs.autoSpeakEnabled, false)
                            break
                        }
                        else -> {
                            stateMachine.transitionTo(AgentState.EXECUTING, a.action)
                            val args = JSONObject().apply {
                                put("target_id", a.targetId); put("x", a.x); put("y", a.y)
                                put("value", a.value); put("second_value", a.secondValue); put("flag", a.flag)
                                put("text", a.text); put("url", a.url); put("app_name", a.appName)
                                put("phone_number", a.phoneNumber); put("stream", a.stream)
                            }
                            val execResult = dispatcher.dispatch(
                                toolName = a.action,
                                arguments = args,
                                origin = origin,
                                confirmBeforeSend = prefs.confirmBeforeSend,
                                userConfirmed = userConfirmedSensitive,
                                confirmationToken = confirmationToken
                            )

                            if (execResult.errorCategory == ErrorCategory.SECURITY_BLOCKED) {
                                finalStatus = "CONFIRM"
                                finalSummary = execResult.output
                                stateMachine.transitionTo(AgentState.WAITING_FOR_CONFIRMATION, finalSummary)
                                execResult.confirmationToken?.let { tok ->
                                    mainHandler.post { listeners.forEach { it.onConfirmationRequired(tok, finalSummary, command) } }
                                }
                                postAnswer(finalSummary, prefs.autoSpeakEnabled, false)
                                break
                            }

                            stateMachine.transitionTo(AgentState.VERIFYING, a.action)
                            if (execResult.status != ExecutionStatus.FAILED && execResult.output.isNotBlank()) {
                                taskNotetaker.recordToolResult(a.action, execResult.output)
                            }
                            // v10.5: normalized error-streak (mobile-use failure_streak.py) —
                            // একই টুল + একই এরর ২ বার হলে ব্রেইনকে strategy-switch নোট; সফল হলে streak ভাঙো
                            if (execResult.status == ExecutionStatus.FAILED || execResult.output.startsWith("ERR:")) {
                                val errStreak = loopDetector.recordError(a.action, execResult.output)
                                if (errStreak == StuckPolicy.ERROR_STREAK_SWITCH) {
                                    toolOutputs.add("STRATEGY_SWITCH_REQUIRED: ${a.action} failed ${errStreak}x with the same error — change element/tool/approach, or ASK_CONFIRM.")
                                    addFailureLesson("tool_err", "${a.action}: ${execResult.output.take(80)}")
                                    postLog("[ERR-STREAK] ${a.action} x$errStreak: ${execResult.output.take(60)}")
                                }
                            } else {
                                loopDetector.clearErrorStreak()
                                if (execResult.output.isNotBlank()) {
                                    lastGoodToolLine = "${a.action}: ${execResult.output.take(70)}"
                                }
                            }
                            if (a.action in UI_ACTIONS && service != null) {
                                delay(AdaptiveStepPacer.delayAfterActionMs(a.action).coerceAtLeast(250L) + healthPolicy.extraCooldownMs)
                                val (afterScreen, _) = service.readCompactScreen()
                                val afterPkg = service.getCurrentPackageName()
                                val changed = VerificationEngine.verifyUiTransition(screenText, afterScreen, currentPkg, afterPkg)
                                val reflection = actionReflector.reflect(a.action, currentPkg, screenText, afterPkg, afterScreen)
                                if (reflection.outcome == ActionReflector.Outcome.PROGRESSED && execResult.status != ExecutionStatus.FAILED) {
                                    executionPlan = TaskPlanner.advanceCurrentSubgoal(executionPlan, a.action)
                                } else if (reflection.outcome != ActionReflector.Outcome.PROGRESSED) {
                                    // v10.5: Reflexion lesson — ব্যর্থ অ্যাকশন মনে রাখা হয়, রিপোর্টেও ওঠে
                                    addFailureLesson("reflect", "${a.action} → ${reflection.outcome.name}: ${reflection.feedbackForBrain.take(60)}")
                                }
                                taskStateTracker.recordTransition(a.action, reflection.outcome.name, executionPlan.currentStep()?.description.orEmpty())
                                if (reflection.feedbackForBrain.isNotBlank()) {
                                    lastReflectionNote = reflection.feedbackForBrain
                                    if (reflection.outcome == ActionReflector.Outcome.ESCALATE_TO_PLANNER) {
                                        postLog("[REFLECTOR] Level-2 Planner Escalation (${reflection.consecutiveNoEffect}x NO_EFFECT)")
                                    }
                                }
                                val afterFp = stalenessGuard.computeFingerprint(afterPkg, afterScreen)
                                val postPrune = stalenessGuard.recordAfterAction(afterFp)
                                if (postPrune.shouldPrune) {
                                    lastReflectionNote = listOf(lastReflectionNote, postPrune.escalationHint).filter { it.isNotBlank() }.joinToString(" | ")
                                }
                                if (execResult.status != ExecutionStatus.FAILED) {
                                    recordedTrajectory.add(MacroTrajectoryCache.MacroStep(a.action, a.appName, a.text, a.url, afterPkg))
                                }
                                toolOutputs.add("${a.action}[${execResult.status}]: ${execResult.output} (screenChanged=$changed, reflect=${reflection.outcome.name})")
                            } else {
                                toolOutputs.add("${a.action}[${execResult.status}]: ${execResult.output}")
                            }

                            // Terminal direct communication actions report verified status cleanly
                            if (a.action in setOf("CALL", "SEND_SMS")) {
                                finalStatus = if (execResult.status == ExecutionStatus.FAILED) "FAIL" else "DONE"
                                finalSummary = execResult.output
                                stateMachine.transitionTo(if (finalStatus == "DONE") AgentState.COMPLETED else AgentState.FAILED, finalSummary)
                                postAnswer(finalSummary, true, false)
                                break
                            }
                        }
                    }
                }
                if (finalStatus == "INCOMPLETE") {
                    finalSummary = HonestReportBuilder.buildFailure(
                        baseSummary = "$MAX_STEPS ধাপ শেষ করেও কাজটি সম্পন্ন হয়নি।",
                        blocker = "স্টেপ-বাজেট ফুরিয়ে গেছে।",
                        milestones = taskStateTracker.milestonesSnapshot(),
                        stepsUsed = stepCount, stepsBudget = MAX_STEPS, questionsAsked = askRounds
                    )
                    stateMachine.transitionTo(AgentState.FAILED, "Max steps reached")
                    postAnswer(finalSummary, true, false)
                }
            } finally {
                if (!isActive) { finalStatus = "STOPPED"; finalSummary = "Stopped." }
                if (!prefs.anonymousMode) {
                    if (prefs.memoryEnabled && finalStatus in setOf("DONE", "FAIL", "INCOMPLETE")) {
                        SelfEvolutionEngine.recordOutcome(
                            db = memoryDb,
                            command = command,
                            primaryPackage = lastActivePkg,
                            stepsExecuted = recentSteps,
                            succeeded = finalStatus == "DONE",
                            failureReason = if (finalStatus == "DONE") "" else finalSummary
                        )
                    }
                    memoryDb.addTask(command, finalStatus, finalSummary, stepCount)
                    memoryDb.addVoiceHistory(command, specialist.name, finalSummary, if (finalStatus in setOf("FAIL", "ERROR")) finalSummary else "")
                }
                mainHandler.post { pill?.hide() }
                postStatus(finalStatus, finalStatus)
                postLog("<<< ($finalStatus): ${finalSummary.take(120)}")
            }
        }
    }

    private fun buildToolRegistry(appContext: Context, memoryDb: LocalMemoryDb): ToolRegistry {
        val reg = ToolRegistry()
        val svc = { AgentAccessibilityService.instance }

        reg.register(ToolSpec("OPEN_APP", "Launch an Android app by name", mapOf("app_name" to "string"),
            validator = { if (it.optString("app_name").isBlank()) ToolValidationResult(false, "app_name required") else ToolValidationResult(true) },
            executor = { val ok = AppLauncher.launchApp(appContext, it.optString("app_name")); delay(1600); if (ok) "Opened ${it.optString("app_name")}" else "ERR: App not found" }))

        reg.register(ToolSpec("OPEN_URL", "Open a URL in browser", mapOf("url" to "string"),
            validator = { if (it.optString("url").isBlank()) ToolValidationResult(false, "url required") else ToolValidationResult(true) },
            executor = { val ok = AppLauncher.openUrl(appContext, it.optString("url"), it.optString("app_name")); delay(2200); if (ok) "Opened URL" else "ERR: Could not open URL" }))

        reg.register(ToolSpec("WEB_RESEARCH", "Fetch web search results or extract a webpage", mapOf("text" to "query", "url" to "optional url"),
            timeoutMs = 20_000L,
            executor = { args ->
                val url = args.optString("url").trim()
                val query = args.optString("text").trim()
                if (url.isNotBlank()) {
                    val page = ResearchAgent.fetchAndExtract(url)
                    if (page.error != null) "ERR: ${page.error}"
                    else {
                        memoryDb.saveResearchNote(page.title.ifBlank { url }, page.summaryText.take(600), listOf(url))
                        "WEB_DATA[${page.title}]: ${page.summaryText.take(900)}"
                    }
                } else if (query.isNotBlank()) {
                    val hits = ResearchAgent.searchWebLite(query, 4)
                    if (hits.isEmpty()) "No web results found for $query"
                    else {
                        val firstPage = ResearchAgent.fetchAndExtract(hits.first().first)
                        memoryDb.saveResearchNote(query, firstPage.summaryText.take(600), hits.map { it.first })
                        "SOURCES: ${hits.joinToString(", ") { it.first }}\nTOP_SUMMARY: ${firstPage.summaryText.take(800)}"
                    }
                } else "ERR: query or url required"
            }))

        reg.register(ToolSpec("READ_FILE", "Read text from a local TXT/CSV/JSON/DOCX/PDF file", mapOf("text" to "file_path"),
            validator = { if (it.optString("text").isBlank()) ToolValidationResult(false, "file path required") else ToolValidationResult(true) },
            executor = { FileReaderHelper.readFileText(it.optString("text")) }))

        reg.register(ToolSpec("YOUTUBE_SEARCH", "Search YouTube", mapOf("text" to "query"),
            executor = { val ok = AppLauncher.openYouTubeSearch(appContext, it.optString("text")); delay(2000); if (ok) "YouTube search opened" else "ERR: YouTube failed" }))

        reg.register(ToolSpec("PLAYSTORE_SEARCH", "Search Play Store", mapOf("text" to "query"),
            executor = { val ok = AppLauncher.openPlayStoreSearch(appContext, it.optString("text")); delay(1800); if (ok) "Play Store opened" else "ERR: Play Store failed" }))

        reg.register(ToolSpec("WHATSAPP_SEND", "Draft WhatsApp message", mapOf("phone_number" to "contact", "text" to "message"),
            riskLevel = RiskLevel.HIGH,
            executor = { val ok = AppLauncher.openWhatsAppChatWithMessage(appContext, it.optString("phone_number"), it.optString("text")); delay(2000); if (ok) "WhatsApp chat opened" else "ERR: Contact/WhatsApp missing" }))

        // v10.3: নাম থেকে ডিভাইস-কনটাক্ট রেজলভ — মেসেজিং টাস্কে অন্ধ WhatsApp-সার্চের বদলে নির্ভরযোগ্য পথ
        reg.register(ToolSpec("LOOKUP_CONTACT", "Resolve a person's name to a phone number from device contacts (fuzzy match)", mapOf("text" to "contact name"),
            executor = { args ->
                val q = args.optString("text").trim()
                if (q.isEmpty()) "ERR: contact name required"
                else if (!ContactsHelper.canReadContacts(appContext)) "ERR: READ_CONTACTS permission missing — Permission Center থেকে Contacts চালু করুন, নাহলে ASK_CONFIRM দিয়ে ইউজারের কাছে সরাসরি নম্বর চান"
                else {
                    val num = ContactsHelper.findPhoneNumber(appContext, q)
                    if (num == null) "CONTACT_NOT_FOUND: no device contact matching '$q' — ASK_CONFIRM দিয়ে ইউজারকে সঠিক নাম/নম্বর জিজ্ঞেস করুন; নিজে বানিয়ে নেবেন না"
                    else "CONTACT_FOUND: '$q' → $num — WHATSAPP_SEND/CALL/SEND_SMS এ phone_number=$num ব্যবহার করুন"
                }
            }))

        reg.register(ToolSpec("SHARE_TEXT", "Open Android share sheet", mapOf("text" to "text"),
            executor = { if (AppLauncher.shareText(appContext, it.optString("text"))) "Share sheet opened" else "ERR: Share failed" }))

        // UI Automation Tools
        reg.register(ToolSpec("CLICK", "Click UI element by target_id or normalized x,y", mapOf("target_id" to "int", "x" to "0..1000", "y" to "0..1000"),
            executor = { args ->
                val node = currentRefs.getOrNull(args.optInt("target_id", -1))
                val ok = if (node != null) svc()?.clickNode(node) == true else svc()?.tapNormalized(args.optInt("x", -1), args.optInt("y", -1)) == true
                if (ok) "Clicked" else "ERR: CLICK failed"
            }))

        reg.register(ToolSpec("DOUBLE_CLICK", "Double-click UI element", mapOf("target_id" to "int"),
            executor = { args ->
                val node = currentRefs.getOrNull(args.optInt("target_id", -1))
                if (node != null && svc()?.doubleClickNode(node) == true) "Double-clicked" else "ERR: DOUBLE_CLICK failed"
            }))

        reg.register(ToolSpec("LONG_PRESS", "Long-press UI element", mapOf("target_id" to "int", "x" to "int", "y" to "int"),
            executor = { args ->
                val node = currentRefs.getOrNull(args.optInt("target_id", -1))
                val ok = node?.let { svc()?.longPressNode(it) } ?: svc()?.tapNormalized(args.optInt("x", -1), args.optInt("y", -1), true) ?: false
                if (ok) "Long-pressed" else "ERR: LONG_PRESS failed"
            }))

        reg.register(ToolSpec("TYPE", "Type text into target node", mapOf("target_id" to "int", "text" to "string"),
            riskLevel = RiskLevel.MEDIUM,
            executor = { args ->
                val node = currentRefs.getOrNull(args.optInt("target_id", -1))
                val ok = node?.let { svc()?.typeText(it, args.optString("text")) } ?: svc()?.typeIntoFocused(args.optString("text")) ?: false
                if (ok) "Typed text" else "ERR: TYPE failed or blocked on password field"
            }))

        reg.register(ToolSpec("KEYBOARD_TYPE", "Type into focused input", mapOf("text" to "string"),
            riskLevel = RiskLevel.MEDIUM,
            executor = { if (svc()?.typeIntoFocused(it.optString("text")) == true) "Typed" else "ERR: No editable field" }))

        reg.register(ToolSpec("CLICK_AND_TYPE", "Click node then type", mapOf("target_id" to "int", "text" to "string"),
            riskLevel = RiskLevel.MEDIUM,
            executor = { args ->
                val node = currentRefs.getOrNull(args.optInt("target_id", -1)) ?: return@ToolSpec "ERR: Node not found"
                svc()?.clickNode(node); delay(320)
                if (svc()?.typeText(node, args.optString("text")) == true) "Clicked and typed" else "ERR: Type failed"
            }))

        reg.register(ToolSpec("PRESS_ENTER", "Press IME enter/search", emptyMap(),
            executor = { val ok = svc()?.pressEnterOrSearch() == true; delay(1600); if (ok) "Enter pressed" else "ERR: Enter failed" }))
        reg.register(ToolSpec("SCROLL_DOWN", "Scroll screen down", emptyMap(), executor = { if (svc()?.scroll(true) == true) "Scrolled down" else "ERR: Scroll failed" }))
        reg.register(ToolSpec("SCROLL_UP", "Scroll screen up", emptyMap(), executor = { if (svc()?.scroll(false) == true) "Scrolled up" else "ERR: Scroll failed" }))
        reg.register(ToolSpec("SWIPE_LEFT", "Swipe left", emptyMap(), executor = { if (svc()?.swipeSide(true) == true) "Swiped left" else "ERR: Swipe failed" }))
        reg.register(ToolSpec("SWIPE_RIGHT", "Swipe right", emptyMap(), executor = { if (svc()?.swipeSide(false) == true) "Swiped right" else "ERR: Swipe failed" }))
        reg.register(ToolSpec("BACK", "Press Back", emptyMap(), executor = { if (svc()?.pressBack() == true) "Back" else "ERR: Back failed" }))
        reg.register(ToolSpec("HOME", "Press Home", emptyMap(), executor = { if (svc()?.pressHome() == true) "Home" else "ERR: Home failed" }))
        reg.register(ToolSpec("OPEN_NOTIFICATIONS", "Open notification shade", emptyMap(), executor = { svc()?.global(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS); "Opened notifications" }))
        reg.register(ToolSpec("RECENTS", "Open recents", emptyMap(), executor = { svc()?.global(AccessibilityService.GLOBAL_ACTION_RECENTS); "Opened recents" }))
        reg.register(ToolSpec("LOCK_SCREEN", "Lock screen", emptyMap(), riskLevel = RiskLevel.HIGH,
            executor = { if (Build.VERSION.SDK_INT >= 28 && svc()?.global(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN) == true) "Locked" else "ERR: Requires Android 9+" }))
        reg.register(ToolSpec("WAIT", "Wait briefly for UI load", emptyMap(), executor = { delay(1600); "Waited" }))

        // System, Productivity, Memory & Communication Tools
        reg.register(ToolSpec("UNDO", "Rollback last reversible change", emptyMap(), executor = { UndoManager.performUndo(appContext) }))
        reg.register(ToolSpec("DAILY_BRIEFING", "Build daily briefing", emptyMap(), executor = { LocalIntentRouter.buildDailyBriefing(appContext) }))
        reg.register(ToolSpec("RUN_MACRO", "Run built-in macro", mapOf("text" to "macro"), executor = { SystemControlHelper.runMacro(appContext, it.optString("text")) }))
        reg.register(ToolSpec("MEDIA_CONTROL", "Control media playback", mapOf("text" to "cmd"), executor = { SystemControlHelper.dispatchMediaControl(appContext, it.optString("text")) }))
        reg.register(ToolSpec("SAVE_MEMORY", "Save personal note or fact", mapOf("text" to "note"), riskLevel = RiskLevel.MEDIUM,
            executor = { val t = it.optString("text"); memoryDb.savePersonalNote(t); memoryDb.upsertLongTermMemory(t.take(40), t); "Saved: $t" }))
        reg.register(ToolSpec("SET_REMINDER", "Schedule reminder", mapOf("text" to "message", "value" to "minutes"), riskLevel = RiskLevel.MEDIUM,
            executor = { SystemControlHelper.scheduleReminder(appContext, it.optString("text"), it.optInt("value", 10)) }))
        reg.register(ToolSpec("READ_CLIPBOARD", "Read clipboard text", emptyMap(), executor = { SystemControlHelper.readClipboard(appContext) }))
        reg.register(ToolSpec("SET_CLIPBOARD", "Copy text to clipboard", mapOf("text" to "text"), riskLevel = RiskLevel.MEDIUM, executor = { SystemControlHelper.writeClipboard(appContext, it.optString("text")) }))
        reg.register(ToolSpec("TAKE_SCREENSHOT", "Save screenshot to gallery", emptyMap(), executor = { svc()?.saveScreenshotToGallery() ?: "ERR: Accessibility OFF" }))
        reg.register(ToolSpec("ALL_APPS_INFO", "List installed apps", emptyMap(), executor = { AppLauncher.getAllAppsInfoDetailed(appContext) }))
        reg.register(ToolSpec("SETTINGS_INFO", "Read device settings summary", emptyMap(), executor = { SystemControlHelper.getSettingsInfoSummary(appContext) }))
        reg.register(ToolSpec("SET_BRIGHTNESS", "Set screen brightness %", mapOf("value" to "1..100"), executor = {
            val out = SystemControlHelper.setBrightness(appContext, it.optInt("value", 50))
            "$out ${SystemControlHelper.currentBrightnessPercent(appContext)?.let { v -> "(verified now: $v%)" } ?: ""}".trim()
        }))
        reg.register(ToolSpec("SET_VOLUME", "Set volume %", mapOf("stream" to "stream", "value" to "0..100"), executor = {
            val stream = it.optString("stream", "media")
            val out = SystemControlHelper.setVolume(appContext, stream, it.optInt("value", 50))
            "$out ${SystemControlHelper.currentVolumePercent(appContext, stream)?.let { v -> "(verified now: $v%)" } ?: ""}".trim()
        }))
        reg.register(ToolSpec("SET_DND", "Toggle Do Not Disturb", mapOf("flag" to "boolean"), riskLevel = RiskLevel.MEDIUM, executor = { SystemControlHelper.setDnd(appContext, it.optBoolean("flag")) }))
        reg.register(ToolSpec("SET_TORCH", "Toggle flashlight", mapOf("flag" to "boolean"), executor = { SystemControlHelper.setTorch(appContext, it.optBoolean("flag")) }))
        reg.register(ToolSpec("SET_ALARM", "Set alarm", mapOf("value" to "hour", "second_value" to "minute", "text" to "label"), riskLevel = RiskLevel.MEDIUM,
            executor = { SystemControlHelper.setAlarm(appContext, it.optInt("value", 7), it.optInt("second_value", 0), it.optString("text")) }))
        reg.register(ToolSpec("SET_TIMER", "Set timer", mapOf("value" to "seconds", "text" to "label"), executor = { SystemControlHelper.setTimer(appContext, it.optInt("value", 60), it.optString("text")) }))
        reg.register(ToolSpec("ANSWER_CALL", "Answer incoming call", emptyMap(), riskLevel = RiskLevel.MEDIUM, executor = { SystemControlHelper.answerCall(appContext) }))
        reg.register(ToolSpec("END_CALL", "End active call", emptyMap(), riskLevel = RiskLevel.MEDIUM, executor = { SystemControlHelper.endCall(appContext) }))
        reg.register(ToolSpec("READ_NOTIFICATIONS", "Read recent notifications", emptyMap(), executor = { AgentNotificationListener.getRecentSummary() }))
        reg.register(ToolSpec("REPLY_NOTIFICATION", "Reply to notification", mapOf("value" to "id", "text" to "reply"), riskLevel = RiskLevel.HIGH,
            executor = { AgentNotificationListener.replyTo(appContext, it.optInt("value", -1), it.optString("text")) }))
        reg.register(ToolSpec("READ_SMS", "Read recent SMS", emptyMap(), executor = { DeviceInfoHelper.readRecentSms(appContext) }))
        reg.register(ToolSpec("READ_CALL_LOG", "Read recent call log", emptyMap(), executor = { DeviceInfoHelper.readRecentCalls(appContext) }))
        reg.register(ToolSpec("LIST_FILES", "List files in folder", mapOf("text" to "folder"), executor = { DeviceInfoHelper.listRecentFiles(it.optString("text", "Download")) }))
        reg.register(ToolSpec("ADD_CALENDAR", "Add calendar event", mapOf("text" to "title", "value" to "minutes"), riskLevel = RiskLevel.MEDIUM,
            executor = { DeviceInfoHelper.addCalendarEvent(appContext, it.optString("text"), it.optInt("value", 10).coerceAtLeast(10)) }))
        reg.register(ToolSpec("GET_BATTERY", "Get battery status", emptyMap(), executor = { DeviceInfoHelper.getBatteryStatus(appContext) }))
        reg.register(ToolSpec("GET_LOCATION", "Get last known location", emptyMap(), executor = { DeviceInfoHelper.getLocationString(appContext) }))
        reg.register(ToolSpec("CALL", "Place phone call", mapOf("phone_number" to "contact_or_number"), riskLevel = RiskLevel.HIGH,
            validator = { if (it.optString("phone_number").isBlank()) ToolValidationResult(false, "phone_number required") else ToolValidationResult(true) },
            executor = { val ok = ContactsHelper.placeCall(appContext, it.optString("phone_number")); if (ok) "কল দেওয়া হচ্ছে: ${it.optString("phone_number")}" else "ERR: কনট্যাক্ট পাওয়া যায়নি।" }))
        reg.register(ToolSpec("SEND_SMS", "Send SMS message", mapOf("phone_number" to "contact_or_number", "text" to "message"), riskLevel = RiskLevel.HIGH,
            validator = { if (it.optString("phone_number").isBlank() || it.optString("text").isBlank()) ToolValidationResult(false, "phone_number and text required") else ToolValidationResult(true) },
            executor = { val ok = ContactsHelper.sendSms(appContext, it.optString("phone_number"), it.optString("text")); if (ok) "SMS পাঠানো হয়েছে: ${it.optString("phone_number")}" else "ERR: SMS পাঠানো যায়নি।" }))

        reg.register(ToolSpec("DOWNLOAD_FILE", "Download accessible HTTPS file/image/poster to Downloads/Ostad", mapOf("url" to "https url", "text" to "optional filename"), riskLevel = RiskLevel.MEDIUM, executor = { a ->
            FileManagerHelper.downloadFile(appContext, a.optString("url"), a.optString("text"))
        }))
        reg.register(ToolSpec("SEARCH_FILES", "Search user files in Downloads", mapOf("text" to "query"), riskLevel = RiskLevel.LOW, executor = { a ->
            val dir = android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS)
            val hits = FileManagerHelper.searchFiles(dir, a.optString("text"), 15)
            if (hits.isEmpty()) "No matching files found." else hits.joinToString("\n") { it.name }
        }))
        reg.register(ToolSpec("CREATE_FOLDER", "Create folder at path", mapOf("text" to "path"), riskLevel = RiskLevel.MEDIUM, executor = { a ->
            FileManagerHelper.createFolder(a.optString("text"))
        }))
        reg.register(ToolSpec("DELETE_FILE", "Delete a single file (requires confirmation)", mapOf("text" to "path"), riskLevel = RiskLevel.HIGH, executor = { a ->
            FileManagerHelper.deleteFileSafe(a.optString("text"))
        }))
        reg.register(ToolSpec("STORAGE_SUMMARY", "Check free device storage", emptyMap(), riskLevel = RiskLevel.LOW, executor = {
            FileManagerHelper.getStorageSummary()
        }))
        reg.register(ToolSpec("ADD_TODO", "Add a to-do task", mapOf("text" to "task title"), riskLevel = RiskLevel.MEDIUM, executor = { a ->
            val t = a.optString("text").trim()
            if (t.isEmpty()) "ERR: missing task title" else { memoryDb.addTodo(t); "To-Do added: $t" }
        }))
        reg.register(ToolSpec("LIST_TODOS", "List pending to-do tasks", emptyMap(), riskLevel = RiskLevel.LOW, executor = {
            val todos = memoryDb.getTodos(false)
            if (todos.isEmpty()) "কোনো পেন্ডিং To-Do নেই।" else todos.joinToString("\n") { "#${it.id}: ${it.title}" }
        }))
        reg.register(ToolSpec("COMPLETE_TODO", "Mark a to-do task done by id", mapOf("value" to "todo id"), riskLevel = RiskLevel.MEDIUM, executor = { a ->
            val id = a.optLong("value", -1L)
            if (id <= 0L) "ERR: invalid todo id" else if (memoryDb.completeTodo(id)) "Completed To-Do #$id" else "ERR: To-Do #$id not found"
        }))

        // Ostad v10.0 Full Android Device Control Tools
        reg.register(ToolSpec("OPEN_QUICK_SETTINGS", "Open Android Quick Settings shade", emptyMap(), riskLevel = RiskLevel.LOW, executor = {
            if (svc()?.openQuickSettings() == true) "Opened Quick Settings" else "ERR: Quick Settings failed"
        }))
        reg.register(ToolSpec("DISMISS_NOTIFICATION_SHADE", "Close notification/quick-settings shade", emptyMap(), riskLevel = RiskLevel.LOW, executor = {
            if (svc()?.dismissNotificationShade() == true) "Dismissed notification shade" else "ERR: Dismiss shade failed"
        }))
        reg.register(ToolSpec("POWER_DIALOG", "Open Android Power menu dialog", emptyMap(), riskLevel = RiskLevel.HIGH, executor = {
            if (svc()?.openPowerDialog() == true) "Opened Power dialog" else "ERR: Power dialog failed"
        }))
        reg.register(ToolSpec("TOGGLE_SPLIT_SCREEN", "Toggle Android multi-window split screen", emptyMap(), riskLevel = RiskLevel.LOW, executor = {
            if (svc()?.toggleSplitScreen() == true) "Toggled split screen" else "ERR: Split screen unavailable"
        }))
        reg.register(ToolSpec("PINCH_ZOOM", "Two-finger pinch zoom in (flag=true) or out (flag=false)", mapOf("flag" to "zoomIn"), riskLevel = RiskLevel.LOW, executor = { a ->
            val zoomIn = a.optBoolean("flag", true)
            if (svc()?.pinchZoom(zoomIn) == true) (if (zoomIn) "Pinch zoomed in" else "Pinch zoomed out") else "ERR: Pinch zoom failed"
        }))
        reg.register(ToolSpec("DRAG_DROP", "Drag from (x,y) to (value,second_value) in 0..1000 normalized coords", mapOf("x" to "startX", "y" to "startY", "value" to "endX", "second_value" to "endY"), riskLevel = RiskLevel.LOW, executor = { a ->
            val ok = svc()?.dragNormalized(a.optInt("x", 500), a.optInt("y", 500), a.optInt("value", 500), a.optInt("second_value", 250)) == true
            if (ok) "Dragged gesture" else "ERR: Drag gesture failed"
        }))
        reg.register(ToolSpec("CLICK_BY_TEXT", "Find and click any visible element by text/label across all windows", mapOf("text" to "visible label"), riskLevel = RiskLevel.LOW, executor = { a ->
            val q = a.optString("text").trim()
            if (q.isEmpty()) "ERR: text required" else if (svc()?.clickByText(q) == true) "Clicked '$q'" else "ERR: Element '$q' not found"
        }))
        reg.register(ToolSpec("SCROLL_TO_TEXT", "Scroll up to 4 times to locate an off-screen element by text", mapOf("text" to "target text"), riskLevel = RiskLevel.LOW, executor = { a ->
            svc()?.scrollToText(a.optString("text").trim(), 4) ?: "ERR: Accessibility OFF"
        }))
        reg.register(ToolSpec("OPEN_SYSTEM_SETTINGS", "Deep-link directly to an Android Settings panel (wifi, bluetooth, display, sound, battery, apps, etc.)", mapOf("text" to "panel"), riskLevel = RiskLevel.LOW, executor = { a ->
            SystemControlHelper.openSystemSettings(appContext, a.optString("text", "default"))
        }))
        reg.register(ToolSpec("MAPS_NAVIGATE", "Start Google Maps navigation directly to a destination", mapOf("text" to "destination"), riskLevel = RiskLevel.LOW, executor = { a ->
            val dest = a.optString("text").trim()
            if (dest.isEmpty()) "ERR: destination required" else if (AppLauncher.openMapsNavigation(appContext, dest)) "Maps navigation opened for $dest" else "ERR: Maps unavailable"
        }))
        reg.register(ToolSpec("COMPOSE_EMAIL", "Open email composer pre-filled with recipient, subject, and body", mapOf("phone_number" to "email", "app_name" to "subject", "text" to "body"), riskLevel = RiskLevel.MEDIUM, executor = { a ->
            val to = a.optString("phone_number").trim()
            val subj = a.optString("app_name").trim()
            val body = a.optString("text").trim()
            if (AppLauncher.composeEmail(appContext, to, subj, body)) "Email draft opened for $to" else "ERR: No email app found"
        }))
        reg.register(ToolSpec("WEB_CONTROL", "Control WebHubActivity using pre-mapped shortcuts or JS actions (text=shortcut/click/scroll_down/scroll_up, url=target, app_name=searchTerm)", mapOf("text" to "cmd", "url" to "optional url", "app_name" to "optional search"), riskLevel = RiskLevel.LOW, executor = { a ->
            val cmd = a.optString("text").trim()
            val url = a.optString("url").trim()
            val search = a.optString("app_name").trim()
            when {
                cmd.equals("scroll_down", true) -> if (WebControlBridge.scrollPageJs(true)) "Scrolled web page down" else "ERR: WebHub not open"
                cmd.equals("scroll_up", true) -> if (WebControlBridge.scrollPageJs(false)) "Scrolled web page up" else "ERR: WebHub not open"
                cmd.startsWith("click:", true) -> {
                    val target = cmd.substringAfter(":").trim()
                    if (WebControlBridge.clickByTextJs(target)) "Clicked web element '$target'" else "ERR: WebHub not open"
                }
                else -> {
                    val resolved = url.ifBlank { WebControlBridge.resolveShortcutUrl(cmd, search) ?: "" }
                    if (resolved.isNotBlank()) {
                        if (!WebControlBridge.navigateTo(resolved)) {
                            val i = android.content.Intent(appContext, com.khademul.voiceagent.WebHubActivity::class.java).apply {
                                addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                putExtra("TARGET_URL", resolved)
                                putExtra("TARGET_TITLE", cmd.ifBlank { "Web Hub" })
                            }
                            appContext.startActivity(i)
                        }
                        "Opened in WebHub: $resolved"
                    } else "SITE_MAP: ${WebControlBridge.getCompactSiteMapSummary()}"
                }
            }
        }))
        reg.register(ToolSpec("DEVICE_PROFILE", "Return full device layout, hardware, settings, permissions & installed app count", emptyMap(), riskLevel = RiskLevel.LOW, executor = {
            DeviceProfileIndexer.getCompactProfile(appContext, forceRefresh = true)
        }))
        reg.register(ToolSpec("EXEC_CAPABILITY", "Execute deterministic 1-step Android capability (text=capability_id e.g. youtube_search|whatsapp_chat|maps_search|playstore_search|set_alarm|set_timer|add_calendar_event|settings_page, app_name=target, url=query)", mapOf("text" to "capability_id", "app_name" to "optional target", "url" to "optional query"), riskLevel = RiskLevel.LOW, executor = { a ->
            AppCapabilityRouter.execute(appContext, a.optString("text"), a.optString("app_name"), a.optString("url"))
        }))
        return reg
    }

    fun pause() {
        if (!isRunning || isPaused) return
        isPaused = true
        postStatus("Paused (বলুন 'চালিয়ে যাও' বা 'থামো')", "PAUSED")
        postLog("[PAUSED] Execution paused by user")
    }

    fun resume() {
        if (!isPaused) return
        isPaused = false
        postStatus("Resumed", "AGENT")
        postLog("[RESUMED] Execution resumed by user")
    }

    fun injectLiveSteering(instruction: String) {
        val clean = instruction.trim()
        if (clean.isEmpty() || !isRunning) return
        pendingSteeringQueue.offer(clean)
        if (isPaused) isPaused = false
    }

    fun stop() {
        isPaused = false
        awaitingClarification = false
        pendingSteeringQueue.clear()
        DeepTaskRouter.stop()
        activeJob?.cancel()
        activeJob = null
        mainHandler.post { stopPill?.hide() }
        if (stateMachine.currentState != AgentState.IDLE) {
            stateMachine.transitionTo(AgentState.IDLE, "Stopped")
        }
        postStatus("Ready", "IDLE")
    }

    private fun postStatus(msg: String, badge: String) { mainHandler.post { listeners.forEach { it.onStatus("Status: $msg", badge) } } }
    private fun postLog(line: String) { mainHandler.post { listeners.forEach { it.onLog(line) } } }

    // v11.4 — একই উত্তর বারবার post হলে (duplicate completion path) শুধু একবারই listener-দের যায়।
    // এতে MainActivity + HandsFreeBubble দুটো একসাথে ৩-৪ বার TTS বাজানোর মূল উৎস বন্ধ হয়।
    private var lastAnswerText: String = ""
    private var lastAnswerAtMs: Long = 0L

    private fun postAnswer(answer: String, autoSpeak: Boolean, askFollowUp: Boolean) {
        val now = System.currentTimeMillis()
        val norm = answer.trim()
        if (norm.isNotEmpty() && norm == lastAnswerText && now - lastAnswerAtMs < 6_000L) return
        if (norm.isNotEmpty()) { lastAnswerText = norm; lastAnswerAtMs = now }
        mainHandler.post { listeners.forEach { it.onAnswer(answer, autoSpeak, askFollowUp) } }
    }
    private fun postPlan(p: String, s: String) { mainHandler.post { listeners.forEach { it.onPlan(p, s) } } }
    private fun postCapture(on: Boolean) { mainHandler.post { listeners.forEach { it.onCapture(on) } } }
    private fun postMetrics() { mainHandler.post { listeners.forEach { it.onMetricsChanged() } } }

    private fun label(action: String) = when (action) {
        "OPEN_APP" -> "📱 অ্যাপ খুলছি"
        "OPEN_URL", "YOUTUBE_SEARCH", "PLAYSTORE_SEARCH", "WEB_RESEARCH" -> "🔎 খুঁজছি"
        "READ_FILE" -> "📄 ফাইল পড়ছি"
        "CLICK", "DOUBLE_CLICK", "LONG_PRESS" -> "👆 চাপছি"
        "TYPE", "KEYBOARD_TYPE", "CLICK_AND_TYPE" -> "⌨️ লিখছি"
        "SCROLL_DOWN", "SCROLL_UP", "SWIPE_LEFT", "SWIPE_RIGHT" -> "↕️ স্ক্রল করছি"
        "WAIT" -> "⏳ অপেক্ষা করছি"
        "DONE" -> "✅ যাচাই শেষ"
        else -> "⚙️ কাজ করছি"
    }
}
