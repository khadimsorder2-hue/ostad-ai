package com.khademul.voiceagent

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.khademul.voiceagent.agent.ExecutionOrigin
import com.khademul.voiceagent.service.AgentOrchestrator
import com.khademul.voiceagent.assistant.OstadVoiceInteractionService
import com.khademul.voiceagent.service.HandsFreeBubbleService
import com.khademul.voiceagent.storage.LocalMemoryDb
import com.khademul.voiceagent.storage.SecurePrefs
import com.khademul.voiceagent.util.ContactsHelper
import com.khademul.voiceagent.util.DeviceProfileIndexer
import com.khademul.voiceagent.util.DiagnosticDoctor
import com.khademul.voiceagent.util.FocusSessionManager
import com.khademul.voiceagent.util.HapticHelper
import com.khademul.voiceagent.util.LocalIntentRouter
import com.khademul.voiceagent.util.NotificationDigest
import com.khademul.voiceagent.util.OfflineNeuralTts
import com.khademul.voiceagent.util.OfflinePackManager
import com.khademul.voiceagent.util.SystemControlHelper
import com.khademul.voiceagent.voice.VoicePlayer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Ostad v10.0 Dedicated Full-Screen Feature Workspace.
 * Every Home feature tile & quick action opens its own dedicated, full-screen
 * Midnight Obsidian Glass workspace rather than a cramped popup or toast.
 */
class FeatureHubActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_FEATURE = "feature"
        const val FEAT_BRIEFING = "briefing"
        const val FEAT_EXPENSE = "expense"
        const val FEAT_FOCUS = "focus"
        const val FEAT_DOCTOR = "doctor"
        const val FEAT_SLEEP = "sleep"
        const val FEAT_DIGEST = "digest"
        const val FEAT_ICE = "ice"
        const val FEAT_QUEUE = "queue"
        const val FEAT_REPLAY = "replay"
        const val FEAT_VOICEPACK = "voicepack"
        const val FEAT_HANDSFREE = "handsfree"

        fun launch(context: Context, feature: String) {
            context.startActivity(Intent(context, FeatureHubActivity::class.java).apply {
                putExtra(EXTRA_FEATURE, feature)
            })
        }
    }

    private lateinit var db: LocalMemoryDb
    private lateinit var prefs: SecurePrefs
    private lateinit var voicePlayer: VoicePlayer
    private lateinit var container: LinearLayout
    private var feature: String = FEAT_BRIEFING
    private val df = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = LocalMemoryDb.getInstance(this)
        prefs = SecurePrefs(this)
        voicePlayer = VoicePlayer(this)
        feature = intent.getStringExtra(EXTRA_FEATURE) ?: FEAT_BRIEFING
        renderScreen()
    }

    override fun onDestroy() {
        voicePlayer.release()
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun glassCard(bgHex: String = "#0E1629", strokeHex: String = "#223252", radiusDp: Int = 18) =
        GradientDrawable().apply {
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(bgHex))
        }

    private fun gradientBtn(startHex: String, endHex: String, radiusDp: Int = 14) =
        GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.parseColor(startHex), Color.parseColor(endHex))
        ).apply { cornerRadius = dp(radiusDp).toFloat() }

    private fun screenMeta(): Pair<String, String> = when (feature) {
        FEAT_BRIEFING -> "☀️ Daily Briefing" to "আজকের লাইভ ব্রিফিং ও সিস্টেম স্ন্যাপশট"
        FEAT_EXPENSE -> "💰 Expense Tracker" to "দৈনিক খরচ হিসাব ও ক্যাটাগরি সামারি"
        FEAT_FOCUS -> "🎯 Focus & Deep Work" to "ডিস্ট্র্যাকশন-ফ্রি ফোকাস সেশন"
        FEAT_DOCTOR -> "🩺 Diagnostic Doctor" to "সম্পূর্ণ সিস্টেম, নেটওয়ার্ক ও AI হেলথ চেক"
        FEAT_SLEEP -> "🌙 Power & Modes" to "স্লিপ, ওয়ার্ক, ব্যাটারি সেভার ও টর্চ কন্ট্রোল"
        FEAT_DIGEST -> "🔔 Notification Digest" to "সব গুরুত্বপূর্ণ নোটিফিকেশনের স্মার্ট সামারি"
        FEAT_ICE -> "🆘 ICE & Emergency SOS" to "জরুরি তথ্য ও ওয়ান-ট্যাপ SOS ভল্ট"
        FEAT_QUEUE -> "📥 Offline Sync Queue" to "অফলাইনে জমে থাকা টাস্ক পরিচালনা করুন"
        FEAT_REPLAY -> "🔁 Task History & Replay" to "আগের যেকোনো কাজ এক ট্যাপে পুনরায় চালান"
        FEAT_VOICEPACK -> "🔊 Voice & Offline TTS" to "অফলাইন বাংলা/ইংরেজি ভয়েস ও টেস্ট স্টুডিও"
        FEAT_HANDSFREE -> "🫧 Hands-Free Agent Mode" to "যেকোনো অ্যাপের ওপর থেকে ভয়েস-ফার্স্ট কন্ট্রোল"
        else -> "✦ Ostad Workspace" to "Autonomous AI Agent"
    }

    private fun renderScreen() {
        val (title, subtitle) = screenMeta()
        val root = LinearLayout(this).apply {
            fitsSystemWindows = true
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#040711"))
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        // Top Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(14))
        }
        header.addView(Button(this).apply {
            text = "←"
            textSize = 18f
            setTextColor(Color.WHITE)
            background = glassCard("#131D35", "#27395E", 14)
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(44), dp(42)).apply { marginEnd = dp(12) })

        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = title
            textSize = 20f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#F8FAFC"))
        })
        titleCol.addView(TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(Color.parseColor("#38BDF8"))
        })
        header.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header)

        val scroll = ScrollView(this).apply {
            overScrollMode = ScrollView.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
        }
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2), 0, dp(28))
        }
        scroll.addView(container)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)

        when (feature) {
            FEAT_BRIEFING -> renderBriefing()
            FEAT_EXPENSE -> renderExpense()
            FEAT_FOCUS -> renderFocus()
            FEAT_DOCTOR -> renderDoctor()
            FEAT_SLEEP -> renderSleepModes()
            FEAT_DIGEST -> renderDigest()
            FEAT_ICE -> renderIce()
            FEAT_QUEUE -> renderQueue()
            FEAT_REPLAY -> renderReplay()
            FEAT_VOICEPACK -> renderVoicePack()
            FEAT_HANDSFREE -> renderHandsFree()
            else -> renderBriefing()
        }
    }

    private fun renderBriefing() {
        container.removeAllViews()
        val text = LocalIntentRouter.buildDailyBriefing(this)
        container.addView(heroTextCard("TODAY'S LIVE SNAPSHOT", text))
        container.addView(primaryBtn("🔊 ব্রিফিং পড়ে শোনাও") {
            voicePlayer.speak(text, prefs.getApiKeysList(), prefs.voiceEngine, prefs.voicePersona, prefs.language)
        })
        container.addView(ghostBtn("↻ রিফ্রেশ করুন") { renderBriefing() })
        container.addView(secondaryBtn("✨ AI দিয়ে বিস্তারিত আজকের প্ল্যান বানান") {
            Toast.makeText(this, "ওস্তাদ আজকের প্ল্যান তৈরি করছে…", Toast.LENGTH_SHORT).show()
            AgentOrchestrator.start(this, "আমার আজকের রিমাইন্ডার, টু-ডু এবং খরচের ওপর ভিত্তি করে একটি সংক্ষিপ্ত দিনের প্ল্যান দাও", origin = ExecutionOrigin.MAIN_UI)
            finish()
        })
    }

    private fun renderExpense() {
        container.removeAllViews()
        container.addView(heroTextCard("EXPENSE SUMMARY", db.getExpenseSummary()))

        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassCard()
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }
        form.addView(sectionLabel("নতুন খরচ যোগ করুন"))
        val etAmount = inputField("টাকার পরিমাণ (যেমন: 150)", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val etCategory = inputField("ক্যাটাগরি (খাবার / যাতায়াত / বাজার / বিল)")
        val etNote = inputField("নোট (যেমন: রিকশা ভাড়া)")
        form.addView(etAmount, lp(8))
        form.addView(etCategory, lp(8))
        form.addView(etNote, lp(10))

        form.addView(primaryBtn("➕ খরচ সেভ করুন") {
            val amt = etAmount.text.toString().trim().toDoubleOrNull()
            if (amt == null || amt <= 0.0) {
                Toast.makeText(this, "সঠিক টাকার পরিমাণ দিন", Toast.LENGTH_SHORT).show()
            } else {
                val cat = etCategory.text.toString().trim().ifBlank { "অন্যান্য" }
                val note = etNote.text.toString().trim()
                db.addExpense(amt, cat, note)
                HapticHelper.confirm(this)
                Toast.makeText(this, "৳${amt.toInt()} ($cat) সেভ হয়েছে!", Toast.LENGTH_SHORT).show()
                renderExpense()
            }
        })
        container.addView(form, lp(12))
    }

    private fun renderFocus() {
        container.removeAllViews()
        container.addView(heroTextCard("DEEP WORK MODE", "ফোকাস মোড চালু করলে Do Not Disturb অ্যাক্টিভ হয় এবং নির্ধারিত সময় শেষে ওস্তাদ আপনাকে জানিয়ে দেয়।"))
        val presets = listOf(15 to "⚡ ১৫ মিনিট স্প্রিন্ট", 25 to "🍅 ২৫ মিনিট পোমোডোরো", 45 to "🎯 ৪৫ মিনিট ডিপ ওয়ার্ক", 60 to "🔥 ৬০ মিনিট প্রো সেশন")
        for ((mins, label) in presets) {
            container.addView(primaryBtn(label) {
                val msg = FocusSessionManager.startFocus(this, mins)
                HapticHelper.confirm(this)
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                voicePlayer.speak(msg, prefs.getApiKeysList(), prefs.voiceEngine, prefs.voicePersona, prefs.language)
            })
        }
        container.addView(ghostBtn("🔕 DND বন্ধ করুন") {
            Toast.makeText(this, SystemControlHelper.setDnd(this, false), Toast.LENGTH_SHORT).show()
        })
    }

    private fun renderDoctor() {
        container.removeAllViews()
        val report = DiagnosticDoctor.runFullCheck(this, true)
        container.addView(heroTextCard("SYSTEM DIAGNOSTIC REPORT", report))
        container.addView(primaryBtn("↻ পুনরায় চেক করুন") { renderDoctor() })
        container.addView(secondaryBtn("🛡 Permission Center খুলুন") {
            startActivity(Intent(this, PermissionCenterActivity::class.java))
        })
    }

    private fun renderSleepModes() {
        container.removeAllViews()
        container.addView(heroTextCard("ONE-TAP DEVICE MODES", "এক ট্যাপে স্লিপ, ওয়ার্ক, ব্যাটারি সেভার বা টর্চ নিয়ন্ত্রণ করুন।"))
        container.addView(primaryBtn("🌙 Sleep Mode (লো ব্রাইটনেস + DND)") {
            Toast.makeText(this, SystemControlHelper.runMacro(this, "sleep"), Toast.LENGTH_SHORT).show()
        })
        container.addView(secondaryBtn("💼 Work Mode (মিডিয়াম ব্রাইটনেস + সাইলেন্ট)") {
            Toast.makeText(this, SystemControlHelper.runMacro(this, "work"), Toast.LENGTH_SHORT).show()
        })
        container.addView(ghostBtn("🔋 Battery Saver Mode") {
            Toast.makeText(this, SystemControlHelper.runMacro(this, "saver"), Toast.LENGTH_SHORT).show()
        })
        container.addView(ghostBtn("🔦 টর্চ অন করুন") {
            Toast.makeText(this, SystemControlHelper.setTorch(this, true), Toast.LENGTH_SHORT).show()
        })
        container.addView(ghostBtn("🔦 টর্চ অফ করুন") {
            Toast.makeText(this, SystemControlHelper.setTorch(this, false), Toast.LENGTH_SHORT).show()
        })
    }

    private fun renderDigest() {
        container.removeAllViews()
        val digest = NotificationDigest.buildDigest()
        container.addView(heroTextCard("LIVE NOTIFICATION DIGEST", digest))
        container.addView(primaryBtn("🔊 পড়ে শোনাও") {
            voicePlayer.speak(digest, prefs.getApiKeysList(), prefs.voiceEngine, prefs.voicePersona, prefs.language)
        })
        container.addView(ghostBtn("↻ রিফ্রেশ করুন") { renderDigest() })
    }

    private fun renderIce() {
        container.removeAllViews()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassCard("#140D1B", "#BE123C")
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        card.addView(sectionLabel("EMERGENCY ICE & SOS VAULT"))
        val etSos = inputField("SOS Contact (নম্বর বা নাম)").apply { setText(prefs.sosContact) }
        val etIce = inputField("ICE তথ্য (রক্তের গ্রুপ, অ্যালার্জি, জরুরি নোট)").apply {
            setText(prefs.iceEmergencyInfo)
            minLines = 3
        }
        card.addView(etSos, lp(8))
        card.addView(etIce, lp(10))
        card.addView(primaryBtn("💾 জরুরি তথ্য সেভ করুন") {
            prefs.sosContact = etSos.text.toString().trim()
            prefs.iceEmergencyInfo = etIce.text.toString().trim()
            HapticHelper.confirm(this)
            Toast.makeText(this, "ICE ও SOS তথ্য নিরাপদে সেভ হয়েছে!", Toast.LENGTH_SHORT).show()
        })
        card.addView(dangerBtn("🆘 জরুরি SOS কল ও SMS পাঠান") {
            val contact = prefs.sosContact
            if (contact.isBlank()) {
                Toast.makeText(this, "আগে একটি SOS কন্ট্যাক্ট সেভ করুন!", Toast.LENGTH_SHORT).show()
            } else {
                AlertDialog.Builder(this)
                    .setTitle("জরুরি SOS নিশ্চিত করুন")
                    .setMessage("$contact-এ জরুরি SOS কল ও SMS পাঠানো হবে। এগোবেন?")
                    .setPositiveButton("হ্যাঁ, পাঠান") { _, _ ->
                        ContactsHelper.placeCall(this, contact)
                        ContactsHelper.sendSms(this, contact, "জরুরি সাহায্য দরকার! ওস্তাদ থেকে SOS পাঠানো হয়েছে।")
                        Toast.makeText(this, "SOS পাঠানো হয়েছে: $contact", Toast.LENGTH_LONG).show()
                    }
                    .setNegativeButton("বাতিল", null)
                    .show()
            }
        })
        container.addView(card, lp(12))
    }

    private fun renderQueue() {
        container.removeAllViews()
        val count = db.getQueuedCount()
        container.addView(heroTextCard("OFFLINE SYNC QUEUE", "বর্তমানে $count টি অফলাইন কমান্ড কিউতে জমা আছে। ইন্টারনেট পাওয়া গেলে এক ট্যাপে সব চালানো যাবে।"))
        container.addView(primaryBtn("⚡ এখনই কিউ রান করুন") {
            val pending = db.popQueuedCommands()
            if (pending.isEmpty()) {
                Toast.makeText(this, "কিউতে কোনো কাজ নেই।", Toast.LENGTH_SHORT).show()
            } else {
                AgentOrchestrator.start(this, pending.first(), origin = ExecutionOrigin.MAIN_UI)
                Toast.makeText(this, "চালু হচ্ছে: ${pending.first()}", Toast.LENGTH_SHORT).show()
                finish()
            }
        })
        container.addView(ghostBtn("↻ স্ট্যাটাস রিফ্রেশ") { renderQueue() })
    }

    private fun renderReplay() {
        container.removeAllViews()
        val tasks = db.getRecentTasks(20)
        if (tasks.isEmpty()) {
            container.addView(heroTextCard("TASK HISTORY", "এখনো কোনো টাস্ক রান করা হয়নি। হোম স্ক্রিন বা হ্যান্ডস-ফ্রি বাবল থেকে যেকোনো কাজ বলুন!"))
            return
        }
        for (t in tasks) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = glassCard()
                setPadding(dp(14), dp(12), dp(10), dp(12))
            }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(this).apply {
                text = t.command
                textSize = 13.5f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(Color.WHITE)
            })
            col.addView(TextView(this).apply {
                text = "${t.status}  •  ${t.steps} steps  •  ${df.format(Date(t.timestamp))}"
                textSize = 12f
                setTextColor(Color.parseColor("#38BDF8"))
                setPadding(0, dp(3), 0, 0)
            })
            if (t.summary.isNotBlank()) {
                col.addView(TextView(this).apply {
                    text = t.summary.take(120)
                    textSize = 12f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, dp(2), 0, 0)
                })
            }
            row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(Button(this).apply {
                text = "▶"
                setTextColor(Color.parseColor("#22D3EE"))
                setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener {
                    AgentOrchestrator.start(this@FeatureHubActivity, t.command, origin = ExecutionOrigin.MAIN_UI)
                    Toast.makeText(this@FeatureHubActivity, "পুনরায় চালু হচ্ছে: ${t.command}", Toast.LENGTH_SHORT).show()
                    finish()
                }
            }, LinearLayout.LayoutParams(dp(44), dp(40)))
            container.addView(row, lp(8))
        }
    }

    private fun renderVoicePack() {
        container.removeAllViews()
        container.addView(heroTextCard("OFFLINE & ONLINE VOICE STUDIO", "ওস্তাদ v11.5 — অফলাইনে এখন ৩ ধাপের ভয়েস চেইন: ১) নিউরাল বাংলা মডেল (ডাউনলোড করলে সবচেয়ে প্রিমিয়াম গলা), ২) সিস্টেম বাংলা ভয়েস, ৩) তবেই eSpeak ফলব্যাক। নিচে টেস্ট করে দেখুন।"))
        val etTest = inputField("টেস্ট বাক্য লিখুন...").apply {
            setText("আসসালামু আলাইকুম! আমি ওস্তাদ ভার্সন দশ, আপনার অটোনোমাস এআই অ্যাসিস্ট্যান্ট।")
        }
        container.addView(etTest, lp(10))
        container.addView(primaryBtn("🔊 ভয়েস টেস্ট করুন") {
            val txt = etTest.text.toString().trim().ifBlank { "আমি ওস্তাদ!" }
            voicePlayer.speak(txt, prefs.getApiKeysList(), prefs.voiceEngine, prefs.voicePersona, prefs.language)
        })

        // ---- ডিফল্ট ভয়েস প্যাক নির্ধারণ (অফলাইনে কোনটা, অনলাইনে কোনটা) ----
        val modeLabel = if (prefs.voiceEngine == SecurePrefs.VOICE_ENGINE_AUTO)
            "🤖 অটো (ইন্টারনেট অনুযায়ী — প্রস্তাবিত)" else "🎯 ফিক্সড: ${engineLabel(prefs.voiceEngine)}"
        container.addView(heroTextCard(
            "DEFAULT VOICE PACKS",
            "বর্তমান মোড: $modeLabel\n" +
                "🌐 অনলাইন: ${engineLabel(prefs.voiceEngineOnline)}\n" +
                "📴 অফলাইন: ${engineLabel(prefs.voiceEngineOffline)}\n\n" +
                "ইন্টারনেট থাকলে অনলাইন প্যাক, না থাকলে অফলাইন প্যাক নিজে থেকেই ব্যবহৃত হবে।"
        ))
        container.addView(secondaryBtn("🌐 অনলাইন ভয়েস প্যাক বাছাই করুন") { showEnginePicker(true) })
        container.addView(secondaryBtn("📴 অফলাইন ভয়েস প্যাক বাছাই করুন") { showEnginePicker(false) })
        if (prefs.voiceEngine != SecurePrefs.VOICE_ENGINE_AUTO) {
            container.addView(ghostBtn("🤖 অটো মোডে ফিরে যান (নেট অনুযায়ী ভয়েস)") {
                prefs.voiceEngine = SecurePrefs.VOICE_ENGINE_AUTO
                renderVoicePack()
            })
        }

        container.addView(secondaryBtn("📥 সিস্টেম বাংলা ভয়েস প্যাক ডাউনলোড") {
            OfflinePackManager.openTtsVoicePackDownloader(this)
        })

        // v11.5 — নিউরাল অফলাইন TTS মডেল ডাউনলোড (ASR মডেল বলে না, এই মডেল বলে!)
        if (OfflineNeuralTts.isModelReady(this)) {
            container.addView(heroTextCard("NEURAL VOICE MODEL", "✓ নিউরাল বাংলা ভয়েস মডেল ডিভাইসে রেডি — ইন্টারনেট ছাড়াই প্রিমিয়াম গলা চলবে।"))
        } else {
            val dlBtn = secondaryBtn("⬇ নিউরাল বাংলা ভয়েস মডেল ডাউনলোড (~${OfflineNeuralTts.MODEL_TOTAL_MB}MB, একবার)") {
                if (!SystemControlHelper.isOnline(this)) {
                    android.widget.Toast.makeText(this, "ইন্টারনেট নেই — কানেকশন দিয়ে আবার চাপুন", android.widget.Toast.LENGTH_LONG).show()
                    return@secondaryBtn
                }
                android.widget.Toast.makeText(this, "ডাউনলোড শুরু — ব্যাকগ্রাউন্ডে চলবে, ভয়েস স্টুডিওতে আবার ঢুকলে প্রগ্রেস দেখবেন", android.widget.Toast.LENGTH_LONG).show()
                Thread {
                    val ok = try {
                        OfflineNeuralTts.downloadModel(this) { _, pct, _ ->
                            runOnUiThread { android.util.Log.d("OstadTts", "neural download $pct%") }
                        }
                    } catch (_: Throwable) { false }
                    runOnUiThread {
                        if (ok) {
                            android.widget.Toast.makeText(this, "✓ নিউরাল ভয়েস রেডি! টেস্ট করে দেখুন", android.widget.Toast.LENGTH_LONG).show()
                            renderVoicePack()
                        } else {
                            android.widget.Toast.makeText(this, "❌ ডাউনলোড হয়নি — আবার চাপুন (রেজিউম হবে)", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }.start()
            }
            container.addView(dlBtn)
        }

        container.addView(ghostBtn("🎙 অফলাইন স্পিচ রিকগনিশন প্যাক") {
            OfflinePackManager.openGoogleSpeechOfflineDownload(this)
        })
    }

    private fun engineLabel(engine: String): String = when (engine) {
        SecurePrefs.VOICE_ENGINE_GEMINI_LITE -> "Gemini Lite TTS (দ্রুত, প্রিমিয়াম)"
        SecurePrefs.VOICE_ENGINE_GEMINI_PRO -> "Gemini Pro TTS (সর্বোচ্চ কোয়ালিটি)"
        SecurePrefs.VOICE_ENGINE_DEVICE -> "সিস্টেম/ডিভাইস TTS (অফলাইন)"
        SecurePrefs.VOICE_ENGINE_BUNDLED -> "ফলব্যাক eSpeak-ng (রোবট গলা)"
        SecurePrefs.VOICE_ENGINE_NEURAL -> "নিউরাল বাংলা ভয়েস — ডিভাইস-মডেল, ১০০% অফলাইন (প্রস্তাবিত)"
        SecurePrefs.VOICE_ENGINE_AUTO -> "অটো (নেট অনুযায়ী)"
        else -> engine
    }

    /** অনলাইন/অফলাইন ডিফল্ট ভয়েস প্যাক পিকার — ইউজার ঠিক করে কোন অবস্থায় কোন ইঞ্জিন থাকবে। */
    private fun showEnginePicker(forOnline: Boolean) {
        val options: List<Pair<String, String>> = if (forOnline) listOf(
            SecurePrefs.VOICE_ENGINE_GEMINI_LITE to "Gemini Lite TTS — দ্রুত, প্রিমিয়াম বাংলা ভয়েস (প্রস্তাবিত)",
            SecurePrefs.VOICE_ENGINE_GEMINI_PRO to "Gemini Pro TTS — সর্বোচ্চ কোয়ালিটি, একটু ধীর",
            SecurePrefs.VOICE_ENGINE_DEVICE to "সিস্টেম/ডিভাইস TTS — নেট খরচ হবে না",
            SecurePrefs.VOICE_ENGINE_BUNDLED to "বান্ডেলড অফলাইন TTS — eSpeak বাংলা"
        ) else listOf(
            SecurePrefs.VOICE_ENGINE_NEURAL to "নিউরাল বাংলা ভয়েস — ডিভাইস-মডেল, প্রিমিয়াম গলা (প্রস্তাবিত; মডেল না থাকলে সিস্টেম/eSpeak ফলব্যাক)",
            SecurePrefs.VOICE_ENGINE_DEVICE to "সিস্টেম/ডিভাইস TTS — ফোনে ইনস্টল করা ভয়েস প্যাক",
            SecurePrefs.VOICE_ENGINE_BUNDLED to "ফলব্যাক eSpeak-ng — রোবট গলা, তবু সবসময় কাজ করে",
            SecurePrefs.VOICE_ENGINE_GEMINI_LITE to "Gemini Lite TTS — নেট ফিরলে অটো কাজ করবে",
            SecurePrefs.VOICE_ENGINE_GEMINI_PRO to "Gemini Pro TTS — নেট ফিরলে অটো কাজ করবে"
        )
        val labels = options.map { it.second }.toTypedArray()
        val current = if (forOnline) prefs.voiceEngineOnline else prefs.voiceEngineOffline
        val checkedIdx = options.indexOfFirst { it.first == current }.coerceAtLeast(0)
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(if (forOnline) "🌐 অনলাইন ভয়েস প্যাক (ইন্টারনেট থাকলে)" else "📴 অফলাইন ভয়েস প্যাক (নেট না থাকলে)")
            .setSingleChoiceItems(labels, checkedIdx) { dialog, which ->
                val engine = options[which].first
                if (forOnline) prefs.voiceEngineOnline = engine else prefs.voiceEngineOffline = engine
                HapticHelper.confirm(this)
                Toast.makeText(this, "✓ সেভ হয়েছে: ${engineLabel(engine)}", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
                renderVoicePack()
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    private fun renderHandsFree() {
        container.removeAllViews()
        val running = HandsFreeBubbleService.IS_RUNNING
        val overlayOk = Settings.canDrawOverlays(this)
        val statusText = buildString {
            append(if (running) "🟢 হ্যান্ডস-ফ্রি ভাসমান অরব এখন চালু আছে।\n" else "⚪ হ্যান্ডস-ফ্রি ভাসমান অরব বর্তমানে বন্ধ।\n")
            append("যেকোনো অ্যাপের ওপর থেকে ভয়েস দিয়ে ফুল এজেন্টিক কাজ (অ্যাপ ওপেন, সার্চ, বিশ্লেষণ, মেসেজ, রিমাইন্ডার, ক্লিক ও টাইপ) করা যাবে।\n")
            append(if (overlayOk) "✓ Overlay পারমিশন প্রস্তুত।" else "⚠️ Overlay পারমিশন চালু করা প্রয়োজন।")
        }
        container.addView(heroTextCard("HANDS-FREE AUTONOMOUS OVERLAY", statusText))

        container.addView(primaryBtn(if (running) "⏹ হ্যান্ডস-ফ্রি বাবল বন্ধ করুন" else "🫧 হ্যান্ডস-ফ্রি বাবল চালু করুন") {
            if (running) {
                prefs.handsFreeBubbleEnabled = false
                HandsFreeBubbleService.stop(this)
            } else {
                if (!Settings.canDrawOverlays(this)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    Toast.makeText(this, "আগে Overlay পারমিশন চালু করুন", Toast.LENGTH_LONG).show()
                    return@primaryBtn
                }
                prefs.handsFreeBubbleEnabled = true
                HandsFreeBubbleService.start(this)
            }
            container.postDelayed({ renderHandsFree() }, 350)
        })

        container.addView(secondaryBtn("🌐 Live BN⇄EN Hands-Free Loop অনুবাদ চালু করুন") {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                Toast.makeText(this, "আগে Overlay পারমিশন চালু করুন", Toast.LENGTH_LONG).show()
                return@secondaryBtn
            }
            prefs.handsFreeBubbleEnabled = true
            HandsFreeBubbleService.start(this, liveTranslateMode = true)
            Toast.makeText(this, "🌐 Live BN⇄EN Hands-Free লুপ চালু হয়েছে", Toast.LENGTH_SHORT).show()
            container.postDelayed({ renderHandsFree() }, 350)
        })

        container.addView(heroTextCard("🗣 যা বলতে পারেন", "“YouTube খোলো”\n“এই স্ক্রিনে কী আছে বলো”\n“নিচে স্ক্রল করো”"))
        container.addView(ghostBtn("📱 ডিভাইস ও অ্যাপ ম্যাপ দেখুন") {
            val info = try { DeviceProfileIndexer.getCompactProfile(this, forceRefresh = true) } catch (e: Exception) { "পড়া যায়নি: ${e.message}" }
            android.app.AlertDialog.Builder(this).setTitle("ডিভাইস ম্যাপ").setMessage(info).setPositiveButton("ঠিক আছে", null).show()
        })

        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        fun addToggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
            container.addView(Switch(this).apply {
                text = label
                textSize = 13f
                setTextColor(Color.WHITE)
                isChecked = checked
                background = glassCard()
                setPadding(dp(14), dp(12), dp(14), dp(12))
                thumbTintList = ColorStateList(states, intArrayOf(0xFFF8FAFC.toInt(), 0xFF94A3B8.toInt()))
                trackTintList = ColorStateList(states, intArrayOf(0xFF06B6D4.toInt(), 0xFF1E293B.toInt()))
                setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
            }, lp(8))
        }
        val power = OstadVoiceInteractionService.getPowerStatus(this)
        addToggle(
            "🤖 Android Default Digital Assistant (${if (power.isDefaultAssistant) "চালু ✓" else "সেটআপ করুন"})",
            power.isDefaultAssistant
        ) {
            OstadVoiceInteractionService.openDefaultAssistantSetup(this)
            container.postDelayed({ renderHandsFree() }, 500)
        }
        addToggle("👁️ Screen-Aware Step-by-Step Vision (স্ক্রিন দেখে কাজ করবে)", prefs.screenVisionEnabled) {
            prefs.screenVisionEnabled = it
        }
        addToggle("Continuous Conversation Mode (একটানা কথা বলা)", prefs.conversationMode) { prefs.conversationMode = it }
        addToggle("Voice Barge-In (বলার সময় বাধা দিলে থামবে)", prefs.bargeInEnabled) { prefs.bargeInEnabled = it }
        addToggle("Auto Speak Replies (উত্তর নিজে পড়ে শোনাবে)", prefs.autoSpeakEnabled) { prefs.autoSpeakEnabled = it }
        addToggle("🕵️ Anonymous / Incognito Mode (PII মাস্ক + জিরো-হিস্ট্রি)", prefs.anonymousMode) { prefs.anonymousMode = it }
        container.addView(ghostBtn("🛡️ Assistant ও সব পারমিশন চেক (${power.readyCount()}/${power.totalCount()} প্রস্তুত)") {
            startActivity(Intent(this, PermissionCenterActivity::class.java))
        })
    }

    private fun heroTextCard(tag: String, body: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = glassCard("#101A36", "#3B82F6", 20)
        setPadding(dp(16), dp(14), dp(16), dp(16))
        layoutParams = lp(12)
        addView(sectionLabel(tag))
        addView(TextView(this@FeatureHubActivity).apply {
            text = body
            textSize = 13.5f
            setLineSpacing(dp(4).toFloat(), 1f)
            setTextColor(Color.parseColor("#F1F5F9"))
            setPadding(0, dp(6), 0, 0)
        })
    }

    private fun sectionLabel(text: String) = TextView(this).apply {
        this.text = text
        textSize = 12f
        letterSpacing = 0.1f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(Color.parseColor("#22D3EE"))
    }

    private fun inputField(hintText: String, inputTypeFlag: Int = InputType.TYPE_CLASS_TEXT) = EditText(this).apply {
        hint = hintText
        inputType = inputTypeFlag
        setTextColor(Color.WHITE)
        setHintTextColor(Color.parseColor("#64748B"))
        background = glassCard("#0A1020", "#253659", 14)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        textSize = 13.5f
    }

    private fun primaryBtn(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 13.5f
        setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.WHITE)
        background = gradientBtn("#6366F1", "#06B6D4", 14)
        layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun secondaryBtn(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 13.5f
        setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.WHITE)
        background = gradientBtn("#0D9488", "#0EA5E9", 14)
        layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun ghostBtn(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 13f
        setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.parseColor("#E2E8F0"))
        background = glassCard("#131D35", "#27395E", 14)
        layoutParams = LinearLayout.LayoutParams(-1, dp(46)).apply { bottomMargin = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun dangerBtn(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 13.5f
        setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.WHITE)
        background = gradientBtn("#E11D48", "#BE123C", 14)
        layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun lp(bottomDp: Int) = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(bottomDp) }
}