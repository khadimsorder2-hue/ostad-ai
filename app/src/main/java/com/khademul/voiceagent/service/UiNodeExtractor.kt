package com.khademul.voiceagent.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.khademul.voiceagent.model.UiNodeRef

object UiNodeExtractor {
    private const val MAX_NODES = 160
    private const val MAX_DEPTH = 16

    fun extract(root: AccessibilityNodeInfo?): Pair<String, List<UiNodeRef>> {
        if (root == null) return "EMPTY_SCREEN" to emptyList()
        val refs = mutableListOf<UiNodeRef>(); traverse(root, 0, refs)
        if (refs.isEmpty()) return "NO_ELEMENTS" to emptyList()
        val sb = StringBuilder()
        var hasProgress = false
        var hasDialog = false
        for (r in refs) {
            val f = buildString { if (r.isClickable) append('C'); if (r.isEditable) append('E'); if (r.isScrollable) append('S') }
            sb.append('[').append(r.index).append("] ").append(r.className.substringAfterLast('.')).append(" \"").append(r.displayLabel().replace("\n", " ")).append("\"")
            if (f.isNotEmpty()) sb.append(" [").append(f).append(']')
            sb.append('\n')
        }
        return sb.toString().trim() to refs
    }

    private fun traverse(n: AccessibilityNodeInfo?, d: Int, out: MutableList<UiNodeRef>) {
        if (n == null || d > MAX_DEPTH || out.size >= MAX_NODES) return
        if (n.isVisibleToUser) {
            val t = n.text?.toString()?.trim().orEmpty(); val desc = n.contentDescription?.toString()?.trim().orEmpty(); val pw = n.isPassword
            if (n.isClickable || n.isEditable || n.isScrollable || t.isNotEmpty() || desc.isNotEmpty()) {
                val rect = Rect(); n.getBoundsInScreen(rect)
                if (rect.width() > 0 && rect.height() > 0) out.add(UiNodeRef(out.size, n.className?.toString().orEmpty(), if (pw) "" else t, if (pw) "" else desc, n.viewIdResourceName.orEmpty(), rect, n.isClickable, n.isEditable, n.isScrollable, pw))
            }
        }
        for (i in 0 until n.childCount) { if (out.size >= MAX_NODES) break; n.getChild(i)?.let { traverse(it, d + 1, out) } }
    }

    fun findLiveNode(root: AccessibilityNodeInfo?, target: UiNodeRef): AccessibilityNodeInfo? {
        if (root == null) return null
        val rect = Rect(); root.getBoundsInScreen(rect)
        if (rect == target.bounds && root.className?.toString().orEmpty() == target.className) return root
        for (i in 0 until root.childCount) findLiveNode(root.getChild(i), target)?.let { return it }
        return null
    }
}
