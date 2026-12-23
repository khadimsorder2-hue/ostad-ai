package com.khademul.voiceagent.service

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.*
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import com.khademul.voiceagent.storage.SecurePrefs

/**
 * Ostad v10.0 Intelligent Touch Cursor (Item 24).
 * Screen-edge clamped pointer with voice-controlled directional movement & configurable step speed.
 */
class TouchCursor(private val service: AccessibilityService) {
    private val main = Handler(Looper.getMainLooper())
    private val dm = service.resources.displayMetrics
    private val d = dm.density
    private val size = (72 * d).toInt()
    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val params = WindowManager.LayoutParams(
        size, size, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    ).apply { gravity = Gravity.TOP or Gravity.START }

    @Volatile var currentX: Float = dm.widthPixels / 2f
        private set
    @Volatile var currentY: Float = dm.heightPixels / 2f
        private set
    @Volatile var stepSpeedPx: Float = 96f * d

    private val view = object : View(service) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: Canvas) {
            val m = width / 2f
            p.style = Paint.Style.FILL; p.color = Color.argb(90, 46, 230, 214)
            c.drawCircle(m, m, 18 * d, p)
            val arrow = Path().apply {
                moveTo(m, m); lineTo(m, m + 26 * d); lineTo(m + 7 * d, m + 20 * d)
                lineTo(m + 12 * d, m + 31 * d); lineTo(m + 17 * d, m + 29 * d)
                lineTo(m + 12 * d, m + 18 * d); lineTo(m + 21 * d, m + 18 * d); close()
            }
            p.color = Color.WHITE; c.drawPath(arrow, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * d; p.color = Color.BLACK; c.drawPath(arrow, p)
        }
    }
    private var added = false
    private val hide = Runnable { view.visibility = View.GONE }

    private fun clampX(x: Float): Float = x.coerceIn(8f * d, (dm.widthPixels - 8f * d).coerceAtLeast(16f))
    private fun clampY(y: Float): Float = y.coerceIn(8f * d, (dm.heightPixels - 8f * d).coerceAtLeast(16f))

    private fun place(x: Float, y: Float) {
        currentX = clampX(x)
        currentY = clampY(y)
        params.x = (currentX - size / 2).toInt()
        params.y = (currentY - size / 2).toInt()
        try {
            if (added) wm.updateViewLayout(view, params) else { wm.addView(view, params); added = true }
        } catch (_: Exception) {}
    }

    fun moveBy(dxSteps: Float, dySteps: Float) {
        val step = SecurePrefs(service).cursorStepSpeedPx.toFloat().coerceIn(24f, 200f)
        stepSpeedPx = step * d
        show(currentX + dxSteps * stepSpeedPx, currentY + dySteps * stepSpeedPx)
    }

    fun show(x1: Float, y1: Float, x2: Float = x1, y2: Float = y1) {
        main.post {
            main.removeCallbacks(hide)
            view.visibility = View.VISIBLE
            place(x1, y1)
            if (x1 != x2 || y1 != y2) {
                for (i in 1..10) {
                    main.postDelayed({ place(x1 + (x2 - x1) * i / 10, y1 + (y2 - y1) * i / 10) }, i * 26L)
                }
            }
            main.postDelayed(hide, 1200)
        }
    }

    fun remove() {
        main.removeCallbacksAndMessages(null)
        if (added) try { wm.removeView(view) } catch (_: Exception) {}
        added = false
    }
}
