package com.khademul.voiceagent.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.provider.Settings
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Ostad v10.0 Aurora Plasma Voice Orb — Redesigned from scratch on pure Android Canvas.
 * Features:
 *  - Multi-layered ambient aurora glow
 *  - Dual counter-rotating sweep-gradient orbital energy rings
 *  - Smooth harmonic waveform halo when LISTENING or SPEAKING
 *  - 3D glassmorphic core sphere with specular highlight crescent
 *  - Zero per-frame Shader/Paint/Rect allocations (ARM32 low-RAM safe)
 *  - Full 8-state palette + reduced-motion accessibility support
 */
class OstadVoiceOrbView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    enum class OrbState {
        IDLE, LISTENING, THINKING, SPEAKING, EXECUTING, WAITING, ERROR, OFFLINE
    }

    private var state: OrbState = OrbState.IDLE
    private var phase = 0f // 0..1 continuous cycle
    private var voiceLevel = 0.25f
    private var reducedMotion = false

    private val paintAmbient = Paint(Paint.ANTI_ALIAS_FLAG)
    private val paintCore = Paint(Paint.ANTI_ALIAS_FLAG)
    private val paintCoreRim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f
    }
    private val paintSpecular = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(115, 255, 255, 255)
    }
    private val paintOrbitOuter = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.2f
        strokeCap = Paint.Cap.ROUND
    }
    private val paintOrbitInner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f
        strokeCap = Paint.Cap.ROUND
    }
    private val paintWave = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.8f
        strokeJoin = Paint.Join.ROUND
    }

    private val wavePath = Path()
    private val orbitRectOuter = RectF()
    private val orbitRectInner = RectF()
    private val specularRect = RectF()
    private val matrixOuter = Matrix()
    private val matrixInner = Matrix()

    private var sweepOuter: SweepGradient? = null
    private var sweepInner: SweepGradient? = null

    private var cPrimary = Color.parseColor("#6366F1")
    private var cSecondary = Color.parseColor("#22D3EE")
    private var cAccent = Color.parseColor("#A855F7")
    private var shadersDirty = true

    private var animator: ValueAnimator? = null

    fun setReducedMotion(enabled: Boolean) {
        if (reducedMotion == enabled) return
        reducedMotion = enabled
        if (enabled) {
            stopAnimation()
            phase = 0.15f
            invalidate()
        } else if (isAttachedToWindow) {
            startAnimation()
        }
    }

    fun setVoiceAmplitude(level: Float) {
        voiceLevel = level.coerceIn(0.05f, 1.0f)
        if (reducedMotion) invalidate()
    }

    fun setState(newState: OrbState) {
        if (state == newState) return
        state = newState
        applyStatePalette()
        shadersDirty = true
        if (!reducedMotion && isAttachedToWindow) {
            startAnimation()
        }
        invalidate()
    }

    private fun applyStatePalette() {
        when (state) {
            OrbState.IDLE -> {
                cPrimary = Color.parseColor("#6366F1")
                cSecondary = Color.parseColor("#22D3EE")
                cAccent = Color.parseColor("#8B5CF6")
            }
            OrbState.LISTENING -> {
                cPrimary = Color.parseColor("#06B6D4")
                cSecondary = Color.parseColor("#38BDF8")
                cAccent = Color.parseColor("#2DD4BF")
            }
            OrbState.THINKING -> {
                cPrimary = Color.parseColor("#8B5CF6")
                cSecondary = Color.parseColor("#EC4899")
                cAccent = Color.parseColor("#6366F1")
            }
            OrbState.SPEAKING -> {
                cPrimary = Color.parseColor("#38BDF8")
                cSecondary = Color.parseColor("#A855F7")
                cAccent = Color.parseColor("#22D3EE")
            }
            OrbState.EXECUTING -> {
                cPrimary = Color.parseColor("#10B981")
                cSecondary = Color.parseColor("#22D3EE")
                cAccent = Color.parseColor("#34D399")
            }
            OrbState.WAITING -> {
                cPrimary = Color.parseColor("#F59E0B")
                cSecondary = Color.parseColor("#FBBF24")
                cAccent = Color.parseColor("#FB923C")
            }
            OrbState.ERROR -> {
                cPrimary = Color.parseColor("#F43F5E")
                cSecondary = Color.parseColor("#FB7185")
                cAccent = Color.parseColor("#E11D48")
            }
            OrbState.OFFLINE -> {
                cPrimary = Color.parseColor("#475569")
                cSecondary = Color.parseColor("#64748B")
                cAccent = Color.parseColor("#94A3B8")
            }
        }
    }

    private fun isSystemReducedMotion(): Boolean {
        return try {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        } catch (_: Exception) {
            false
        }
    }

    private fun startAnimation() {
        stopAnimation()
        if (reducedMotion || isSystemReducedMotion()) return
        val cycleMs = when (state) {
            OrbState.LISTENING -> 2400L
            OrbState.THINKING, OrbState.EXECUTING -> 2000L
            OrbState.SPEAKING -> 2600L
            OrbState.ERROR -> 1800L
            else -> 4800L
        }
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = cycleMs
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                phase = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    private fun stopAnimation() {
        animator?.cancel()
        animator = null
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyStatePalette()
        shadersDirty = true
        if (!reducedMotion && !isSystemReducedMotion()) startAnimation()
    }

    override fun onDetachedFromWindow() {
        stopAnimation()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        shadersDirty = true
    }

    private fun rebuildShaders(cx: Float, cy: Float, maxR: Float) {
        val coreR = maxR * 0.56f
        paintAmbient.shader = RadialGradient(
            cx, cy, maxR,
            intArrayOf(
                withAlpha(cSecondary, 115),
                withAlpha(cPrimary, 55),
                Color.TRANSPARENT
            ),
            floatArrayOf(0.28f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )

        paintCore.shader = RadialGradient(
            cx - coreR * 0.28f,
            cy - coreR * 0.30f,
            coreR * 1.35f,
            intArrayOf(
                Color.WHITE,
                cSecondary,
                cPrimary,
                blendDark(cPrimary, 0.42f)
            ),
            floatArrayOf(0f, 0.28f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )

        paintCoreRim.color = withAlpha(cSecondary, 210)
        paintWave.color = withAlpha(cSecondary, 190)

        sweepOuter = SweepGradient(
            cx, cy,
            intArrayOf(
                Color.TRANSPARENT,
                withAlpha(cSecondary, 230),
                withAlpha(cAccent, 180),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.32f, 0.62f, 1f)
        )
        paintOrbitOuter.shader = sweepOuter

        sweepInner = SweepGradient(
            cx, cy,
            intArrayOf(
                Color.TRANSPARENT,
                withAlpha(cPrimary, 210),
                withAlpha(Color.WHITE, 160),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.40f, 0.70f, 1f)
        )
        paintOrbitInner.shader = sweepInner

        val rOuter = maxR * 0.80f
        val rInner = maxR * 0.68f
        orbitRectOuter.set(cx - rOuter, cy - rOuter, cx + rOuter, cy + rOuter)
        orbitRectInner.set(cx - rInner, cy - rInner, cx + rInner, cy + rInner)
        specularRect.set(
            cx - coreR * 0.54f,
            cy - coreR * 0.68f,
            cx + coreR * 0.24f,
            cy - coreR * 0.22f
        )
        shadersDirty = false
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width * 0.5f
        val cy = height * 0.5f
        val maxR = min(width, height) * 0.48f
        if (maxR <= 4f) return

        if (shadersDirty) rebuildShaders(cx, cy, maxR)

        val breath = (sin(phase * 2.0 * PI) * 0.5 + 0.5).toFloat()
        val energy = when (state) {
            OrbState.LISTENING -> 0.55f + voiceLevel * 0.45f
            OrbState.SPEAKING -> 0.45f + breath * 0.45f
            OrbState.THINKING, OrbState.EXECUTING -> 0.6f
            OrbState.OFFLINE -> 0.15f
            else -> 0.25f + breath * 0.18f
        }

        // 1. Ambient aurora nebula glow
        canvas.save()
        val glowScale = 0.94f + breath * 0.08f * energy
        canvas.scale(glowScale, glowScale, cx, cy)
        canvas.drawCircle(cx, cy, maxR, paintAmbient)
        canvas.restore()

        // 2. Dual counter-rotating sweep orbital rings
        val degOuter = phase * 360f
        val degInner = -phase * 360f * 1.5f
        sweepOuter?.let {
            matrixOuter.setRotate(degOuter, cx, cy)
            it.setLocalMatrix(matrixOuter)
        }
        sweepInner?.let {
            matrixInner.setRotate(degInner, cx, cy)
            it.setLocalMatrix(matrixInner)
        }
        canvas.drawArc(orbitRectOuter, degOuter, 260f, false, paintOrbitOuter)
        canvas.drawArc(orbitRectInner, degInner + 45f, 220f, false, paintOrbitInner)

        // 3. Harmonic audio-reactive waveform ring when LISTENING or SPEAKING
        if (state == OrbState.LISTENING || state == OrbState.SPEAKING) {
            drawHarmonicWave(canvas, cx, cy, maxR * 0.74f, energy)
        }

        // 4. 3D glassmorphic core sphere
        val coreR = maxR * (0.52f + breath * 0.045f * energy)
        canvas.drawCircle(cx, cy, coreR, paintCore)
        canvas.drawCircle(cx, cy, coreR, paintCoreRim)

        // 5. Specular glass highlight crescent
        canvas.save()
        canvas.rotate(-22f, cx, cy)
        canvas.drawOval(specularRect, paintSpecular)
        canvas.restore()
    }

    private fun drawHarmonicWave(canvas: Canvas, cx: Float, cy: Float, baseR: Float, energy: Float) {
        wavePath.reset()
        val segments = 56
        val amp = baseR * 0.075f * energy
        val t = phase * 2.0 * PI
        for (i in 0..segments) {
            val theta = (i.toDouble() / segments) * 2.0 * PI
            val mod = sin(theta * 5.0 + t * 2.0) * 0.6 + cos(theta * 3.0 - t * 3.0) * 0.4
            val r = baseR + (mod * amp).toFloat()
            val x = cx + (cos(theta) * r).toFloat()
            val y = cy + (sin(theta) * r).toFloat()
            if (i == 0) wavePath.moveTo(x, y) else wavePath.lineTo(x, y)
        }
        wavePath.close()
        canvas.drawPath(wavePath, paintWave)
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        return Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun blendDark(color: Int, factor: Float): Int {
        return Color.rgb(
            (Color.red(color) * factor).toInt().coerceIn(0, 255),
            (Color.green(color) * factor).toInt().coerceIn(0, 255),
            (Color.blue(color) * factor).toInt().coerceIn(0, 255)
        )
    }
}
