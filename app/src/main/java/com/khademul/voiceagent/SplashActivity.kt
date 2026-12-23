package com.khademul.voiceagent

import android.animation.ValueAnimator
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.khademul.voiceagent.storage.SecurePrefs
import com.khademul.voiceagent.ui.OstadVoiceOrbView

/**
 * Ostad v10.0 TeleCloud-Style Obsidian-Aurora Cold-Start Splash Screen.
 * Renders the animated bioluminescent orb, tracked brand wordmark, glowing progress bar,
 * and clean zero-box developer credit directly on screen — ARM32 low-RAM safe,
 * tap-to-skip enabled, and lifecycle-guarded against post-finish leaks.
 */
class SplashActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private var launchedMain = false
    private var progressAnimator: ValueAnimator? = null

    private val launchRunnable = Runnable { openMain() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Immediately forward Assist / Voice / Shortcut / Share intents without splash delay
        val action = intent?.action
        if (action != null && action != Intent.ACTION_MAIN) {
            openMain()
            return
        }

        setContentView(R.layout.activity_splash)

        val prefs = SecurePrefs(this)
        val reducedMotion = prefs.reducedMotionEnabled

        val root = findViewById<FrameLayout>(R.id.splashRoot)
        val orbContainer = findViewById<FrameLayout>(R.id.splashOrbContainer)
        val auroraGlow = findViewById<View>(R.id.splashAuroraGlow)
        val voiceOrb = findViewById<OstadVoiceOrbView>(R.id.splashVoiceOrb)
        val tvBrand = findViewById<TextView>(R.id.tvSplashBrand)
        val tvTagline = findViewById<TextView>(R.id.tvSplashTagline)
        val tvVersion = findViewById<TextView>(R.id.tvSplashVersion)
        val progressTrack = findViewById<FrameLayout>(R.id.splashProgressTrack)
        val progressFill = findViewById<View>(R.id.splashProgressFill)
        val tvStatus = findViewById<TextView>(R.id.tvSplashStatus)
        val footer = findViewById<LinearLayout>(R.id.splashFooter)

        voiceOrb.setReducedMotion(reducedMotion)
        voiceOrb.setState(OstadVoiceOrbView.OrbState.LISTENING)

        // Tap anywhere to skip splash immediately
        root.setOnClickListener { openMain() }

        if (!reducedMotion) {
            orbContainer.alpha = 0f
            orbContainer.scaleX = 0.82f
            orbContainer.scaleY = 0.82f
            orbContainer.animate()
                .alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(520L)
                .setInterpolator(DecelerateInterpolator())
                .start()

            auroraGlow.alpha = 0.25f
            auroraGlow.animate()
                .alpha(0.95f)
                .setDuration(700L)
                .start()

            listOf(tvBrand, tvTagline, tvVersion, footer).forEachIndexed { idx, v ->
                v.alpha = 0f
                v.translationY = 14f * resources.displayMetrics.density
                v.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setStartDelay(120L + idx * 90L)
                    .setDuration(420L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
        }

        val durationMs = if (reducedMotion) 450L else 1250L

        progressTrack.post {
            val targetWidth = progressTrack.width.coerceAtLeast(1)
            progressAnimator = ValueAnimator.ofInt((targetWidth * 0.12f).toInt(), targetWidth).apply {
                duration = durationMs - 100L
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    val w = anim.animatedValue as Int
                    val lp = progressFill.layoutParams
                    lp.width = w
                    progressFill.layoutParams = lp
                    if (w > targetWidth * 0.65f) {
                        tvStatus.text = "ওস্তাদ v10.0 প্রস্তুত ✓"
                    }
                }
                start()
            }
        }

        handler.postDelayed(launchRunnable, durationMs)
    }

    private fun openMain() {
        if (launchedMain || isFinishing || isDestroyed) return
        launchedMain = true
        handler.removeCallbacks(launchRunnable)
        progressAnimator?.cancel()

        val next = Intent(this, MainActivity::class.java).apply {
            if (intent != null && intent.action != Intent.ACTION_MAIN) {
                action = intent.action
                intent.extras?.let { putExtras(it) }
                data = intent.data
            }
        }
        startActivity(next)
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
        finish()
    }

    override fun onDestroy() {
        handler.removeCallbacks(launchRunnable)
        progressAnimator?.cancel()
        progressAnimator = null
        super.onDestroy()
    }
}
