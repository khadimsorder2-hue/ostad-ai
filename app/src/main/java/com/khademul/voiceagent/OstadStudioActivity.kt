package com.khademul.voiceagent

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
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
import com.khademul.voiceagent.service.AgentOrchestrator
import com.khademul.voiceagent.storage.LocalMemoryDb
import com.khademul.voiceagent.storage.SecurePrefs
import com.khademul.voiceagent.util.DiagnosticDoctor
import com.khademul.voiceagent.util.HapticHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Ostad v10.0 Control Studio — Redesigned Midnight Obsidian Glass Control Center.
 * 4 segmented glass tabs:
 *  1. Voice History (search / privacy delete)
 *  2. Long-Term Memory & Research Notes manager
 *  3. Execution Analytics KPI Hub, Active Reminders, To-Do Tasks & Custom Routines
 *  4. v10.0 Pro Settings (Wake Phrase, TTS Speed/Pitch, Cursor Speed, Budget,
 *     Secondary Provider Failover, Reduced Motion, Barge-In, Streaming TTS, OTP Opt-In)
 */
class OstadStudioActivity : AppCompatActivity() {

    private lateinit var db: LocalMemoryDb
    private lateinit var prefs: SecurePrefs
    private lateinit var contentContainer: LinearLayout
    private var activeTab = 0
    private val tabButtons = mutableListOf<Button>()
    private val df = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = LocalMemoryDb.getInstance(this)
        prefs = SecurePrefs(this)
        buildRootUi()
        switchTab(intent.getIntExtra("initial_tab", 0))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun glassCard(bgHex: String = "#0E1629", strokeHex: String = "#223252", radiusDp: Int = 18) =
        GradientDrawable().apply {
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(bgHex))
            setStroke(dp(1), Color.parseColor(strokeHex))
        }

    private fun gradientBtn(startHex: String, endHex: String, radiusDp: Int = 14) =
        GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.parseColor(startHex), Color.parseColor(endHex))
        ).apply {
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun buildRootUi() {
        val root = LinearLayout(this).apply {
            fitsSystemWindows = true
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#040711"))
            setPadding(dp(14), dp(12), dp(14), dp(14))
        }

        // Top Glass Header
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        val btnBack = Button(this).apply {
            text = "←"
            textSize = 18f
            setTextColor(Color.WHITE)
            background = glassCard("#131D35", "#27395E", 14)
            setOnClickListener { finish() }
        }
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(TextView(this).apply {
            text = "✦ Ostad Studio"
            textSize = 20f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.parseColor("#F8FAFC"))
        })
        titleCol.addView(TextView(this).apply {
            text = "v10.0 Autonomous Control Center"
            textSize = 11.5f
            setTextColor(Color.parseColor("#38BDF8"))
        })
        headerRow.addView(btnBack, LinearLayout.LayoutParams(dp(44), dp(42)).apply { marginEnd = dp(12) })
        headerRow.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(headerRow)

        // Segmented Pill Tab Bar
        val tabBarWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = glassCard("#0B1120", "#1E2C47", 20)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val tabNames = listOf("🎙 History", "🧠 Memory", "📊 Hub", "⚙️ Pro")
        tabButtons.clear()
        tabNames.forEachIndexed { idx, title ->
            val btn = Button(this).apply {
                text = title
                textSize = 11.5f
                isAllCaps = false
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(Color.WHITE)
                setPadding(dp(4), dp(6), dp(4), dp(6))
                setOnClickListener { switchTab(idx) }
            }
            tabButtons.add(btn)
            tabBarWrap.addView(btn, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                if (idx < tabNames.lastIndex) marginEnd = dp(4)
            })
        }
        root.addView(tabBarWrap, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val scroll = ScrollView(this).apply {
            overScrollMode = ScrollView.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
        }
        contentContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2), 0, dp(24))
        }
        scroll.addView(contentContainer)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun switchTab(idx: Int) {
        activeTab = idx.coerceIn(0, 3)
        tabButtons.forEachIndexed { i, b ->
            if (i == activeTab) {
                b.background = gradientBtn("#6366F1", "#06B6D4", 16)
                b.setTextColor(Color.WHITE)
            } else {
                b.setBackgroundColor(Color.TRANSPARENT)
                b.setTextColor(Color.parseColor("#94A3B8"))
            }
        }
        contentContainer.removeAllViews()
        when (activeTab) {
            0 -> renderVoiceHistoryTab()
            1 -> renderMemoryAndResearchTab()
            2 -> renderAnalyticsTab()
            3 -> renderProSettingsTab()
        }
    }

    // ─────────────────── TAB 1: VOICE HISTORY ───────────────────

    private fun renderVoiceHistoryTab(query: String = "") {
        contentContainer.removeAllViews()

        val searchDock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glassCard("#0E162B", "#283C63", 18)
            setPadding(dp(8), dp(6), dp(6), dp(6))
        }
        val etSearch = EditText(this).apply {
            hint = "ভয়েস হিস্ট্রি খুঁজুন..."
            setText(query)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            setBackgroundColor(Color.TRANSPARENT)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            textSize = 13.5f
        }
        val btnSearch = Button(this).apply {
            text = "খুঁজুন"
            isAllCaps = false
            textSize = 12f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            background = gradientBtn("#6366F1", "#06B6D4", 14)
            setOnClickListener { renderVoiceHistoryTab(etSearch.text.toString()) }
        }
        searchDock.addView(etSearch, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
        searchDock.addView(btnSearch, LinearLayout.LayoutParams(dp(74), dp(38)))
        contentContainer.addView(searchDock, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val btnClear = Button(this).apply {
            text = "🗑 সব ভয়েস হিস্ট্রি মুছুন (Privacy Wipe)"
            isAllCaps = false
            textSize = 12f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            background = gradientBtn("#E11D48", "#BE123C", 14)
            setOnClickListener {
                AlertDialog.Builder(this@OstadStudioActivity)
                    .setTitle("ভয়েস হিস্ট্রি মুছবেন?")
                    .setMessage("সব সংরক্ষিত ভয়েস কমান্ড স্থায়ীভাবে মুছে যাবে।")
                    .setPositiveButton("হ্যাঁ") { _, _ ->
                        db.clearVoiceHistory()
                        renderVoiceHistoryTab()
                    }
                    .setNegativeButton("না", null)
                    .show()
            }
        }
        contentContainer.addView(btnClear, LinearLayout.LayoutParams(-1, dp(42)).apply { bottomMargin = dp(12) })

        val list = db.searchVoiceHistory(query, 50)
        if (list.isEmpty()) {
            contentContainer.addView(emptyCard("কোনো ভয়েস হিস্ট্রি পাওয়া যায়নি।"))
            return
        }
        for (item in list) {
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = glassCard("#0E1629", if (item.error.isNotBlank()) "#9F1239" else "#223252", 18)
                setPadding(dp(14), dp(12), dp(14), dp(10))
            }
            box.addView(TextView(this).apply {
                text = "🎙 ${item.spoken}"
                textSize = 14f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(Color.parseColor("#F8FAFC"))
            })
            box.addView(TextView(this).apply {
                text = "${item.intent}  •  ${df.format(Date(item.timestamp))}"
                textSize = 11f
                setTextColor(Color.parseColor("#38BDF8"))
                setPadding(0, dp(4), 0, dp(4))
            })
            if (item.result.isNotBlank()) {
                box.addView(TextView(this).apply {
                    text = item.result.take(180)
                    textSize = 12.5f
                    setTextColor(Color.parseColor("#CBD5E1"))
                })
            }
            if (item.error.isNotBlank()) {
                box.addView(TextView(this).apply {
                    text = "Error: ${item.error}"
                    textSize = 11.5f
                    setTextColor(Color.parseColor("#FB7185"))
                })
            }
            val btnDel = Button(this).apply {
                text = "মুছুন"
                textSize = 11f
                isAllCaps = false
                setTextColor(Color.parseColor("#FB7185"))
                setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener {
                    db.deleteVoiceHistory(item.id)
                    renderVoiceHistoryTab(query)
                }
            }
            box.addView(btnDel, LinearLayout.LayoutParams(-2, dp(32)).apply { gravity = Gravity.END })
            contentContainer.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        }
    }

    // ─────────────────── TAB 2: MEMORY & RESEARCH ───────────────────

    private fun renderMemoryAndResearchTab(query: String = "") {
        contentContainer.removeAllViews()

        val swMem = styledSwitch("দীর্ঘমেয়াদী মেমরি চালু রাখুন (Privacy Control)", prefs.memoryEnabled) {
            prefs.memoryEnabled = it
        }
        contentContainer.addView(swMem, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val addBtn = Button(this).apply {
            text = "+ নতুন মেমরি / পছন্দ যোগ করুন"
            isAllCaps = false
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            background = gradientBtn("#0D9488", "#0EA5E9", 14)
            setOnClickListener { showAddMemoryDialog() }
        }
        contentContainer.addView(addBtn, LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(14) })

        contentContainer.addView(sectionTitle("LONG-TERM MEMORY"))
        val memories = db.retrieveRelevantMemory(query, 40)
        if (memories.isEmpty()) {
            contentContainer.addView(emptyCard("কোনো দীর্ঘমেয়াদী মেমরি সেভ করা নেই।"))
        } else {
            for (m in memories) {
                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = glassCard("#0E1629", "#223252", 16)
                    setPadding(dp(14), dp(12), dp(10), dp(12))
                }
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                col.addView(TextView(this).apply {
                    text = "${m.key}  •  ${m.category.uppercase()}"
                    textSize = 11.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.parseColor("#22D3EE"))
                })
                col.addView(TextView(this).apply {
                    text = m.value
                    textSize = 13.5f
                    setTextColor(Color.parseColor("#F8FAFC"))
                    setPadding(0, dp(3), 0, 0)
                })
                box.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
                box.addView(Button(this).apply {
                    text = "✕"
                    setTextColor(Color.parseColor("#FB7185"))
                    setBackgroundColor(Color.TRANSPARENT)
                    setOnClickListener {
                        db.deleteLongTermMemory(m.id)
                        renderMemoryAndResearchTab(query)
                    }
                }, LinearLayout.LayoutParams(dp(40), dp(36)))
                contentContainer.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
        }

        contentContainer.addView(sectionTitle("SAVED RESEARCH NOTES"))
        val notes = db.getResearchNotes(20)
        if (notes.isEmpty()) {
            contentContainer.addView(emptyCard("কোনো রিসার্চ নোট সেভ নেই।"))
        } else {
            for (n in notes) {
                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = glassCard("#101A36", "#3B82F6", 18)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                }
                box.addView(TextView(this).apply {
                    text = "🔬 ${n.title}"
                    textSize = 14f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.WHITE)
                })
                box.addView(TextView(this).apply {
                    text = n.summary.take(260)
                    textSize = 12.5f
                    setTextColor(Color.parseColor("#CBD5E1"))
                    setPadding(0, dp(5), 0, dp(4))
                })
                if (n.tags.isNotBlank()) {
                    box.addView(TextView(this).apply {
                        text = "#${n.tags}  •  ${df.format(Date(n.timestamp))}"
                        textSize = 11f
                        setTextColor(Color.parseColor("#38BDF8"))
                    })
                }
                contentContainer.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }
        }
    }

    private fun showAddMemoryDialog() {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(6))
        }
        val etKey = EditText(this).apply { hint = "Key (যেমন: user_name / preferred_app)" }
        val etVal = EditText(this).apply { hint = "Value (যেমন: খাদেমুল / YouTube)" }
        val etCat = EditText(this).apply { hint = "Category (profile / preference / habit)"; setText("preference") }
        wrap.addView(etKey); wrap.addView(etVal); wrap.addView(etCat)

        AlertDialog.Builder(this)
            .setTitle("নতুন মেমরি যোগ করুন")
            .setView(wrap)
            .setPositiveButton("সেভ") { _, _ ->
                val k = etKey.text.toString().trim()
                val v = etVal.text.toString().trim()
                if (k.isNotEmpty() && v.isNotEmpty()) {
                    db.upsertLongTermMemory(k, v, etCat.text.toString().ifBlank { "general" }, 4, "user_studio")
                    renderMemoryAndResearchTab()
                }
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    // ─────────────────── TAB 3: ANALYTICS, REMINDERS, TO-DO & ROUTINES ───────────────────

    private fun renderAnalyticsTab() {
        contentContainer.removeAllViews()
        contentContainer.addView(sectionTitle("EXECUTION ANALYTICS"))

        val rows = db.getToolAnalyticsRows(25)
        val totalCalls = rows.sumOf { it.totalCalls }
        val totalSuccess = rows.sumOf { it.successCalls }
        val okRate = if (totalCalls > 0) (totalSuccess * 100 / totalCalls) else 100
        val avgMs = if (rows.isNotEmpty()) rows.map { it.avgLatencyMs }.average().toInt() else 0

        // 3-Column KPI Hero Strip
        val kpiRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        kpiRow.addView(kpiCard("$totalCalls", "Total Calls", "#22D3EE"), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        kpiRow.addView(kpiCard("$okRate%", "Success Rate", "#34D399"), LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        kpiRow.addView(kpiCard("${avgMs}ms", "Avg Latency", "#A855F7"), LinearLayout.LayoutParams(0, -2, 1f))
        contentContainer.addView(kpiRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        for (row in rows.take(12)) {
            val rate = if (row.totalCalls > 0) (row.successCalls * 100 / row.totalCalls) else 0
            val card = TextView(this).apply {
                text = "${row.toolName}   •   ${row.totalCalls} calls   •   $rate% OK   •   ${row.avgLatencyMs}ms"
                textSize = 12f
                setTextColor(Color.parseColor("#E2E8F0"))
                background = glassCard("#0E1629", "#1E2C47", 14)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            contentContainer.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }

        contentContainer.addView(sectionTitle("ACTIVE REMINDERS"))
        val reminders = db.getActiveReminders()
        if (reminders.isEmpty()) {
            contentContainer.addView(emptyCard("কোনো অ্যাক্টিভ রিমাইন্ডার নেই।"))
        } else {
            for (r in reminders) {
                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = glassCard("#0E1629", "#223252", 16)
                    setPadding(dp(14), dp(10), dp(10), dp(10))
                }
                box.addView(TextView(this).apply {
                    text = "⏰ ${r.text}\n${df.format(Date(r.triggerAtMs))}"
                    textSize = 12.5f
                    setTextColor(Color.WHITE)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                box.addView(Button(this).apply {
                    text = "✕"
                    setTextColor(Color.parseColor("#FB7185"))
                    setBackgroundColor(Color.TRANSPARENT)
                    setOnClickListener { db.deleteReminder(r.id); renderAnalyticsTab() }
                }, LinearLayout.LayoutParams(dp(40), dp(36)))
                contentContainer.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            }
        }

        contentContainer.addView(sectionTitle("TO-DO TASKS"))
        val btnAddTodo = Button(this).apply {
            text = "+ নতুন টু-ডু কাজ যোগ করুন"
            isAllCaps = false
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            background = gradientBtn("#0284C7", "#06B6D4", 14)
            setOnClickListener {
                val et = EditText(this@OstadStudioActivity).apply { hint = "কাজের বিবরণ লিখুন..." }
                AlertDialog.Builder(this@OstadStudioActivity)
                    .setTitle("নতুন টু-ডু কাজ")
                    .setView(et)
                    .setPositiveButton("যোগ করুন") { _, _ ->
                        val title = et.text.toString().trim()
                        if (title.isNotEmpty()) {
                            db.addTodo(title)
                            HapticHelper.confirm(this@OstadStudioActivity)
                            renderAnalyticsTab()
                        }
                    }
                    .setNegativeButton("বাতিল", null)
                    .show()
            }
        }
        contentContainer.addView(btnAddTodo, LinearLayout.LayoutParams(-1, dp(42)).apply { bottomMargin = dp(8) })

        val todos = db.getTodos(true)
        if (todos.isEmpty()) {
            contentContainer.addView(emptyCard("কোনো টু-ডু কাজ নেই।"))
        } else {
            for (t in todos) {
                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = glassCard("#0E1629", if (t.done) "#1E293B" else "#223252", 16)
                    setPadding(dp(14), dp(10), dp(8), dp(10))
                }
                box.addView(TextView(this).apply {
                    text = (if (t.done) "☑️ " else "⬜ ") + t.title
                    textSize = 13f
                    setTextColor(if (t.done) Color.parseColor("#64748B") else Color.WHITE)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (!t.done) {
                    box.addView(Button(this).apply {
                        text = "✓"
                        setTextColor(Color.parseColor("#34D399"))
                        setBackgroundColor(Color.TRANSPARENT)
                        setOnClickListener { db.completeTodo(t.id); renderAnalyticsTab() }
                    }, LinearLayout.LayoutParams(dp(40), dp(36)))
                }
                box.addView(Button(this).apply {
                    text = "✕"
                    setTextColor(Color.parseColor("#FB7185"))
                    setBackgroundColor(Color.TRANSPARENT)
                    setOnClickListener { db.deleteTodo(t.id); renderAnalyticsTab() }
                }, LinearLayout.LayoutParams(dp(40), dp(36)))
                contentContainer.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            }
        }

        contentContainer.addView(sectionTitle("CUSTOM ROUTINES"))
        val btnAddRoutine = Button(this).apply {
            text = "+ নতুন কাস্টম রুটিন তৈরি করুন"
            isAllCaps = false
            textSize = 12.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            background = gradientBtn("#059669", "#10B981", 14)
            setOnClickListener {
                val layout = LinearLayout(this@OstadStudioActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(20), dp(10), dp(20), dp(6))
                }
                val etName = EditText(this@OstadStudioActivity).apply { hint = "রুটিনের নাম (যেমন: সকালের রুটিন)" }
                val etSteps = EditText(this@OstadStudioActivity).apply { hint = "কমান্ড (যেমন: দিনের খবর বলো এবং ব্রাইটনেস ৮০ করো)" }
                layout.addView(etName)
                layout.addView(etSteps)
                AlertDialog.Builder(this@OstadStudioActivity)
                    .setTitle("নতুন রুটিন")
                    .setView(layout)
                    .setPositiveButton("সেভ করুন") { _, _ ->
                        val n = etName.text.toString().trim()
                        val s = etSteps.text.toString().trim()
                        if (n.isNotEmpty() && s.isNotEmpty()) {
                            db.saveRoutine(n, s)
                            HapticHelper.confirm(this@OstadStudioActivity)
                            renderAnalyticsTab()
                        }
                    }
                    .setNegativeButton("বাতিল", null)
                    .show()
            }
        }
        contentContainer.addView(btnAddRoutine, LinearLayout.LayoutParams(-1, dp(42)).apply { bottomMargin = dp(8) })

        val routines = db.getRoutines()
        if (routines.isEmpty()) {
            contentContainer.addView(emptyCard("কোনো কাস্টম রুটিন তৈরি করা নেই।"))
        } else {
            for (rt in routines) {
                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = glassCard("#0E1629", "#223252", 16)
                    setPadding(dp(14), dp(10), dp(8), dp(10))
                }
                box.addView(TextView(this).apply {
                    text = "🔁 ${rt.name}\n${rt.stepsCommand}"
                    textSize = 12.5f
                    setTextColor(Color.WHITE)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                box.addView(Button(this).apply {
                    text = "▶"
                    setTextColor(Color.parseColor("#22D3EE"))
                    setBackgroundColor(Color.TRANSPARENT)
                    setOnClickListener {
                        Toast.makeText(this@OstadStudioActivity, "রুটিন চালু হচ্ছে: ${rt.name}", Toast.LENGTH_SHORT).show()
                        AgentOrchestrator.start(this@OstadStudioActivity, rt.stepsCommand)
                    }
                }, LinearLayout.LayoutParams(dp(40), dp(36)))
                box.addView(Button(this).apply {
                    text = "✕"
                    setTextColor(Color.parseColor("#FB7185"))
                    setBackgroundColor(Color.TRANSPARENT)
                    setOnClickListener { db.deleteRoutine(rt.id); renderAnalyticsTab() }
                }, LinearLayout.LayoutParams(dp(40), dp(36)))
                contentContainer.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            }
        }

        val btnDiag = Button(this).apply {
            text = "🩺 Full System Diagnostic Report"
            isAllCaps = false
            textSize = 13.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            background = gradientBtn("#6366F1", "#8B5CF6", 14)
            setOnClickListener {
                AlertDialog.Builder(this@OstadStudioActivity)
                    .setTitle("Ostad v10.0 Diagnostic Doctor")
                    .setMessage(DiagnosticDoctor.runFullCheck(this@OstadStudioActivity, true))
                    .setPositiveButton("OK", null)
                    .show()
            }
        }
        contentContainer.addView(btnDiag, LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(12) })
    }

    // ─────────────────── TAB 4: PRO SETTINGS ───────────────────

    private fun renderProSettingsTab() {
        contentContainer.removeAllViews()
        contentContainer.addView(sectionTitle("VOICE, CURSOR & SAFETY CONTROLS"))

        val etWake = labeledInput("Wake Phrase (যেমন: ওস্তাদ / Ostad)", prefs.wakePhrase)
        val etSpeed = labeledInput("TTS Speaking Speed (0.6 - 2.0)", prefs.readingSpeed.toString(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val etPitch = labeledInput("TTS Voice Pitch (0.6 - 1.5)", prefs.voicePitch.toString(), InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val etCursor = labeledInput("Touch Cursor Step Speed (24 - 200 px)", prefs.cursorStepSpeedPx.toString(), InputType.TYPE_CLASS_NUMBER)
        val etBudget = labeledInput("Daily API Request Budget (0 = unlimited)", prefs.dailyRequestBudget.toString(), InputType.TYPE_CLASS_NUMBER)

        contentContainer.addView(styledSwitch("Sentence-Level Streaming TTS", prefs.streamingTtsEnabled) { prefs.streamingTtsEnabled = it }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        contentContainer.addView(styledSwitch("Voice Barge-In (বলার সময় বাধা দিলে থামবে)", prefs.bargeInEnabled) { prefs.bargeInEnabled = it }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        contentContainer.addView(styledSwitch("Reduced Motion (কম অ্যানিমেশন / ব্যাটারি সাশ্রয়)", prefs.reducedMotionEnabled) { prefs.reducedMotionEnabled = it }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        contentContainer.addView(styledSwitch("OTP Auto-Capture (ঐচ্ছিক — ডিফল্ট OFF)", prefs.otpAutoCaptureEnabled) { prefs.otpAutoCaptureEnabled = it }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        contentContainer.addView(sectionTitle("SECONDARY AI PROVIDER (OPENAI-COMPATIBLE)"))
        val etSecUrl = labeledInput("Base URL (e.g. https://api.openai.com/v1/chat/completions)", prefs.secondaryApiBaseUrl)
        val etSecModel = labeledInput("Model Name (e.g. gpt-4o-mini)", prefs.secondaryModel)
        val etSecKey = labeledInput("Encrypted API Key (optional)", prefs.secondaryApiKey, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)

        val btnSave = Button(this).apply {
            text = "💾 Save v10.0 Pro Settings"
            isAllCaps = false
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            background = gradientBtn("#6366F1", "#06B6D4", 16)
            setOnClickListener {
                prefs.wakePhrase = etWake.text.toString().ifBlank { "ওস্তাদ" }
                prefs.readingSpeed = etSpeed.text.toString().toFloatOrNull() ?: 1.0f
                prefs.voicePitch = etPitch.text.toString().toFloatOrNull() ?: 1.0f
                prefs.cursorStepSpeedPx = etCursor.text.toString().toIntOrNull() ?: 72
                prefs.dailyRequestBudget = etBudget.text.toString().toIntOrNull() ?: 300
                prefs.secondaryApiBaseUrl = etSecUrl.text.toString()
                prefs.secondaryModel = etSecModel.text.toString()
                prefs.secondaryApiKey = etSecKey.text.toString()
                HapticHelper.confirm(this@OstadStudioActivity)
                Toast.makeText(this@OstadStudioActivity, "Ostad v10.0 Pro settings saved!", Toast.LENGTH_SHORT).show()
            }
        }
        contentContainer.addView(btnSave, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(12); bottomMargin = dp(20) })
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 11f
        letterSpacing = 0.1f
        setTypeface(Typeface.DEFAULT_BOLD)
        setTextColor(Color.parseColor("#22D3EE"))
        setPadding(dp(2), dp(12), 0, dp(8))
    }

    private fun emptyCard(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 12.5f
        setTextColor(Color.parseColor("#64748B"))
        background = glassCard("#0B1120", "#1E2C47", 14)
        setPadding(dp(14), dp(14), dp(14), dp(14))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
    }

    private fun kpiCard(value: String, labelText: String, accentHex: String): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = glassCard("#0E1629", "#223252", 16)
            setPadding(dp(10), dp(12), dp(10), dp(12))
            addView(TextView(this@OstadStudioActivity).apply {
                text = value
                textSize = 17f
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextColor(Color.parseColor(accentHex))
            })
            addView(TextView(this@OstadStudioActivity).apply {
                text = labelText
                textSize = 10.5f
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(0, dp(2), 0, 0)
            })
        }
    }

    private fun styledSwitch(labelText: String, checked: Boolean, onChange: (Boolean) -> Unit): Switch {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        return Switch(this).apply {
            text = labelText
            textSize = 13f
            setTextColor(Color.parseColor("#F1F5F9"))
            isChecked = checked
            background = glassCard("#0E1629", "#223252", 16)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            thumbTintList = ColorStateList(states, intArrayOf(0xFFF8FAFC.toInt(), 0xFF94A3B8.toInt()))
            trackTintList = ColorStateList(states, intArrayOf(0xFF06B6D4.toInt(), 0xFF1E293B.toInt()))
            setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        }
    }

    private fun labeledInput(labelText: String, value: String, inputTypeFlag: Int = InputType.TYPE_CLASS_TEXT): EditText {
        contentContainer.addView(TextView(this).apply {
            text = labelText
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(2), dp(6), 0, dp(4))
        })
        val et = EditText(this).apply {
            setText(value)
            inputType = inputTypeFlag
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            background = glassCard("#0A1020", "#253659", 14)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            textSize = 13.5f
        }
        contentContainer.addView(et, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        return et
    }
}
