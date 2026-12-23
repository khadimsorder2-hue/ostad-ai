package com.khademul.voiceagent

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.khademul.voiceagent.client.GeminiClient
import com.khademul.voiceagent.service.AgentAccessibilityService
import com.khademul.voiceagent.service.UiNodeExtractor
import com.khademul.voiceagent.storage.ChatStore
import com.khademul.voiceagent.storage.SecurePrefs
import com.khademul.voiceagent.util.EntityDetector
import com.khademul.voiceagent.util.HapticHelper
import com.khademul.voiceagent.util.SystemControlHelper
import com.khademul.voiceagent.voice.VoiceActivityDetector
import com.khademul.voiceagent.voice.VoicePlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Ostad v10.0 AI Studio: Persistent AI chat + single-shot & hands-free voice loop
 * with barge-in + two-way translator + screen vision.
 */
class AiChatActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_OPEN_MODE = "OPEN_MODE"
        const val MODE_CHAT = "chat"
        const val MODE_TRANSLATE = "translate"
    }

    private lateinit var prefs: SecurePrefs
    private lateinit var chatDb: ChatStore
    private lateinit var voicePlayer: VoicePlayer
    private val gemini = GeminiClient()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var scrollChat: ScrollView
    private lateinit var llChatMessages: LinearLayout
    private lateinit var scrollSuggestions: HorizontalScrollView
    private lateinit var llSuggestions: LinearLayout
    private lateinit var etChatInput: EditText
    private lateinit var tvChatStatus: TextView
    private lateinit var tvHandsFreeHint: TextView
    private lateinit var chipModeChat: TextView
    private lateinit var chipModeTranslate: TextView
    private lateinit var btnLangToggle: TextView
    private lateinit var btnVoiceLoop: TextView

    private var mode = MODE_CHAT
    private var targetBangla = true
    private var handsFree = false
    private var singleShotListen = false
    private var awaitingAi = false
    private var thinkingWrap: View? = null
    private var speech: SpeechRecognizer? = null
    private val vad = VoiceActivityDetector()

    private val micPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            if (handsFree) {
                tvHandsFreeHint.visibility = View.VISIBLE
                startListening(forceSingleShot = false)
            } else if (singleShotListen) {
                startListening(forceSingleShot = true)
            }
        } else {
            singleShotListen = false
            handsFree = false
            Toast.makeText(this, "মাইক্রোফোন অনুমতি ছাড়া ভয়েস চ্যাট চলবে না।", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = SecurePrefs(this)
        chatDb = ChatStore(this)
        voicePlayer = VoicePlayer(this)
        setContentView(R.layout.activity_ai_chat)
        bindViews()
        when (intent?.getStringExtra(EXTRA_OPEN_MODE)) { MODE_TRANSLATE -> mode = MODE_TRANSLATE }
        applyModeUi()
        loadHistory()
        if (intent?.getBooleanExtra("AUTO_VISION", false) == true) {
            mainHandler.postDelayed({ runVisionQuestion() }, 350)
        }
    }

    private fun bindViews() {
        scrollChat = findViewById(R.id.scrollChat)
        llChatMessages = findViewById(R.id.llChatMessages)
        scrollSuggestions = findViewById(R.id.scrollSuggestions)
        llSuggestions = findViewById(R.id.llSuggestions)
        etChatInput = findViewById(R.id.etChatInput)
        tvChatStatus = findViewById(R.id.tvChatStatus)
        tvHandsFreeHint = findViewById(R.id.tvHandsFreeHint)
        chipModeChat = findViewById(R.id.chipModeChat)
        chipModeTranslate = findViewById(R.id.chipModeTranslate)
        btnLangToggle = findViewById(R.id.btnLangToggle)
        btnVoiceLoop = findViewById(R.id.btnVoiceLoop)

        findViewById<View>(R.id.btnChatSend).setOnClickListener { sendMessage() }
        // Fixed in v10.0: single-shot mic works even when hands-free loop is OFF + barge-in interrupt
        findViewById<View>(R.id.btnChatMic).setOnClickListener {
            HapticHelper.tick(this)
            voicePlayer.interrupt()
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                singleShotListen = true
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            } else {
                startListening(forceSingleShot = !handsFree)
            }
        }
        findViewById<View>(R.id.btnVoiceLoop).setOnClickListener {
            HapticHelper.tick(this)
            toggleHandsFree()
        }
        findViewById<View>(R.id.btnLoopStop).setOnClickListener {
            HapticHelper.tick(this)
            stopHandsFreeLoop()
        }
        findViewById<View>(R.id.btnClearChat).setOnClickListener {
            HapticHelper.tick(this)
            chatDb.clearAll(mode)
            llChatMessages.removeAllViews()
            showSuggestions(emptyList())
            addWelcomeBubble()
            Toast.makeText(this, "চ্যাট হিস্ট্রি মুছে ফেলা হয়েছে।", Toast.LENGTH_SHORT).show()
        }
        findViewById<View>(R.id.btnVisionAsk).setOnClickListener {
            HapticHelper.tick(this)
            val chips = findViewById<View>(R.id.scrollVisionChips)
            if (chips.visibility == View.VISIBLE) {
                chips.visibility = View.GONE
                tvChatStatus.text = if (mode == MODE_CHAT) "প্রিমিয়াম AI • চ্যাট • অনুবাদ • ভিশন" else "অনুবাদ মোড • বাংলা ⇄ English • ভয়েসসহ"
            } else {
                if (mode != MODE_CHAT) setMode(MODE_CHAT)
                chips.visibility = View.VISIBLE
                tvChatStatus.text = "👁 ভিশন মোড — একটি দ্রুত অ্যাকশন বেছে নিন"
            }
        }
        bindVisionChips()
        chipModeChat.setOnClickListener { HapticHelper.tick(this); setMode(MODE_CHAT) }
        chipModeTranslate.setOnClickListener { HapticHelper.tick(this); setMode(MODE_TRANSLATE) }
        btnLangToggle.setOnClickListener {
            HapticHelper.tick(this)
            targetBangla = !targetBangla
            btnLangToggle.text = if (targetBangla) "BN ⇄ EN" else "EN ⇄ BN"
            Toast.makeText(this, "অনুবাদের দিক: ${if (targetBangla) "বাংলা ⇄ English" else "English ⇄ বাংলা"}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun sendMessage() {
        val text = etChatInput.text.toString().trim()
        if (text.isEmpty() || awaitingAi) return
        voicePlayer.interrupt()
        etChatInput.setText("")
        HapticHelper.tick(this)
        sendUserMessage(text)
    }

    private fun sendUserMessage(text: String) {
        addBubble(ChatStore.ROLE_USER, text, persist = true)
        showSuggestions(emptyList())
        when (mode) {
            MODE_CHAT -> dispatchChat(text)
            MODE_TRANSLATE -> dispatchTranslate(text)
        }
    }

    private fun dispatchChat(userText: String) {
        awaitingAi = true
        showThinking()
        val keys = prefs.getApiKeysList()
        val history = chatDb.getContextForPrompt(MODE_CHAT)
        val personality = prefs.customPersonality
        val lang = prefs.language
        val model = prefs.model
        scope.launch {
            val reply = gemini.chat(keys, model, personality, userText, history, lang)
            prefs.incrementApiCallCount()
            withContext(Dispatchers.Main) {
                awaitingAi = false
                hideThinking()
                if (reply.answer.startsWith("ERR")) {
                    showAiReply("সংযোগ সমস্যা: ${reply.answer.removePrefix("ERR:").take(160)}", emptyList())
                } else {
                    chatDb.addMessage(ChatStore.ROLE_AI, reply.answer, MODE_CHAT)
                    showAiReply(reply.answer, reply.suggestions)
                }
            }
        }
    }

    private fun dispatchTranslate(userText: String) {
        awaitingAi = true
        showThinking()
        val keys = prefs.getApiKeysList()
        val target = if (targetBangla)
            "Bangla (বাংলা); but if the text is already Bangla, translate to English instead"
        else
            "English; but if the text is already English, translate to Bangla instead"
        val model = prefs.model
        scope.launch {
            val reply = gemini.translate(keys, model, userText, target)
            prefs.incrementApiCallCount()
            withContext(Dispatchers.Main) {
                awaitingAi = false
                hideThinking()
                chatDb.addMessage(ChatStore.ROLE_AI, reply, MODE_TRANSLATE)
                showAiReply(reply, emptyList(), autoSpeak = true)
            }
        }
    }

    private fun runVisionQuestion(forcedQuestion: String = "") {
        val service = AgentAccessibilityService.instance
        if (service == null) {
            showAiReply("স্ক্রিন ভিশনের জন্য ওস্তাদের Accessibility সার্ভিস চালু করুন (Agent ট্যাব → Accessibility Enable)।", emptyList())
            return
        }
        val question = forcedQuestion.ifEmpty { etChatInput.text.toString().trim() }
        if (question.isNotEmpty()) { addBubble(ChatStore.ROLE_USER, "👁 $question", persist = true); etChatInput.setText("") }
        else addBubble(ChatStore.ROLE_USER, "👁 এই স্ক্রিন বর্ণনা করো", persist = true)
        awaitingAi = true
        showThinking()
        tvChatStatus.text = "স্ক্রিনশট নিয়ে AI-কে দেখাচ্ছি…"
        val keys = prefs.getApiKeysList()
        val model = prefs.model
        val lang = prefs.language
        scope.launch {
            val shot = service.captureCompactScreenshotBase64()
            val screenText = try { service.readCompactScreen().first.take(1800) } catch (_: Exception) { "" }
            val reply = gemini.describeScreen(keys, model, question, screenText, shot, lang)
            prefs.incrementApiCallCount()
            withContext(Dispatchers.Main) {
                awaitingAi = false
                hideThinking()
                chatDb.addMessage(ChatStore.ROLE_AI, reply, MODE_CHAT)
                showAiReply(reply, emptyList())
            }
        }
    }

    private fun toggleHandsFree() {
        handsFree = !handsFree
        if (handsFree) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                tvHandsFreeHint.visibility = View.VISIBLE
                btnVoiceLoop.alpha = 1.0f
                findViewById<View>(R.id.btnLoopStop).visibility = View.VISIBLE
                startListening(forceSingleShot = false)
            } else {
                handsFree = false
                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        } else {
            stopHandsFreeLoop()
        }
    }

    private fun stopHandsFreeLoop() {
        handsFree = false
        singleShotListen = false
        try { speech?.stopListening() } catch (_: Exception) {}
        voicePlayer.interrupt()
        tvHandsFreeHint.visibility = View.GONE
        findViewById<View>(R.id.btnLoopStop).visibility = View.GONE
        btnVoiceLoop.alpha = 0.75f
        tvChatStatus.text = "⏹ লুপ স্টপ করা হয়েছে — \"🎙 লুপ\" চেপে আবার শুরু করুন।"
    }

    private fun ensureSpeech(): Boolean {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            Toast.makeText(this, "এই ফোনে Google Speech সার্ভিস নেই — Offline Voice Pack ইনস্টল করুন।", Toast.LENGTH_LONG).show()
            return false
        }
        if (speech == null) {
            speech = SpeechRecognizer.createSpeechRecognizer(this).apply { setRecognitionListener(recognitionListener) }
        }
        return true
    }

    private fun startListening(forceSingleShot: Boolean = false) {
        if (awaitingAi) return
        if (!handsFree && !forceSingleShot) return
        singleShotListen = forceSingleShot
        if (!ensureSpeech()) {
            handsFree = false
            singleShotListen = false
            tvHandsFreeHint.visibility = View.GONE
            return
        }
        voicePlayer.interrupt()
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, prefs.language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        }
        try {
            speech?.startListening(i)
            tvChatStatus.text = "🎙 শুনছি… বলুন"
        } catch (_: Exception) {
            singleShotListen = false
            tvChatStatus.text = "ভয়েস ইনপুট শুরু করা গেল না।"
        }
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { tvChatStatus.text = "🎙 শুনছি… বলুন" }
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {
            val ev = vad.onRmsSample(rmsdB, System.currentTimeMillis(), voicePlayer.isSpeaking)
            if (ev == VoiceActivityDetector.Event.BARGE_IN && prefs.bargeInEnabled) {
                voicePlayer.interrupt()
            }
        }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() { tvChatStatus.text = "…প্রসেস করছি" }
        override fun onError(error: Int) {
            singleShotListen = false
            val msg = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "আবার বলুন…"
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "একটু অপেক্ষা করুন…"
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    handsFree = false
                    tvHandsFreeHint.visibility = View.GONE
                    "মাইক্রোফোন অনুমতি দরকার।"
                }
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "নেটওয়ার্ক সমস্যা — আবার চেষ্টা করুন।"
                else -> "ভয়েস এরর ($error)"
            }
            tvChatStatus.text = msg
            if (handsFree && !awaitingAi && error != SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                mainHandler.postDelayed({ startListening(forceSingleShot = false) }, 700)
            }
        }
        override fun onResults(results: Bundle?) {
            val wasSingle = singleShotListen
            singleShotListen = false
            val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (spoken.isBlank()) {
                if (handsFree && !awaitingAi && !wasSingle) {
                    mainHandler.postDelayed({ startListening(forceSingleShot = false) }, 500)
                }
                return
            }
            sendUserMessage(spoken)
        }
        override fun onPartialResults(partialResults: Bundle?) {
            val part = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            if (part.isNotBlank()) tvChatStatus.text = "🎙 $part"
        }
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun bindVisionChips() {
        fun chip(id: Int, offline: (() -> Unit)? = null, question: String? = null) {
            findViewById<View>(id).setOnClickListener {
                HapticHelper.tick(this)
                if (offline != null) offline() else runVisionQuestion(question.orEmpty())
            }
        }
        chip(R.id.vcDescribe, question = "")
        chip(R.id.vcRead, question = "এই স্ক্রিনের সব লেখা সম্পূর্ণ পড়ে বাংলায় শুনিয়ে দাও")
        chip(R.id.vcTranslate, question = "এই স্ক্রিনের লেখা বাংলায় অনুবাদ করে দেখাও")
        chip(R.id.vcSummary, question = "এই স্ক্রিনের মূল বিষয় কয়েক লাইনে বাংলায় সামারি করো")
        chip(R.id.vcPhone, offline = { extractScreenEntity(phone = true) })
        chip(R.id.vcOtp, offline = { extractScreenEntity(phone = false) })
        chip(R.id.vcShot, offline = {
            scope.launch {
                val res = AgentAccessibilityService.instance?.saveScreenshotToGallery() ?: "Accessibility OFF — Agent ট্যাব থেকে চালু করুন।"
                withContext(Dispatchers.Main) {
                    addBubble(ChatStore.ROLE_AI, "💾 $res", persist = true)
                }
            }
        })
    }

    private fun extractScreenEntity(phone: Boolean) {
        val text = AgentAccessibilityService.instance?.let {
            UiNodeExtractor.extract(it.rootInActiveWindow).first
        }.orEmpty()
        val e = EntityDetector.detect(text)
        if (phone) {
            if (e.phone != null) {
                addBubble(ChatStore.ROLE_AI, "📞 স্ক্রিনে পাওয়া নম্বর: ${e.phone}\nডায়ালার খুলে দিয়েছি — সিম বেছে কল করুন।", persist = true)
                try { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${e.phone}"))) } catch (_: Exception) {}
            } else addBubble(ChatStore.ROLE_AI, "স্ক্রিনে কোনো ফোন নম্বর পাওয়া যায়নি।", persist = false)
        } else {
            if (e.otp != null) {
                SystemControlHelper.writeClipboard(this, e.otp)
                addBubble(ChatStore.ROLE_AI, "🔢 OTP কপি করা হয়েছে (নিরাপত্তার জন্য স্ক্রিনে লুকানো)।", persist = false)
            } else addBubble(ChatStore.ROLE_AI, "স্ক্রিনে কোনো OTP পাওয়া যায়নি।", persist = false)
        }
    }

    private fun setMode(newMode: String) {
        if (mode == newMode) return
        mode = newMode
        applyModeUi()
        llChatMessages.removeAllViews()
        showSuggestions(emptyList())
        loadHistory()
    }

    private fun applyModeUi() {
        val chatActive = mode == MODE_CHAT
        chipModeChat.setTextColor(Color.parseColor(if (chatActive) "#F1F5F9" else "#94A3B8"))
        chipModeTranslate.setTextColor(Color.parseColor(if (!chatActive) "#F1F5F9" else "#94A3B8"))
        btnLangToggle.visibility = if (chatActive) View.GONE else View.VISIBLE
        tvChatStatus.text = if (chatActive)
            "প্রিমিয়াম AI • চ্যাট • অনুবাদ • ভিশন"
        else "অনুবাদ মোড • বাংলা ⇄ English • ভয়েসসহ"
    }

    private fun loadHistory() {
        val msgs = chatDb.getRecentMessages(mode)
        if (msgs.isEmpty()) { addWelcomeBubble(); return }
        for ((role, text) in msgs) addBubble(role, text, persist = false)
    }

    private fun addWelcomeBubble() {
        val welcome = if (mode == MODE_CHAT)
            "👋 আমি ওস্তাদ v10.0 — আপনার স্বয়ংক্রিয় AI সঙ্গী।\n\n• যেকোনো প্রশ্ন লিখে বা মাইকে বলুন\n• \"🎙 লুপ\" চাপলে হ্যান্ডস-ফ্রি ভয়েস মোড — \"⏹ স্টপ\" দিয়ে বন্ধ করুন\n• \"👁 ভিশন\" চাপলে স্ক্রিন দেখে বর্ণনা/অনুবাদ/সামারি/নম্বর/OTP — দ্রুত চিপ থেকে বেছে নিন\n• Agent Settings-এ \"হ্যান্ডস-ফ্রি বাবল\" চালু করলে যেকোনো স্ক্রিনের উপর বাবল থাকবে — ট্যাপ করে বলুন: \"01XXXXXXXXX এই নম্বর SIM 1 থেকে call dao\"\n\nসব কথা ফোনেই সেভ থাকে।"
        else
            "🌐 অনুবাদ মোড:\n\n• বাংলা লিখলে English-এ, English লিখলে বাংলায় অনুবাদ হবে\n• মাইকে বললেও কাজ করে, অনুবাদ জোরে শুনিয়ে দেওয়া হয়\n• উপরের \"BN ⇄ EN\" দিয়ে দিক বদলান"
        addBubble(ChatStore.ROLE_AI, welcome, persist = false)
    }

    private fun showThinking() {
        hideThinking()
        val tv = TextView(this).apply {
            text = "ওস্তাদ ভাবছে…"
            textSize = 14f
            setTextColor(Color.parseColor("#94A3B8"))
            setBackgroundResource(R.drawable.bg_bubble_ai)
            setPadding(dp(12), dp(9), dp(12), dp(9))
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            gravity = Gravity.START
            addView(tv)
        }
        llChatMessages.addView(wrap)
        thinkingWrap = wrap
        scrollChat.post { scrollChat.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun hideThinking() {
        thinkingWrap?.let { wrap ->
            llChatMessages.removeView(wrap)
            thinkingWrap = null
        }
    }

    private fun showAiReply(answer: String, suggestions: List<String>, autoSpeak: Boolean = false) {
        addBubble(ChatStore.ROLE_AI, answer, persist = false)
        showSuggestions(suggestions)
        val shouldSpeak = autoSpeak || prefs.autoSpeakEnabled || handsFree
        if (shouldSpeak && answer.isNotBlank()) {
            voicePlayer.speak(
                answer, prefs.getApiKeysList(), prefs.voiceEngine, prefs.voicePersona, prefs.language,
                onDone = { if (handsFree && !awaitingAi) mainHandler.postDelayed({ startListening(forceSingleShot = false) }, 450) }
            )
        } else if (handsFree && !awaitingAi) {
            mainHandler.postDelayed({ startListening(forceSingleShot = false) }, 450)
        }
    }

    private fun showSuggestions(list: List<String>) {
        llSuggestions.removeAllViews()
        if (list.isEmpty()) { scrollSuggestions.visibility = View.GONE; return }
        scrollSuggestions.visibility = View.VISIBLE
        for (s in list) {
            val chip = TextView(this).apply {
                text = s
                textSize = 12f
                setTextColor(Color.parseColor("#22D3EE"))
                setBackgroundResource(R.drawable.bg_chip)
                setPadding(dp(14), dp(7), dp(14), dp(7))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { marginEnd = dp(8) }
                setOnClickListener { HapticHelper.tick(this@AiChatActivity); etChatInput.setText(s); sendMessage() }
            }
            llSuggestions.addView(chip)
        }
    }

    private fun addBubble(role: String, text: String, persist: Boolean) {
        val tv = TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(if (role == ChatStore.ROLE_USER) Color.WHITE else Color.parseColor("#F1F5F9"))
            setBackgroundResource(if (role == ChatStore.ROLE_USER) R.drawable.bg_bubble_user else R.drawable.bg_bubble_ai)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            maxWidth = (resources.displayMetrics.widthPixels * 0.82f).toInt()
            setTextIsSelectable(true)
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            gravity = if (role == ChatStore.ROLE_USER) Gravity.END else Gravity.START
            addView(tv)
        }
        tv.setOnLongClickListener {
            SystemControlHelper.writeClipboard(this@AiChatActivity, text)
            Toast.makeText(this@AiChatActivity, "কপি করা হয়েছে।", Toast.LENGTH_SHORT).show()
            true
        }
        llChatMessages.addView(wrap)
        scrollChat.post { scrollChat.fullScroll(ScrollView.FOCUS_DOWN) }
        if (persist) chatDb.addMessage(role, text, mode)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        handsFree = false
        singleShotListen = false
        mainHandler.removeCallbacksAndMessages(null)
        try { speech?.stopListening(); speech?.destroy() } catch (_: Exception) {}
        speech = null
        voicePlayer.release()
        scope.cancel()
        super.onDestroy()
    }
}
