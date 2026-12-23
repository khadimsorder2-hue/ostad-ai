package com.khademul.voiceagent.service

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

class FloatingStopPill(private val context: Context) {
    private var wm: WindowManager? = null
    private var pill: TextView? = null

    fun show(onStopClicked: () -> Unit) {
        if (!Settings.canDrawOverlays(context) || pill != null) return
        wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val params = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.END; x = 24; y = 140
        }
        pill = TextView(context).apply {
            text = "STOP ওস্তাদ"; setTextColor(Color.WHITE); textSize = 11f; setPadding(28, 16, 28, 16)
            background = GradientDrawable().apply { setColor(Color.parseColor("#E53935")); cornerRadius = 48f }
            setOnClickListener { onStopClicked() }
        }
        try { wm?.addView(pill, params) } catch (_: Exception) { pill = null }
    }

    fun hide() { try { pill?.let { wm?.removeView(it) } } catch (_: Exception) {}; pill = null }
}
