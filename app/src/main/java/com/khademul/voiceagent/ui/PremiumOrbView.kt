package com.khademul.voiceagent.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View

/**
 * Ostad v11.4 প্রিমিয়াম হ্যান্ডস-ফ্রি ফ্লোটিং অর্ব — মাল্টি-লেয়ার গ্লাস ডিজাইন:
 * বাইরের গ্লো ব্লুম → স্টপ-সমৃদ্ধ গ্লাস বডি → রিম লাইট → ঘূর্ণায়মান দ্বৈত আর্ক
 * → স্পেকুলার হাইলাইট → স্টেট-গ্লো সহ সেন্টার সিম্বল।
 * v11.4: মাইক-লেভেল রিঅ্যাক্টিভ পালস (কথা বললে অর্ব নিঃশ্বাস নেয়), স্পিকিং-স্টেট রিং
 * ব্রিদিং, হ্যাপটিক-ফ্রেন্ডলি ট্যাপ রিপল, অ্যান্টি-অ্যালিয়াসড পারফরম্যান্স টিউন।
 */
class PremiumOrbView(context: Context, private val reducedMotion: Boolean = false) : View(context) {

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        setShadowLayer(14f, 0f, 0f, 0x9922D3EE)
    }

    private val arcRect = RectF()

    @Volatile private var symbol: String = "✦"
    @Volatile private var active: Boolean = false
    // v11.4 — লাইভ মাইক লেভেল (0..1); ব্যবহারকারী কথা বললে অর্ব তার সাথে নাড়ে
    @Volatile private var micLevel: Float = 0f
    @Volatile private var speakingNow: Boolean = false
    private var running = false
    private var rippleStartMs: Long = 0L

    private val animTicker = object : Runnable {
        override fun run() {
            if (!running) return
            invalidate()
            postInvalidateOnAnimationDelayed(this, 16L)
        }
    }

    private fun postInvalidateOnAnimationDelayed(r: Runnable, ms: Long) {
        postDelayed(r, ms)
    }

    init {
        if (!reducedMotion) { running = true; post(animTicker) }
    }

    override fun onDetachedFromWindow() {
        running = false
        removeCallbacks(animTicker)
        super.onDetachedFromWindow()
    }

    /** স্টেট সিম্বল (✦ গ … ⚡ !) ও অ্যাক্টিভ গ্লো সেট করে। */
    fun setSymbol(s: String, isActive: Boolean = false) {
        symbol = s
        if (isActive != active) {
            active = isActive
            textPaint.setShadowLayer(if (isActive) 22f else 14f, 0f, 0f, if (isActive) 0xB322D3EE else 0x9922D3EE)
        }
        invalidate()
    }

    /** v11.4 — মাইক RMS (dB) থেকে 0..1 লেভেল; লিসেনিং অবস্থায় অর্ব তাতে সাড়া দেয়। */
    fun setMicLevel(level: Float) {
        micLevel = level.coerceIn(0f, 1f)
    }

    /** v11.4 — ওস্তাদ যখন নিজে কথা বলে (TTS), অর্বের রিং স্পিকার-মোডে দোলে। */
    fun setSpeaking(isSpeaking: Boolean) {
        speakingNow = isSpeaking
    }

    /** v11.4 — ট্যাপ রিপল (হ্যাপটিক ফিডব্যাকের ভিজ্যুয়াল অংশ)। */
    fun triggerRipple() {
        rippleStartMs = SystemClock.uptimeMillis()
        if (!running) { running = true; post(animTicker); postDelayed({ if (SystemClock.uptimeMillis() - rippleStartMs > 700) running = false }, 800) }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val maxR = width / 2f
        val orbR = maxR * 0.44f
        val now = SystemClock.uptimeMillis()
        val t = if (reducedMotion) 0f else (now % 6000L) / 6000f
        // v11.4 — মাইক লেভেল/স্পিকিং ব্রিদিং: শান্ত অবস্থায় হালকা, কথা বললে প্রাণবন্ত
        val react = (if (active) micLevel else 0f) * 0.10f + (if (speakingNow) 0.05f else 0f)
        val breathe = if (reducedMotion) 1f + react
            else 1f + 0.045f * kotlin.math.sin(t * 2f * Math.PI).toFloat() + react
        val glowBoost = if (active) 1.5f else 1f

        // 1) বাইরের সফট গ্লো ব্লুম
        glowPaint.shader = RadialGradient(
            cx, cy, maxR,
            intArrayOf(
                if (active) 0x5C22D3EE else 0x3D22D3EE,
                0x2B6366F1,
                0x00000000
            ),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, maxR, glowPaint)

        // 2) গ্লাস অর্ব বডি — লাইট টপ-লেফট থেকে ডিপ ইন্ডিগো এজ
        val br = orbR * breathe
        bodyPaint.shader = RadialGradient(
            cx - br * 0.35f, cy - br * 0.4f, br * 1.5f,
            intArrayOf(
                Color.parseColor("#A5B4FC"),
                Color.parseColor("#6366F1"),
                Color.parseColor("#4F46E5"),
                Color.parseColor("#0891B2")
            ),
            floatArrayOf(0f, 0.38f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, br, bodyPaint)

        // 3) রিম লাইট — প্রিমিয়াম এজ গ্লো
        rimPaint.strokeWidth = br * 0.075f
        rimPaint.shader = SweepGradient(
            cx, cy,
            intArrayOf(
                0x6622D3EE, 0x22FFFFFF, 0x336366F1,
                0x66FFFFFF, 0x3322D3EE, 0x6622D3EE
            ),
            null
        )
        canvas.drawCircle(cx, cy, br - rimPaint.strokeWidth / 2f, rimPaint)

        // 4) ঘূর্ণায়মান দ্বৈত আর্ক (রিং) — স্পিকিং হলে বেশি দোল, মাইক-লেভেলে গতি
        val ringR = orbR * 1.32f * breathe
        arcRect.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
        arcPaint.strokeWidth = maxR * 0.045f
        val speed = if (speakingNow) 1.6f else 1f
        val rot = if (reducedMotion) 0f else t * 360f * speed
        // আর্ক ১: সায়ান
        arcPaint.shader = null
        arcPaint.color = if (active) 0xFF22D3EE.toInt() else 0xB322D3EE.toInt()
        canvas.drawArc(arcRect, rot, 110f, false, arcPaint)
        // আর্ক ২: ভায়োলেট (উল্টো দিকে)
        arcPaint.color = 0xB36366F1.toInt()
        canvas.drawArc(arcRect, rot + 170f, 70f, false, arcPaint)
        // আর্ক ৩: সাদা হাইলাইট স্পার্ক
        arcPaint.color = 0x66FFFFFF.toInt()
        arcPaint.strokeWidth = maxR * 0.028f
        canvas.drawArc(arcRect, rot + 290f, 36f, false, arcPaint)

        // 4b) v11.4 — অ্যাক্টিভ লিসেনিং হলে বাইরের সূক্ষ্ম পালস রিং
        if (active && !reducedMotion) {
            val pulsePhase = (now % 1400L) / 1400f
            val pulseR = ringR + maxR * 0.16f * pulsePhase
            val pulseAlpha = (0x55 * (1f - pulsePhase)).toInt().coerceIn(0, 0x55)
            ripplePaint.strokeWidth = maxR * 0.018f
            ripplePaint.color = (pulseAlpha shl 24) or 0x22D3EE
            canvas.drawCircle(cx, cy, pulseR, ripplePaint)
        }

        // 4c) v11.4 — ট্যাপ রিপল
        if (rippleStartMs > 0L) {
            val rp = (now - rippleStartMs) / 650f
            if (rp in 0f..1f) {
                ripplePaint.strokeWidth = maxR * 0.03f * (1f - rp)
                ripplePaint.color = ((0x66 * (1f - rp)).toInt().coerceIn(0, 0x66) shl 24) or 0xFFFFFF
                canvas.drawCircle(cx, cy, orbR + (maxR - orbR) * rp, ripplePaint)
            } else rippleStartMs = 0L
        }

        // 5) স্পেকুলার গ্লাস হাইলাইট
        highlightPaint.color = 0x59FFFFFF
        canvas.drawCircle(cx - br * 0.38f, cy - br * 0.42f, br * 0.18f, highlightPaint)
        highlightPaint.color = 0x2EFFFFFF
        canvas.drawCircle(cx + br * 0.30f, cy + br * 0.36f, br * 0.10f, highlightPaint)

        // 6) সেন্টার স্টেট সিম্বল
        textPaint.color = Color.WHITE
        textPaint.textSize = br * 0.78f
        val yPos = cy - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(symbol, cx, yPos, textPaint)
    }
}
