package com.khademul.voiceagent.service

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.khademul.voiceagent.storage.SecurePrefs

/**
 * Ostad v10.0 Visual Agent Target Highlight Overlay (inspired by DroidRun Portal).
 * Briefly flashes a non-touchable bioluminescent cyan bounding box or tap ripple
 * over the exact UI element the autonomous agent is clicking or typing into,
 * giving the user real-time visual transparency without intercepting touch input.
 */
object UiTargetHighlightOverlay {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeView: View? = null
    private var activeWm: WindowManager? = null
    private var dismissRunnable: Runnable? = null

    fun flashPoint(context: Context, x: Float, y: Float, label: String = "Tap") {
        val d = context.resources.displayMetrics.density
        val r = (28 * d).toInt()
        flashBounds(context, Rect((x - r).toInt(), (y - r).toInt(), (x + r).toInt(), (y + r).toInt()), label, isCircle = true)
    }

    fun flashBounds(context: Context, bounds: Rect, label: String = "Agent", isCircle: Boolean = false) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) return
        if (SecurePrefs(context).reducedMotionEnabled) return

        mainHandler.post {
            clearInternal()
            val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return@post
            val d = context.resources.displayMetrics.density
            val pad = (6 * d).toInt()
            val w = (bounds.width() + pad * 2).coerceAtLeast((56 * d).toInt())
            val h = (bounds.height() + pad * 2 + (20 * d).toInt()).coerceAtLeast((56 * d).toInt())

            val overlay = object : View(context) {
                private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = 3f * d
                    color = Color.parseColor("#22D3EE")
                }
                private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = Color.parseColor("#3322D3EE")
                }
                private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.FILL
                    color = Color.parseColor("#E6060B18")
                }
                private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#22D3EE")
                    textSize = 10.5f * d
                    isFakeBoldText = true
                }
                private val rectF = RectF()

                override fun onDraw(canvas: Canvas) {
                    val boxTop = 18f * d
                    rectF.set(pad.toFloat(), boxTop, (width - pad).toFloat(), (height - pad).toFloat())
                    if (isCircle) {
                        val cx = rectF.centerX()
                        val cy = rectF.centerY()
                        val rad = minOf(rectF.width(), rectF.height()) * 0.45f
                        canvas.drawCircle(cx, cy, rad, fillPaint)
                        canvas.drawCircle(cx, cy, rad, strokePaint)
                    } else {
                        val cr = 12f * d
                        canvas.drawRoundRect(rectF, cr, cr, fillPaint)
                        canvas.drawRoundRect(rectF, cr, cr, strokePaint)
                    }
                    val badge = "✦ ${label.take(18)}"
                    val tw = textPaint.measureText(badge)
                    val bgRect = RectF(pad.toFloat(), 0f, pad + tw + 12f * d, 16f * d)
                    canvas.drawRoundRect(bgRect, 8f * d, 8f * d, labelBgPaint)
                    canvas.drawText(badge, pad + 6f * d, 12f * d, textPaint)
                }
            }

            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

            val params = WindowManager.LayoutParams(
                w, h, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = (bounds.left - pad).coerceAtLeast(0)
                y = (bounds.top - (18 * d).toInt()).coerceAtLeast(0)
            }

            try {
                wm.addView(overlay, params)
                activeView = overlay
                activeWm = wm
                dismissRunnable = Runnable { clearInternal() }
                mainHandler.postDelayed(dismissRunnable!!, 900L)
            } catch (_: Exception) {}
        }
    }

    fun clear() {
        mainHandler.post { clearInternal() }
    }

    private fun clearInternal() {
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        activeView?.let { v ->
            try { activeWm?.removeViewImmediate(v) } catch (_: Exception) {}
        }
        activeView = null
        activeWm = null
    }
}
