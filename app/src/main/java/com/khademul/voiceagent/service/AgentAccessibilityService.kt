package com.khademul.voiceagent.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ContentValues
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.khademul.voiceagent.agent.SetOfMarkAnnotator
import com.khademul.voiceagent.model.UiNodeRef
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/**
 * Ostad v10.0 Accessibility Automation Service (Phase 3, Items 21-29).
 * Fixes coroutine cancellation safety, blocks typing into password fields,
 * and adds doubleClickNode, drag, and foreground app context tracking.
 */
class AgentAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile var instance: AgentAccessibilityService? = null
            private set
        @Volatile var lastForegroundPackage: String = ""
            private set
        fun isConnected(): Boolean = instance != null
    }

    private var cursor: TouchCursor? = null
    override fun onServiceConnected() { super.onServiceConnected(); instance = this; cursor = TouchCursor(this) }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()
        if (!pkg.isNullOrBlank()) lastForegroundPackage = pkg
    }

    override fun onInterrupt() { AgentOrchestrator.stop() }
    override fun onDestroy() { super.onDestroy(); cursor?.remove(); cursor = null; instance = null }

    fun getCurrentPackageName(): String = rootInActiveWindow?.packageName?.toString()?.takeIf { it.isNotBlank() } ?: lastForegroundPackage
    fun readCompactScreen(): Pair<String, List<UiNodeRef>> = UiNodeExtractor.extract(rootInActiveWindow)
    fun getTouchCursor(): TouchCursor? = cursor

    suspend fun captureCompactScreenshotBase64(refs: List<UiNodeRef> = emptyList()): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { cont ->
            try {
                takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        var hw: Bitmap? = null; var soft: Bitmap? = null; var scaled: Bitmap? = null
                        try {
                            hw = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                            screenshot.hardwareBuffer.close()
                            if (hw == null) { if (cont.isActive) cont.resume(null); return }
                            soft = hw.copy(Bitmap.Config.RGB_565, true)
                            val target = if (soft.width > 540) {
                                scaled = Bitmap.createScaledBitmap(soft, 540, (soft.height * (540f / soft.width)).toInt().coerceAtLeast(1), true)
                                if (scaled.isMutable) scaled else scaled.copy(Bitmap.Config.RGB_565, true).also { scaled?.recycle(); scaled = it }
                            } else soft
                            if (refs.isNotEmpty()) {
                                val dm = resources.displayMetrics
                                SetOfMarkAnnotator.annotateInPlace(target, refs, dm.widthPixels, dm.heightPixels)
                            }
                            val out = ByteArrayOutputStream()
                            target.compress(Bitmap.CompressFormat.JPEG, 55, out)
                            if (cont.isActive) cont.resume(Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                        } catch (_: Exception) {
                            if (cont.isActive) cont.resume(null)
                        } finally {
                            val scaledFinal = scaled
                            if (scaledFinal != null && scaledFinal !== soft) scaledFinal.recycle()
                            soft?.recycle(); hw?.recycle()
                        }
                    }
                    override fun onFailure(errorCode: Int) { if (cont.isActive) cont.resume(null) }
                })
            } catch (_: Exception) { if (cont.isActive) cont.resume(null) }
        }
    }

    suspend fun saveScreenshotToGallery(): String {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return "Requires Android 11+."
        return suspendCancellableCoroutine { cont ->
            try {
                takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        var hw: Bitmap? = null; var soft: Bitmap? = null
                        try {
                            hw = Bitmap.wrapHardwareBuffer(screenshot.hardwareBuffer, screenshot.colorSpace)
                            screenshot.hardwareBuffer.close()
                            if (hw == null) { if (cont.isActive) cont.resume("Screenshot failed."); return }
                            soft = hw.copy(Bitmap.Config.ARGB_8888, false)
                            val name = "Ostad_${System.currentTimeMillis()}.png"
                            val cv = ContentValues().apply {
                                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Ostad")
                            }
                            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv)
                            if (uri != null) {
                                contentResolver.openOutputStream(uri)?.use { soft.compress(Bitmap.CompressFormat.PNG, 95, it) }
                                if (cont.isActive) cont.resume("Saved: Pictures/Ostad/$name")
                            } else if (cont.isActive) cont.resume("MediaStore error.")
                        } catch (e: Exception) {
                            if (cont.isActive) cont.resume("Error: ${e.message}")
                        } finally {
                            soft?.recycle(); hw?.recycle()
                        }
                    }
                    override fun onFailure(errorCode: Int) { if (cont.isActive) cont.resume("Failed ($errorCode).") }
                })
            } catch (e: Exception) { if (cont.isActive) cont.resume("Error: ${e.message}") }
        }
    }

    fun clickNode(target: UiNodeRef): Boolean {
        val r = android.graphics.Rect(target.bounds); if (!r.isEmpty) UiTargetHighlightOverlay.flashBounds(this, r, target.displayLabel().take(14))
        var cur: AccessibilityNodeInfo? = UiNodeExtractor.findLiveNode(rootInActiveWindow, target)
        while (cur != null) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                cursor?.show(target.bounds.exactCenterX(), target.bounds.exactCenterY())
                return true
            }
            cur = cur.parent
        }
        return tapCoordinates(target.bounds.centerX().toFloat(), target.bounds.centerY().toFloat())
    }

    fun doubleClickNode(target: UiNodeRef): Boolean {
        val cx = target.bounds.centerX().toFloat()
        val cy = target.bounds.centerY().toFloat()
        return tapCoordinates(cx, cy, 45) && tapCoordinates(cx, cy, 45)
    }

    fun tapNormalized(nx: Int, ny: Int, longPress: Boolean = false): Boolean {
        if (nx !in 0..1000 || ny !in 0..1000) return false
        val dm = resources.displayMetrics
        return tapCoordinates((nx / 1000f) * dm.widthPixels, (ny / 1000f) * dm.heightPixels, if (longPress) 600 else 60)
    }

    fun longPressNode(target: UiNodeRef): Boolean = tapCoordinates(target.bounds.centerX().toFloat(), target.bounds.centerY().toFloat(), 600)

    /** v10.0 Security Fix: strictly refuses typing into password/sensitive fields. */
    fun typeText(target: UiNodeRef, text: String): Boolean {
        if (target.isPassword) return false
        val node = UiNodeExtractor.findLiveNode(rootInActiveWindow, target) ?: return false
        if (node.isPassword) return false
        node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        return node.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        )
    }

    fun typeIntoFocused(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val f = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findFirstEditable(root, 0) ?: return false
        if (f.isPassword) return false
        return f.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        )
    }

    fun pressEnterOrSearch(): Boolean {
        val f = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && f != null && f.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) return true
        val dm = resources.displayMetrics
        return tapCoordinates(dm.widthPixels * 0.90f, dm.heightPixels * 0.92f, 60)
    }

    fun scroll(forward: Boolean): Boolean {
        findFirstScrollable(rootInActiveWindow, 0)?.let {
            if (it.performAction(if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) return true
        }
        val dm = resources.displayMetrics
        return swipe(dm.widthPixels / 2f, if (forward) dm.heightPixels * 0.72f else dm.heightPixels * 0.30f, dm.widthPixels / 2f, if (forward) dm.heightPixels * 0.28f else dm.heightPixels * 0.75f)
    }

    fun global(action: Int): Boolean = performGlobalAction(action)

    fun swipeSide(left: Boolean): Boolean {
        val dm = resources.displayMetrics
        val y = dm.heightPixels / 2f
        val a = dm.widthPixels * 0.85f; val b = dm.widthPixels * 0.15f
        return swipe(if (left) a else b, y, if (left) b else a, y)
    }

    fun drag(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 380): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        cursor?.show(x1, y1, x2, y2)
        return dispatchGesture(
            GestureDescription.Builder().addStroke(
                GestureDescription.StrokeDescription(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, 0, durationMs)
            ).build(), null, null
        )
    }

    fun pressBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun pressHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    private fun findFirstScrollable(n: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (n == null || depth > 18) return null
        if (n.isScrollable) return n
        for (i in 0 until n.childCount) findFirstScrollable(n.getChild(i), depth + 1)?.let { return it }
        return null
    }

    private fun findFirstEditable(n: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (n == null || depth > 18) return null
        if (n.isEditable && !n.isPassword) return n
        for (i in 0 until n.childCount) findFirstEditable(n.getChild(i), depth + 1)?.let { return it }
        return null
    }

    private fun tapCoordinates(x: Float, y: Float, durationMs: Long = 60): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        cursor?.show(x, y)
        return dispatchGesture(
            GestureDescription.Builder().addStroke(
                GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, 0, durationMs)
            ).build(), null, null
        )
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float): Boolean = drag(x1, y1, x2, y2, 260)

    fun moveCursor(dxSteps: Float, dySteps: Float): String {
        val c = cursor ?: return "Cursor unavailable."
        c.moveBy(dxSteps, dySteps)
        return "কার্সর সরানো হয়েছে (${c.currentX.toInt()}, ${c.currentY.toInt()})"
    }

    fun clickAtCursor(): Boolean {
        val c = cursor ?: return false
        return tapCoordinates(c.currentX, c.currentY)
    }

    fun doubleClickAtCursor(): Boolean {
        val c = cursor ?: return false
        val ok1 = tapCoordinates(c.currentX, c.currentY)
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ tapCoordinates(c.currentX, c.currentY) }, 110L)
        return ok1
    }

    fun longPressAtCursor(): Boolean {
        val c = cursor ?: return false
        return tapCoordinates(c.currentX, c.currentY, 600L)
    }

    // --- Ostad v10.0 Full Android Control Primitives ---

    fun openQuickSettings(): Boolean = performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)

    fun openPowerDialog(): Boolean = performGlobalAction(GLOBAL_ACTION_POWER_DIALOG)

    fun dismissNotificationShade(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        } else {
            performGlobalAction(GLOBAL_ACTION_BACK)
        }
    }

    fun toggleSplitScreen(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            performGlobalAction(GLOBAL_ACTION_TOGGLE_SPLIT_SCREEN)
        } else false
    }

    fun dragNormalized(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 380L): Boolean {
        val dm = resources.displayMetrics
        val fx1 = (x1.coerceIn(0, 1000) / 1000f) * dm.widthPixels
        val fy1 = (y1.coerceIn(0, 1000) / 1000f) * dm.heightPixels
        val fx2 = (x2.coerceIn(0, 1000) / 1000f) * dm.widthPixels
        val fy2 = (y2.coerceIn(0, 1000) / 1000f) * dm.heightPixels
        return drag(fx1, fy1, fx2, fy2, durationMs)
    }

    fun pinchZoom(zoomIn: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return false
        val dm = resources.displayMetrics
        val cx = dm.widthPixels * 0.5f
        val cy = dm.heightPixels * 0.5f
        val inner = dm.widthPixels * 0.08f
        val outer = dm.widthPixels * 0.30f
        val startOffset = if (zoomIn) inner else outer
        val endOffset = if (zoomIn) outer else inner

        val p1 = Path().apply { moveTo(cx - startOffset, cy); lineTo(cx - endOffset, cy) }
        val p2 = Path().apply { moveTo(cx + startOffset, cy); lineTo(cx + endOffset, cy) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p1, 0L, 340L))
            .addStroke(GestureDescription.StrokeDescription(p2, 0L, 340L))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    /**
     * Semantic cross-window node clicker: searches all interactive windows (including
     * system dialogs and permission prompts) for matching text or contentDescription.
     */
    fun clickByText(query: String): Boolean {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return false
        val roots = mutableListOf<AccessibilityNodeInfo>()
        try {
            windows?.forEach { w -> w.root?.let { roots.add(it) } }
        } catch (_: Exception) {}
        rootInActiveWindow?.let { if (roots.none { r -> r == it }) roots.add(0, it) }

        for (root in roots) {
            val match = findNodeByText(root, needle, 0) ?: continue
            var clickable: AccessibilityNodeInfo? = match
            var hops = 0
            while (clickable != null && !clickable.isClickable && hops < 4) {
                clickable = clickable.parent
                hops++
            }
            val bounds = Rect()
            (clickable ?: match).getBoundsInScreen(bounds)
            if (!bounds.isEmpty) {
                UiTargetHighlightOverlay.flashBounds(this, bounds, query.take(24))
            }
            if (clickable != null && clickable.isClickable && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
            if (!bounds.isEmpty) {
                return tapCoordinates(bounds.centerX().toFloat(), bounds.centerY().toFloat())
            }
        }
        return false
    }

    fun scrollToText(query: String, maxScrolls: Int = 4): String {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return "ERR: query required"
        for (attempt in 0..maxScrolls) {
            val root = rootInActiveWindow
            if (root != null) {
                val match = findNodeByText(root, needle, 0)
                if (match != null) {
                    val b = Rect()
                    match.getBoundsInScreen(b)
                    if (!b.isEmpty) UiTargetHighlightOverlay.flashBounds(this, b, query.take(24))
                    val label = match.text?.toString()?.ifBlank { null } ?: match.contentDescription?.toString().orEmpty()
                    return "Found '$label' after $attempt scroll(s) at (${b.centerX()},${b.centerY()})"
                }
            }
            if (attempt < maxScrolls) {
                if (!scroll(true)) break
                try { Thread.sleep(550L) } catch (_: InterruptedException) { break }
            }
        }
        return "Not found '$query' after $maxScrolls scrolls"
    }

    private fun findNodeByText(node: AccessibilityNodeInfo?, needle: String, depth: Int): AccessibilityNodeInfo? {
        if (node == null || depth > 20) return null
        val t = node.text?.toString()?.lowercase().orEmpty()
        val d = node.contentDescription?.toString()?.lowercase().orEmpty()
        if (t.contains(needle) || d.contains(needle)) return node
        for (i in 0 until node.childCount) {
            findNodeByText(node.getChild(i), needle, depth + 1)?.let { return it }
        }
        return null
    }
}
