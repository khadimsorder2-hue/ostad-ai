package com.khademul.voiceagent.service

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.khademul.voiceagent.MainActivity
import java.util.regex.Pattern

/**
 * Ultra-low-RAM Floating Mic Orb with Smart Context Chips strip on tap.
 */
class FloatingOstadBubble(private val context: Context) {
    private var wm: WindowManager? = null
    private var root: LinearLayout? = null
    private var chipsRow: LinearLayout? = null

    fun show() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) return
        if (root != null) return
        wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val orb = TextView(context).apply {
            text = "✦"
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#6C63FF"))
                setStroke(3, Color.parseColor("#2EE6D6"))
            }
        }
        val size = (54 * context.resources.displayMetrics.density).toInt()
        container.addView(orb, LinearLayout.LayoutParams(size, size))

        val chips = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
            setPadding(10, 6, 10, 6)
            background = GradientDrawable().apply {
                cornerRadius = 40f
                setColor(Color.parseColor("#E6141A29"))
                setStroke(2, Color.parseColor("#2A3550"))
            }
        }
        chips.addView(makeChip("🎙 Speak") {
            chips.visibility = View.GONE
            val i = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra("AUTO_START_VOICE", true)
            }
            context.startActivity(i)
        })
        chips.addView(makeChip("🌐 অনুবাদ") {
            chips.visibility = View.GONE
            AgentOrchestrator.start(context, "এই স্ক্রিনের লেখা বাংলায় অনুবাদ করে পড়ে শোনাও")
        })
        chips.addView(makeChip("⚡ Smart") {
            chips.visibility = View.GONE
            runSmartScreenChip()
        })
        container.addView(chips)
        chipsRow = chips

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24; y = 320
        }

        var initX = 0; var initY = 0; var tx = 0f; var ty = 0f; var moved = false
        orb.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x; initY = params.y; tx = ev.rawX; ty = ev.rawY; moved = false; true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (ev.rawX - tx).toInt(); val dy = (ev.rawY - ty).toInt()
                    if (dx * dx + dy * dy > 36) moved = true
                    params.x = initX + dx; params.y = initY + dy
                    try { wm?.updateViewLayout(container, params) } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        chips.visibility = if (chips.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                        try { wm?.updateViewLayout(container, params) } catch (_: Exception) {}
                    }
                    true
                }
                else -> false
            }
        }
        try { wm?.addView(container, params); root = container } catch (_: Exception) {}
    }

    private fun makeChip(label: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            textSize = 11f
            setTextColor(Color.parseColor("#E6EAF2"))
            setPadding(18, 10, 18, 10)
            setOnClickListener { onClick() }
        }
    }

    private fun runSmartScreenChip() {
        val text = AgentAccessibilityService.instance?.let { UiNodeExtractor.extract(it.rootInActiveWindow).first }.orEmpty()
        val m = Pattern.compile("(\\+?8801\\d{9}|01\\d{9})").matcher(text)
        if (m.find()) {
            val phone = m.group(1)
            Toast.makeText(context, "নম্বর পাওয়া গেছে: $phone", Toast.LENGTH_SHORT).show()
            try {
                context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {}
        } else {
            AgentOrchestrator.start(context, "বর্তমান স্ক্রিনে কী আছে সংক্ষেপে বাংলায় বলো")
        }
    }

    fun hide() {
        try { root?.let { wm?.removeView(it) } } catch (_: Exception) {}
        root = null
        chipsRow = null
    }
}
