package com.khademul.voiceagent

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.khademul.voiceagent.util.AppUpdateManager
import com.khademul.voiceagent.util.HapticHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean

/**
 * আপডেট সেন্টার — আপডেট ইনফো (ভার্সন, চেঞ্জলগ, সাইজ) → ডাউনলোডের আগেই ইনস্টল
 * পারমিশন → প্রগ্রেস সহ ডাউনলোড → Install Now → সিস্টেম ইনস্টলার।
 */
class UpdateCenterActivity : AppCompatActivity() {

    private var latestInfo: AppUpdateManager.UpdateInfo? = null
    private var pendingDownloadAfterPermission = false
    private var downloadThread: Thread? = null
    private val downloadCancel = AtomicBoolean(false)
    private var isDownloading = false

    private lateinit var tvStatus: TextView
    private lateinit var cardUpdate: LinearLayout
    private lateinit var tvVersions: TextView
    private lateinit var tvMeta: TextView
    private lateinit var tvChangelog: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var tvProgress: TextView
    private lateinit var btnDownload: Button
    private lateinit var btnInstall: Button
    private lateinit var btnCheck: Button

    private val d by lazy { resources.displayMetrics.density }

    @SuppressLint("SetTextI18n")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setTitle("আপডেট সেন্টার")

        val scroll = ScrollView(this).apply { setBackgroundColor(Color.parseColor("#040711")) }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((16 * d).toInt(), (16 * d).toInt(), (16 * d).toInt(), (24 * d).toInt())
        }
        scroll.addView(root)
        setContentView(scroll)

        // ---- Header ----
        root.addView(TextView(this).apply {
            text = "⬆️ ওস্তাদ আপডেট সেন্টার"
            textSize = 20f
            setTextColor(Color.parseColor("#F8FAFC"))
            typeface = Typeface.DEFAULT_BOLD
        })

        // ---- Update info card ----
        cardUpdate = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_console_card)
            setPadding((14 * d).toInt(), (12 * d).toInt(), (14 * d).toInt(), (12 * d).toInt())
        }
        tvVersions = TextView(this).apply {
            textSize = 14.5f
            setTextColor(Color.parseColor("#22D3EE"))
            typeface = Typeface.DEFAULT_BOLD
        }
        tvMeta = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
        }
        tvChangelog = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#E2E8F0"))
            setLineSpacing(4f, 1f)
            movementMethod = android.text.method.LinkMovementMethod.getInstance()
        }
        cardUpdate.addView(tvVersions)
        cardUpdate.addView(tvMeta)
        cardUpdate.addView(View(this).apply { setBackgroundColor(Color.parseColor("#1D2A44")) },
            LinearLayout.LayoutParams(-1, 1).apply { topMargin = (8 * d).toInt(); bottomMargin = (8 * d).toInt() })
        cardUpdate.addView(tvChangelog)
        root.addView(cardUpdate, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * d).toInt() })

        // ---- Progress ----
        tvStatus = TextView(this).apply {
            text = "⏳ নতুন আপডেট চেক করা হচ্ছে..."
            textSize = 13f
            setTextColor(Color.parseColor("#FBBF24"))
        }
        root.addView(tvStatus, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (12 * d).toInt() })

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#22D3EE"))
            visibility = View.GONE
        }
        root.addView(progressBar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (8 * d).toInt() })

        tvProgress = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#22D3EE"))
            visibility = View.GONE
        }
        root.addView(tvProgress, LinearLayout.LayoutParams(-1, -2).apply { topMargin = (4 * d).toInt() })

        // ---- Buttons ----
        fun pill(text: String, color: Int): Button = Button(this).apply {
            this.text = text
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { cornerRadius = 30 * d; setColor(color) }
        }

        btnDownload = pill("⬇️ নতুন ভার্সন ডাউনলোড করুন", Color.parseColor("#6C5CE7")).apply {
            setOnClickListener {
                HapticHelper.tick(this@UpdateCenterActivity)
                beginDownloadFlow()
            }
        }
        btnInstall = pill("✅ এখন ইনস্টল করুন", Color.parseColor("#10B981")).apply {
            setOnClickListener {
                HapticHelper.confirm(this@UpdateCenterActivity)
                installNow()
            }
        }
        btnCheck = pill("🔄 আবার আপডেট চেক করুন", Color.parseColor("#334155")).apply {
            setOnClickListener {
                HapticHelper.tick(this@UpdateCenterActivity)
                startCheck()
            }
        }

        root.addView(btnDownload, LinearLayout.LayoutParams(-1, (52 * d).toInt()).apply { topMargin = (14 * d).toInt() })
        root.addView(btnInstall, LinearLayout.LayoutParams(-1, (52 * d).toInt()).apply { topMargin = (8 * d).toInt() })
        root.addView(btnCheck, LinearLayout.LayoutParams(-1, (46 * d).toInt()).apply { topMargin = (8 * d).toInt() })

        root.addView(TextView(this).apply {
            text = "ℹ️ ইনস্টলের সময় সিস্টেম চাইলে \"এই সোর্স থেকে ইনস্টল করতে দিন\" অনুমতিটি চালু করে দিন — এটি আপনার ডাউনলোড করা ওস্তাদ আপডেট ইনস্টল করার জন্যই লাগে।"
            textSize = 12f
            setTextColor(Color.parseColor("#64748B"))
            setPadding(0, (10 * d).toInt(), 0, 0)
        })

        showDownloadedStateIfReady()
        startCheck()
    }

    override fun onResume() {
        super.onResume()
        // পারমিশন নিতে সেটিংসে গিয়ে ফিরে এসেছে → সাথে সাথে ডাউনলোড শুরু
        if (pendingDownloadAfterPermission && AppUpdateManager.canRequestInstalls(this)) {
            pendingDownloadAfterPermission = false
            Toast.makeText(this, "✓ ইনস্টল পারমিশন পাওয়া গেছে — ডাউনলোড শুরু হচ্ছে", Toast.LENGTH_LONG).show()
            startDownload()
        }
    }

    private fun startCheck() {
        tvStatus.text = "⏳ নতুন আপডেট চেক করা হচ্ছে..."
        tvStatus.setTextColor(Color.parseColor("#FBBF24"))
        cardUpdate.visibility = View.GONE
        btnDownload.visibility = View.GONE
        btnInstall.visibility = View.GONE
        Thread {
            val info = AppUpdateManager.checkForUpdate()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                latestInfo = info
                if (info != null) renderUpdateInfo(info) else renderNoUpdate()
            }
        }.start()
    }

    @SuppressLint("SetTextI18n")
    private fun renderUpdateInfo(info: AppUpdateManager.UpdateInfo) {
        cardUpdate.visibility = View.VISIBLE
        tvVersions.text = "নতুন ভার্সন: v${info.versionName}  (বিল্ড ${info.versionCode})\nবর্তমান ভার্সন: v${AppUpdateManager.currentVersionName()}  (বিল্ড ${AppUpdateManager.currentVersionCode()})"
        tvMeta.text = "📦 সাইজ: ${info.sizeMbText()}    •    🗓️ ${formatDate(info.publishedAt)}"
        tvChangelog.text = "🆕 এই আপডেটে যা আছে:\n\n${info.changelog}"

        tvStatus.text = "🎉 নতুন আপডেট পাওয়া গেছে!"
        tvStatus.setTextColor(Color.parseColor("#10B981"))
        btnDownload.visibility = View.VISIBLE
        btnDownload.text = "⬇️ ডাউনলোড শুরু করুন (${info.sizeMbText()})"
        btnInstall.visibility = if (AppUpdateManager.hasDownloadedApk(this)) View.VISIBLE else View.GONE
    }

    private fun renderNoUpdate() {
        cardUpdate.visibility = View.VISIBLE
        tvVersions.text = "✓ আপনার ওস্তাদ সম্পূর্ণ আপ-টু-ডেট"
        tvMeta.text = "বর্তমান ভার্সন: v${AppUpdateManager.currentVersionName()}  (বিল্ড ${AppUpdateManager.currentVersionCode()})"
        tvChangelog.text = "GitHub-এ নতুন কোনো রিলিজ পাওয়া যায়নি। পরে আবার চেক করুন।"
        tvStatus.text = "✓ আপ-টু-ডেট (চেক ${SimpleDateFormat("HH:mm", Locale.US).format(Date())})"
        tvStatus.setTextColor(Color.parseColor("#10B981"))
        btnDownload.visibility = View.GONE
        btnInstall.visibility = if (AppUpdateManager.hasDownloadedApk(this)) View.VISIBLE else View.GONE
    }

    /** ডাউনলোড শুরুর আগেই ইনস্টল পারমিশন নিশ্চিত করে — ইউজারের নির্দেশনা অনুযায়ী। */
    private fun beginDownloadFlow() {
        if (isDownloading) return
        if (!AppUpdateManager.canRequestInstalls(this)) {
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("🔐 ইনস্টল পারমিশন দরকার")
                .setMessage(
                    "ডাউনলোড শুরুর আগেই ওস্তাদকে \"অজানা অ্যাপ ইনস্টল করার\" অনুমতি নিতে হবে, " +
                        "যাতে ডাউনলোড শেষ হওয়ার পর সরাসরি আপডেট ইনস্টল করা যায়।\n\n" +
                        "পরের স্ক্রিনে \"এই সোর্স থেকে ইনস্টল করতে দিন\" চালু করুন — " +
                        "ফিরে এলে ডাউনলোড নিজে থেকেই শুরু হয়ে যাবে।"
                )
                .setPositiveButton("পারমিশন দিন") { _, _ ->
                    pendingDownloadAfterPermission = true
                    AppUpdateManager.requestInstallPermission(this)
                }
                .setNegativeButton("এখন নয়", null)
                .show()
            return
        }
        startDownload()
    }

    private fun startDownload() {
        val info = latestInfo
        if (info == null || isDownloading) return
        if (!AppUpdateManager.canRequestInstalls(this)) {
            pendingDownloadAfterPermission = true
            AppUpdateManager.requestInstallPermission(this)
            return
        }
        isDownloading = true
        downloadCancel.set(false)
        btnDownload.visibility = View.GONE
        btnInstall.visibility = View.GONE
        progressBar.visibility = View.VISIBLE
        progressBar.progress = 0
        tvProgress.visibility = View.VISIBLE
        tvProgress.text = "⬇️ প্রস্তুত হচ্ছে..."
        tvStatus.text = "⬇️ ডাউনলোড হচ্ছে — অ্যাপটি খুলে রাখুন"
        tvStatus.setTextColor(Color.parseColor("#22D3EE"))

        val dest = AppUpdateManager.targetApkFile(this)
        downloadThread = Thread {
            val ok = AppUpdateManager.downloadApk(info.downloadUrl, dest, downloadCancel) { p ->
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    progressBar.progress = p.percent
                    tvProgress.text = "${p.percent}%  •  ${p.downloadedMbText()} / ${p.totalMbText()} MB  •  ${p.speedText()}"
                }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                isDownloading = false
                progressBar.visibility = View.GONE
                tvProgress.visibility = View.GONE
                if (ok && AppUpdateManager.hasDownloadedApk(this)) {
                    HapticHelper.confirm(this)
                    tvStatus.text = "✅ ডাউনলোড সম্পন্ন — এখন ইনস্টল করুন"
                    tvStatus.setTextColor(Color.parseColor("#10B981"))
                    btnInstall.visibility = View.VISIBLE
                    installNow()
                } else if (downloadCancel.get()) {
                    tvStatus.text = "⏹️ ডাউনলোড বাতিল করা হয়েছে"
                    tvStatus.setTextColor(Color.parseColor("#94A3B8"))
                    btnDownload.visibility = View.VISIBLE
                } else {
                    tvStatus.text = "❌ ডাউনলোড ব্যর্থ — ইন্টারনেট চেক করে আবার চেষ্টা করুন"
                    tvStatus.setTextColor(Color.parseColor("#FB7185"))
                    btnDownload.visibility = View.VISIBLE
                }
            }
        }
        downloadThread?.start()
    }

    private fun installNow() {
        if (!AppUpdateManager.canRequestInstalls(this)) {
            Toast.makeText(this, "প্রথমে ইনস্টল পারমিশন দিন", Toast.LENGTH_LONG).show()
            AppUpdateManager.requestInstallPermission(this)
            return
        }
        val apk = AppUpdateManager.targetApkFile(this)
        if (!AppUpdateManager.hasDownloadedApk(this)) {
            Toast.makeText(this, "আগে আপডেটটি ডাউনলোড করুন", Toast.LENGTH_SHORT).show()
            btnDownload.visibility = View.VISIBLE
            return
        }
        val ok = AppUpdateManager.promptInstall(this, apk)
        if (!ok) Toast.makeText(this, "ইনস্টলার চালু করা যায়নি — আবার চেষ্টা করুন", Toast.LENGTH_SHORT).show()
    }

    private fun showDownloadedStateIfReady() {
        if (AppUpdateManager.hasDownloadedApk(this)) {
            tvStatus.text = "✅ আপডেট আগেই ডাউনলোড হয়ে আছে — এখন ইনস্টল করতে পারেন"
            tvStatus.setTextColor(Color.parseColor("#10B981"))
            btnInstall.visibility = View.VISIBLE
        }
    }

    private fun formatDate(iso: String): String {
        return try {
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            sdf.timeZone = TimeZone.getTimeZone("UTC")
            val dt = sdf.parse(iso) ?: return ""
            val out = SimpleDateFormat("dd MMM yyyy", Locale.US)
            "প্রকাশ: ${out.format(dt)}"
        } catch (_: Exception) {
            ""
        }
    }

    override fun onDestroy() {
        downloadCancel.set(true)
        super.onDestroy()
    }
}
