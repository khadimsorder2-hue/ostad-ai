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
 * প্রিমিয়াম হ্যান্ডস-ফ্রি ফ্লোটিং অর্ব — মাল্টি-লেয়ার গ্লাস ডিজাইন:
 * বাইরের গ্লো ব্লুম → স্টপ-সমৃদ্ধ গ্লাস বডি → রিম লাইট → ঘূর্ণায়মান দ্বৈত আর্ক
 * → স্পেকুলার হাইলাইট → স্টেট-গ্লো সহ সেন্টার সিম্বল। ব্রিদিং পালস ও স্মুথ ৬০fps অ্যানিমেশন।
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
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
        setShadowLayer(14f, 0f, 0f, 0x9922D3EE.toInt())
    }

    private val arcRect = RectF()

    @Volatile private var symbol: String = "✦"
    @Volatile private var active: Boolean = false
    private var running = false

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
            textPaint.setShadowLayer(if (isActive) 22f else 14f, 0f, 0f, if (isActive) 0xB322D3EE.toInt() else 0x9922D3EE.toInt())
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val maxR = width / 2f
        val orbR = maxR * 0.44f
        val t = if (reducedMotion) 0f else (SystemClock.uptimeMillis() % 6000L) / 6000f
        val breathe = if (reducedMotion) 1f else 1f + 0.045f * kotlin.math.sin(t * 2f * Math.PI).toFloat()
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

        // 4) ঘূর্ণায়মান দ্বৈত আর্ক (রিং)
        val ringR = orbR * 1.32f * breathe
        arcRect.set(cx - ringR, cy - ringR, cx + ringR, cy + ringR)
        arcPaint.strokeWidth = maxR * 0.045f
        val rot = if (reducedMotion) 0f else t * 360f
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
