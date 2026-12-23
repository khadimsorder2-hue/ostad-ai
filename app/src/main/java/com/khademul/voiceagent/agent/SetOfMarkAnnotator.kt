package com.khademul.voiceagent.agent

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import com.khademul.voiceagent.model.UiNodeRef

/**
 * Ostad v10.0 Set-of-Mark (SoM) Visual Grounding Annotator.
 * Draws crisp, non-overlapping numbered badges matching `target_id` onto the
 * captured screenshot bitmap in memory before sending to multimodal Gemini Vision.
 * Dramatically improves GUI click & type accuracy on free-tier Flash models
 * with zero extra RAM allocations (mutates the already-downscaled RGB_565 bitmap).
 */
object SetOfMarkAnnotator {

    private const val MAX_MARKS = 40

    fun annotateInPlace(
        bitmap: Bitmap,
        refs: List<UiNodeRef>,
        screenWidth: Int,
        screenHeight: Int
    ): Int {
        if (refs.isEmpty() || screenWidth <= 0 || screenHeight <= 0 || !bitmap.isMutable) return 0

        val scaleX = bitmap.width.toFloat() / screenWidth.toFloat()
        val scaleY = bitmap.height.toFloat() / screenHeight.toFloat()

        // Prioritize interactive elements, sorted small-area-first (SoM best practice)
        val candidates = refs
            .filter { (it.isClickable || it.isEditable || it.isScrollable) && !it.isPassword }
            .filter { it.bounds.width() >= 12 && it.bounds.height() >= 12 }
            .sortedBy { it.bounds.width().toLong() * it.bounds.height().toLong() }
            .take(MAX_MARKS)

        if (candidates.isEmpty()) return 0

        val canvas = Canvas(bitmap)
        val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
            color = Color.parseColor("#CC22D3EE")
        }
        val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.parseColor("#E60F172A")
        }
        val badgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.2f
            color = Color.parseColor("#22D3EE")
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }

        val placedBadges = mutableListOf<RectF>()
        var drawn = 0
        for (node in candidates) {
            val left = (node.bounds.left * scaleX).coerceIn(0f, bitmap.width - 1f)
            val top = (node.bounds.top * scaleY).coerceIn(0f, bitmap.height - 1f)
            val right = (node.bounds.right * scaleX).coerceIn(left + 2f, bitmap.width.toFloat())
            val bottom = (node.bounds.bottom * scaleY).coerceIn(top + 2f, bitmap.height.toFloat())

            canvas.drawRect(left, top, right, bottom, boxPaint)

            val label = node.index.toString()
            val bw = (textPaint.measureText(label) + 8f).coerceAtLeast(16f)
            val bh = 15f
            val bx = left.coerceIn(0f, (bitmap.width - bw).coerceAtLeast(0f))
            val by = top.coerceIn(0f, (bitmap.height - bh).coerceAtLeast(0f))
            val badgeRect = RectF(bx, by, bx + bw, by + bh)

            if (placedBadges.none { RectF.intersects(it, badgeRect) }) {
                canvas.drawRoundRect(badgeRect, 4f, 4f, badgeBgPaint)
                canvas.drawRoundRect(badgeRect, 4f, 4f, badgeStrokePaint)
                val textY = badgeRect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2f
                canvas.drawText(label, badgeRect.centerX(), textY, textPaint)
                placedBadges.add(badgeRect)
                drawn++
            }
        }
        return drawn
    }
}
