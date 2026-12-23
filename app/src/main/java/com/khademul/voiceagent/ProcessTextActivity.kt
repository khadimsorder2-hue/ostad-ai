package com.khademul.voiceagent

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.khademul.voiceagent.agent.ExecutionOrigin
import com.khademul.voiceagent.client.GeminiClient
import com.khademul.voiceagent.service.AgentOrchestrator
import com.khademul.voiceagent.storage.SecurePrefs
import com.khademul.voiceagent.util.SystemControlHelper

/**
 * Ostad v10.0 System-Wide Text Selection & Share Action Sheet (PROCESS_TEXT + ACTION_SEND).
 * Lets the user highlight text in ANY Android app (Chrome, WhatsApp, Gmail, PDF)
 * and tap "Ostad AI" to instantly Explain, Translate, Summarize, or Run as an Agent Task.
 */
class ProcessTextActivity : AppCompatActivity() {

    private lateinit var prefs: SecurePrefs
    private lateinit var tvResult: TextView
    private var selectedText: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = SecurePrefs(this)
        selectedText = extractIncomingText()
        if (selectedText.isBlank()) {
            Toast.makeText(this, "কোনো টেক্সট পাওয়া যায়নি", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        buildUi()
    }

    private fun extractIncomingText(): String {
        return when (intent?.action) {
            Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString().orEmpty().trim()
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
            else -> ""
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun glassCard(bg: String = "#0E1629", stroke: String = "#223252", r: Int = 18) =
        GradientDrawable().apply {
            cornerRadius = dp(r).toFloat()
            setColor(Color.parseColor(bg))
            setStroke(dp(1), Color.parseColor(stroke))
        }

    private fun gradBtn(s: String, e: String) =
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Color.parseColor(s), Color.parseColor(e)))
            .apply { cornerRadius = dp(14).toFloat() }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            fitsSystemWindows = true
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#040711"))
            setPadding(dp(16), dp(14), dp(16), dp(16))
        }

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        header.addView(TextView(this).apply {
            text = "✦ Ostad Instant AI"
            textSize = 19f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(Button(this).apply {
            text = "✕"
            setTextColor(Color.parseColor("#FB7185"))
            background = glassCard("#131D35", "#27395E", 12)
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(42), dp(38)))
        root.addView(header)

        // Selected Text Preview
        root.addView(TextView(this).apply {
            text = "“${selectedText.take(360)}”"
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            background = glassCard("#0B1120", "#1E2C47", 16)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // 4 One-Tap Action Buttons (2x2 Grid)
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(actionBtn("✨ ব্যাখ্যা / উত্তর", "#6366F1", "#06B6D4") {
            runQuickAi("এই লেখাটির সহজ ও স্পষ্ট ব্যাখ্যা বা উত্তর দাও:\n$selectedText")
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        row1.addView(actionBtn("🌐 বাংলা অনুবাদ", "#0D9488", "#0EA5E9") {
            runTranslate("Bengali")
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        root.addView(row1, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(actionBtn("📝 সংক্ষিপ্ত সামারি", "#7C3AED", "#EC4899") {
            runQuickAi("এই লেখাটির ৩ পয়েন্টে সংক্ষিপ্ত সামারি দাও:\n$selectedText")
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        row2.addView(actionBtn("🤖 এজেন্ট টাস্ক চালান", "#059669", "#10B981") {
            AgentOrchestrator.start(this, selectedText, origin = ExecutionOrigin.MAIN_UI)
            Toast.makeText(this, "ওস্তাদ কাজটি শুরু করেছে…", Toast.LENGTH_SHORT).show()
            finish()
        }, LinearLayout.LayoutParams(0, dp(44), 1f))
        root.addView(row2, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // Result Card
        tvResult = TextView(this).apply {
            text = "উপরের যেকোনো অ্যাকশনে ট্যাপ করুন — সাথে সাথে ওস্তাদ উত্তর দেবে।"
            textSize = 14f
            setLineSpacing(dp(4).toFloat(), 1f)
            setTextColor(Color.parseColor("#F8FAFC"))
            background = glassCard("#101A36", "#3B82F6", 18)
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val scroll = ScrollView(this).apply {
            overScrollMode = ScrollView.OVER_SCROLL_NEVER
            addView(tvResult)
        }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // Copy Reply Button
        root.addView(Button(this).apply {
            text = "📋 উত্তর কপি করুন"
            isAllCaps = false
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            background = glassCard("#131D35", "#27395E", 14)
            setOnClickListener {
                SystemControlHelper.writeClipboard(this@ProcessTextActivity, tvResult.text.toString())
                Toast.makeText(this@ProcessTextActivity, "ক্লিপবোর্ডে কপি হয়েছে!", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(10) })

        setContentView(root)
    }

    private fun actionBtn(label: String, c1: String, c2: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 12.5f
        setTypeface(Typeface.DEFAULT_BOLD); setTextColor(Color.WHITE)
        background = gradBtn(c1, c2)
        setOnClickListener { onClick() }
    }

    private fun runQuickAi(prompt: String) {
        tvResult.text = "⏳ ওস্তাদ বিশ্লেষণ করছে..."
        Thread {
            val reply = GeminiClient().chat(
                prefs.getApiKeysList(), prefs.model, prefs.customPersonality,
                prompt, emptyList(), prefs.language
            )
            runOnUiThread {
                val modelTag = if (reply.usedModel.isNotBlank()) "\n\n— ${reply.usedModel}" else ""
                tvResult.text = reply.answer + modelTag
            }
        }.start()
    }

    private fun runTranslate(targetLang: String) {
        tvResult.text = "⏳ অনুবাদ হচ্ছে..."
        Thread {
            val out = GeminiClient().translate(prefs.getApiKeysList(), prefs.model, selectedText, targetLang)
            runOnUiThread { tvResult.text = out }
        }.start()
    }
}
