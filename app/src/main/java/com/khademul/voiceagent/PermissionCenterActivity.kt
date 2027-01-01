package com.khademul.voiceagent

import android.Manifest.permission as P
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.khademul.voiceagent.assistant.OstadVoiceInteractionService
import com.khademul.voiceagent.service.AgentAccessibilityService
import com.khademul.voiceagent.service.AgentNotificationListener

/**
 * Ostad v10.0 Permission Center — Redesigned Midnight Obsidian Glass Dashboard.
 * Features a visual System Readiness hero card, Required Core vs Optional Power grouping,
 * transparent Bengali explanations, and zero forced Settings loops.
 */
class PermissionCenterActivity : AppCompatActivity() {
    private class Item(
        val title: String,
        val whyNeeded: String,
        val required: Boolean,
        val on: () -> Boolean,
        val isRuntime: Boolean = false,
        val enable: () -> Unit
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
    }

    override fun onResume() {
        super.onResume()
        render()
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r)
        render()
    }

    private fun granted(p: String) = checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED

    private fun appDetails() = open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))

    private fun open(i: Intent) {
        try { startActivity(i) } catch (_: Exception) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }

    private fun special(action: String) = open(Intent(action, Uri.parse("package:$packageName")))

    private fun runtime(title: String, whyNeeded: String, required: Boolean, vararg perms: String) =
        Item(title, whyNeeded, required, { perms.all { granted(it) } }, isRuntime = true, enable = {
            val store = getSharedPreferences("perm_center", MODE_PRIVATE)
            val blocked = store.getBoolean(title, false) && perms.none { granted(it) || shouldShowRequestPermissionRationale(it) }
            store.edit().putBoolean(title, true).apply()
            if (blocked) appDetails() else requestPermissions(arrayOf(*perms), 7)
        })

    private fun secureHas(key: String, cls: Class<*>): Boolean {
        val me = ComponentName(this, cls)
        return Settings.Secure.getString(contentResolver, key).orEmpty().split(':')
            .any { ComponentName.unflattenFromString(it) == me }
    }

    private fun items(): List<Item> = buildList {
        add(runtime("মাইক্রোফোন", "ভয়েস কমান্ড, হ্যান্ডস-ফ্রি বাবল এবং ওয়েক-ওয়ার্ড শোনার জন্য আবশ্যক।", true, P.RECORD_AUDIO))
        add(Item(
            "Accessibility (স্ক্রিন কন্ট্রোল)",
            "অন্য অ্যাপে ক্লিক, টাইপ, স্ক্রল ও স্ক্রিন পড়ার জন্য আবশ্যক।",
            true,
            { secureHas("enabled_accessibility_services", AgentAccessibilityService::class.java) }
        ) { open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        if (Build.VERSION.SDK_INT >= 33) {
            add(runtime("নোটিফিকেশন", "রিমাইন্ডার এবং ব্যাকগ্রাউন্ড স্ট্যাটাস দেখানোর জন্য আবশ্যক।", true, P.POST_NOTIFICATIONS))
        }
        add(Item(
            "অন্য অ্যাপের উপরে দেখানো (Overlay)",
            "ভাসমান হ্যান্ডস-ফ্রি বাবল, স্টপ পিল ও টাচ কার্সর দেখানোর জন্য।",
            false,
            { Settings.canDrawOverlays(this@PermissionCenterActivity) }
        ) { special(Settings.ACTION_MANAGE_OVERLAY_PERMISSION) })
        add(Item(
            "নোটিফিকেশন পড়া",
            "নোটিফিকেশন ডাইজেস্ট এবং অ্যালার্ট পড়ার জন্য (ঐচ্ছিক)।",
            false,
            { secureHas("enabled_notification_listeners", AgentNotificationListener::class.java) }
        ) { open(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")) })
        add(Item(
            "ডিফল্ট অ্যান্ড্রয়েড অ্যাসিস্ট্যান্ট (Default Digital Assistant)",
            "হোম/পাওয়ার বাটন বা কর্নার সোয়াইপ করলে ওস্তাদ সরাসরি স্ক্রিন পড়ে ও স্ক্রিনশট নিয়ে কাজ করবে।",
            false,
            { OstadVoiceInteractionService.isActiveDefaultAssistant(this@PermissionCenterActivity) }
        ) { OstadVoiceInteractionService.openDefaultAssistantSetup(this@PermissionCenterActivity) })
        add(runtime("কনট্যাক্ট", "নাম বলে কল বা মেসেজ করার জন্য।", false, P.READ_CONTACTS))
        add(runtime("ফোন ও কল লগ", "ভয়েস দিয়ে কল করা ও মিসড কল দেখার জন্য।", false, P.CALL_PHONE, P.READ_PHONE_STATE, P.READ_CALL_LOG))
        if (Build.VERSION.SDK_INT >= 26) add(runtime("কল রিসিভ", "হ্যান্ডস-ফ্রি কল রিসিভ করার জন্য (ঐচ্ছিক)।", false, P.ANSWER_PHONE_CALLS))
        add(Item(
            "অজানা অ্যাপ ইনস্টল (আপডেট)",
            "আপডেট সেন্টার থেকে ওস্তাদের নতুন ভার্সন সরাসরি ইনস্টল করার জন্য।",
            false,
            { packageManager.canRequestPackageInstalls() }
        ) { special(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES) })
        add(runtime("SMS", "আপনার অনুমোদন সাপেক্ষে SMS পাঠানো ও পড়ার জন্য।", false, P.SEND_SMS, P.READ_SMS))
        add(runtime("ক্যালেন্ডার", "মিটিং/ইভেন্ট যোগ করা ও দেখার জন্য।", false, P.READ_CALENDAR, P.WRITE_CALENDAR))
        add(runtime("লোকেশন", "আশেপাশের স্থান বা রুট খোঁজার জন্য (ঐচ্ছিক)।", false, P.ACCESS_FINE_LOCATION, P.ACCESS_COARSE_LOCATION))
        add(runtime("ক্যামেরা / টর্চ", "ভয়েস দিয়ে ফ্ল্যাশলাইট অন/অফ করার জন্য।", false, P.CAMERA))
        if (Build.VERSION.SDK_INT >= 31) add(runtime("Bluetooth", "ব্লুটুথ স্ট্যাটাস দেখার জন্য।", false, P.BLUETOOTH_CONNECT))
        add(Item(
            "সিস্টেম সেটিংস বদলানো",
            "স্ক্রিন ব্রাইটনেস কমানো/বাড়ানোর জন্য।",
            false,
            { Settings.System.canWrite(this@PermissionCenterActivity) }
        ) { special(Settings.ACTION_MANAGE_WRITE_SETTINGS) })
        add(Item(
            "Do Not Disturb",
            "ফোকাস মোড ও ঘুম মোডে ফোন সাইলেন্ট করার জন্য।",
            false,
            { getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted }
        ) { open(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) })
        add(Item(
            "ব্যাটারি সীমা ছাড়া চলা",
            "রিমাইন্ডার ও হ্যান্ডস-ফ্রি বাবল ব্যাকগ্রাউন্ডে বন্ধ না হওয়ার জন্য।",
            false,
            { getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName) }
        ) { special(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS) })
        if (Build.VERSION.SDK_INT >= 31) {
            add(Item(
                "সঠিক সময়ের রিমাইন্ডার",
                "নির্দিষ্ট সময়ে অ্যালার্ম/রিমাইন্ডার বাজানোর জন্য।",
                false,
                { getSystemService(AlarmManager::class.java).canScheduleExactAlarms() }
            ) { special(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM) })
        }
        if (Build.VERSION.SDK_INT >= 30) {
            add(Item(
                "সব ফাইল অ্যাক্সেস",
                "ডকুমেন্ট (TXT/PDF/DOCX) পড়ার জন্য (ঐচ্ছিক)।",
                false,
                { Environment.isExternalStorageManager() }
            ) { special(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION) })
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun glassCard(borderColor: Int = 0xFF223252.toInt(), bgColor: Int = 0xFF0E1629.toInt()) =
        GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(bgColor)
        }

    private fun gradientButton(start: Int, end: Int) =
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(start, end)).apply {
            cornerRadius = dp(14).toFloat()
        }

    private fun pillBadge(bg: Int, stroke: Int) = GradientDrawable().apply {
        cornerRadius = dp(99).toFloat()
        setColor(bg)
    }

    private fun label(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = t
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(Typeface.DEFAULT_BOLD)
    }

    private fun render() {
        val list = items()
        val totalOn = list.count { it.on() }
        val reqCount = list.count { it.required }
        val reqOn = list.count { it.required && it.on() }
        val pct = if (list.isNotEmpty()) (totalOn * 100 / list.size) else 100

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(28))
        }

        // Top Header Bar
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(14))
        }
        header.addView(Button(this).apply {
            text = "←"
            textSize = 18f
            setTextColor(Color.WHITE)
            background = glassCard(0xFF27395E.toInt(), 0xFF131D35.toInt())
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(44), dp(42)).apply { marginEnd = dp(12) })
        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titleCol.addView(label("Permission Center", 20f, Color.WHITE, bold = true))
        titleCol.addView(label("স্বচ্ছ ও নিরাপদ অ্যান্ড্রয়েড অ্যাক্সেস কন্ট্রোল", 11.5f, 0xFF94A3B8.toInt()))
        header.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header)

        // System Readiness Hero Card
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassCard(0xFF3B82F6.toInt(), 0xFF101A36.toInt())
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val heroTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heroTop.addView(label("System Readiness", 14f, 0xFF22D3EE.toInt(), bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        heroTop.addView(label("$pct% Ready", 14f, if (reqOn == reqCount) 0xFF34D399.toInt() else 0xFFFBBF24.toInt(), bold = true))
        hero.addView(heroTop)

        hero.addView(label(
            "মোট চালু: $totalOn/${list.size}  •  আবশ্যক (Required): $reqOn/$reqCount",
            12.5f,
            0xFFCBD5E1.toInt()
        ).apply { setPadding(0, dp(6), 0, dp(8)) })

        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = pct
            progressTintList = ColorStateList.valueOf(if (reqOn == reqCount) 0xFF10B981.toInt() else 0xFF22D3EE.toInt())
            progressBackgroundTintList = ColorStateList.valueOf(0xFF1E293B.toInt())
        }
        hero.addView(bar, LinearLayout.LayoutParams(-1, dp(8)))

        val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        actionRow.addView(Button(this).apply {
            text = if (reqOn < reqCount) "⚡ আবশ্যক অনুমতি চালু করুন" else "✨ পরবর্তী ঐচ্ছিক অনুমতি দিন"
            isAllCaps = false
            textSize = 13f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            background = gradientButton(0xFF6366F1.toInt(), 0xFF06B6D4.toInt())
            setOnClickListener {
                val nextReq = list.firstOrNull { it.required && !it.on() }
                    ?: list.firstOrNull { !it.on() }
                nextReq?.enable()
            }
        }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
        actionRow.addView(Button(this).apply {
            text = "↻"
            textSize = 16f
            setTextColor(0xFF38BDF8.toInt())
            background = glassCard(0xFF27395E.toInt(), 0xFF131D35.toInt())
            setOnClickListener { render() }
        }, LinearLayout.LayoutParams(dp(48), dp(44)))
        hero.addView(actionRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        root.addView(hero, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // Real Android Default Digital Assistant Toggle & Power Card
        val power = OstadVoiceInteractionService.getPowerStatus(this)
        val statesTop = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val assistCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassCard(
                borderColor = if (power.isDefaultAssistant) 0xFF10B981.toInt() else 0xFF8B5CF6.toInt(),
                bgColor = 0xFF0E1629.toInt()
            )
            setPadding(dp(15), dp(14), dp(15), dp(14))
        }
        val assistSwitch = Switch(this).apply {
            text = "🤖 Android Default Assistant (ওস্তাদ)"
            textSize = 14.5f
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(Color.WHITE)
            isChecked = power.isDefaultAssistant
            thumbTintList = ColorStateList(statesTop, intArrayOf(0xFFF8FAFC.toInt(), 0xFF94A3B8.toInt()))
            trackTintList = ColorStateList(statesTop, intArrayOf(0xFF10B981.toInt(), 0xFF1E293B.toInt()))
            setOnClickListener {
                isChecked = OstadVoiceInteractionService.isActiveDefaultAssistant(this@PermissionCenterActivity)
                OstadVoiceInteractionService.openDefaultAssistantSetup(this@PermissionCenterActivity)
            }
        }
        assistCard.addView(assistSwitch)
        val powerSummary = buildString {
            append("অ্যাসিস্ট্যান্ট পাওয়ার: ${power.readyCount()}/${power.totalCount()} প্রস্তুত  •  ")
            append(if (power.isDefaultAssistant) "✓ Default Assistant চালু" else "⚪ Default Assistant সেট করুন")
            append("\n")
            append(if (power.hasAccessibility) "✓ স্ক্রিন কন্ট্রোল  " else "✗ স্ক্রিন কন্ট্রোল  ")
            append(if (power.hasOverlay) "✓ হ্যান্ডস-ফ্রি  " else "✗ হ্যান্ডস-ফ্রি  ")
            append(if (power.hasMic) "✓ মাইক  " else "✗ মাইক  ")
            append(if (power.hasNotificationAccess) "✓ নোটিফিকেশন  " else "✗ নোটিফিকেশন  ")
            append(if (power.hasCallsAndContacts) "✓ কল/কনট্যাক্ট" else "✗ কল/কনট্যাক্ট")
        }
        assistCard.addView(label(powerSummary, 11.5f, 0xFFCBD5E1.toInt()).apply {
            setPadding(0, dp(6), 0, 0)
        })
        root.addView(assistCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })

        // ─── v11.4 অফলাইন ভয়েস প্যাক কার্ড — এক জায়গা থেকেই মডেল ডাউনলোড/স্ট্যাটাস ───
        val asrCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = glassCard(borderColor = 0xFF22D3EE.toInt(), bgColor = 0xFF0C1B2E.toInt())
            setPadding(dp(15), dp(14), dp(15), dp(14))
        }
        asrCard.addView(label("🎧 অফলাইন ভয়েস প্যাক", 14f, 0xFF22D3EE.toInt(), bold = true))
        val asrStatus = label("", 11.5f, 0xFFCBD5E1.toInt()).apply { setPadding(0, dp(6), 0, 0) }
        val asrBtn = Button(this).apply {
            textSize = 12.5f; isAllCaps = false; stateListAnimator = null
            setTextColor(Color.WHITE)
            background = gradientButton(0xFF0891B2.toInt(), 0xFF155E75.toInt())
        }
        fun refreshAsrCard() {
            val ready = com.khademul.voiceagent.util.OfflineAsrEngine.isModelReady(this)
            val bytes = com.khademul.voiceagent.util.OfflineAsrEngine.downloadedBytes(this)
            asrStatus.text = if (ready) {
                "✓ ডিভাইস-মডেল রেডি (${com.khademul.voiceagent.util.OfflineAsrEngine.humanSize(bytes)}) — ইন্টারনেট ছাড়াই কথা চিনবে ও কমান্ড বুঝবে।"
            } else if (bytes > 0) {
                "⬇ আংশিক ডাউনলোড: ${com.khademul.voiceagent.util.OfflineAsrEngine.humanSize(bytes)} — ইন্টারনেট দিয়ে চালিয়ে যান (রেজিউম হবে)।"
            } else {
                "বাংলা+ইংরেজি কথা চেনার ডিভাইস-মডেল (~${com.khademul.voiceagent.util.OfflineAsrEngine.MODEL_TOTAL_MB}MB) একবার ডাউনলোড করলেই সারাজীবন অফলাইনে চলবে।"
            }
            asrBtn.text = if (ready) "✓ ইনস্টল হয়ে গেছে" else "⬇ এখন ডাউনলোড করুন"
            asrBtn.isEnabled = !ready
            asrBtn.alpha = if (ready) 0.6f else 1f
        }
        refreshAsrCard()
        asrCard.addView(asrStatus)
        asrBtn.setOnClickListener {
            if (com.khademul.voiceagent.util.OfflineAsrEngine.isModelReady(this)) return@setOnClickListener
            asrBtn.isEnabled = false
            asrBtn.text = "⬇ ০%"
            Thread {
                val ok = try {
                    com.khademul.voiceagent.util.OfflineAsrEngine.downloadModel(this) { _, pct, _ ->
                        runOnUiThread { if (!com.khademul.voiceagent.util.OfflineAsrEngine.isModelReady(this)) asrBtn.text = "⬇ $pct%" }
                    }
                } catch (_: Throwable) { false }
                runOnUiThread {
                    refreshAsrCard()
                    if (!ok) android.widget.Toast.makeText(this, "ডাউনলোড হয়নি — ইন্টারনেট দেখে আবার চাপুন (রেজিউম হবে)", android.widget.Toast.LENGTH_LONG).show()
                }
            }.start()
        }
        asrCard.addView(asrBtn, LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(10) })
        root.addView(asrCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })

        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        fun addSection(sectionHeader: String, sectionItems: List<Item>) {
            root.addView(label(sectionHeader, 11f, 0xFF64748B.toInt(), bold = true).apply {
                letterSpacing = 0.1f
                setPadding(dp(2), dp(6), 0, dp(8))
            })
            for (item in sectionItems) {
                val active = item.on()
                val box = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = glassCard(
                        borderColor = if (active) 0xFF10B981.toInt() else if (item.required) 0xFF6366F1.toInt() else 0xFF223252.toInt(),
                        bgColor = 0xFF0E1629.toInt()
                    )
                    setPadding(dp(15), dp(13), dp(14), dp(13))
                }
                val topRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val s = Switch(this).apply {
                    text = item.title
                    textSize = 14.5f
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(Color.WHITE)
                    isChecked = active
                    thumbTintList = ColorStateList(states, intArrayOf(0xFFF8FAFC.toInt(), 0xFF94A3B8.toInt()))
                    trackTintList = ColorStateList(states, intArrayOf(0xFF06B6D4.toInt(), 0xFF1E293B.toInt()))
                    setOnClickListener {
                        val wantOn = isChecked
                        isChecked = item.on()
                        if (!wantOn && item.isRuntime) appDetails() else item.enable()
                    }
                }
                topRow.addView(s, LinearLayout.LayoutParams(-1, -2))
                box.addView(topRow)

                val metaRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(6), 0, 0)
                }
                val badgeView = label(
                    if (active) "✓ ACTIVE" else if (item.required) "REQUIRED" else "OPTIONAL",
                    9.5f,
                    if (active) 0xFF34D399.toInt() else if (item.required) 0xFFFBBF24.toInt() else 0xFF94A3B8.toInt(),
                    bold = true
                ).apply {
                    background = pillBadge(
                        if (active) 0xFF092A22.toInt() else 0xFF131D35.toInt(),
                        if (active) 0xFF10B981.toInt() else 0xFF27395E.toInt()
                    )
                    setPadding(dp(8), dp(2), dp(8), dp(2))
                }
                metaRow.addView(badgeView, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
                metaRow.addView(label(item.whyNeeded, 11.5f, 0xFF94A3B8.toInt()), LinearLayout.LayoutParams(0, -2, 1f))
                box.addView(metaRow)

                root.addView(box, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
            }
        }

        addSection("REQUIRED CORE PERMISSIONS", list.filter { it.required })
        addSection("OPTIONAL POWER CAPABILITIES", list.filter { !it.required })

        setContentView(ScrollView(this).apply {
            setBackgroundColor(0xFF040711.toInt())
            fitsSystemWindows = true
            overScrollMode = ScrollView.OVER_SCROLL_NEVER
            addView(root)
        })
    }
}
