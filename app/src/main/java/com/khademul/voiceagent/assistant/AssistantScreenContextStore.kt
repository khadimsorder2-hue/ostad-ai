package com.khademul.voiceagent.assistant

import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.graphics.Bitmap
import android.util.Base64
import java.io.ByteArrayOutputStream

/**
 * Ostad v10.0 OS-Level Assistant Screen Context Store.
 * Bridges AssistStructure (view hierarchy), AssistContent (web URI / JSON-LD),
 * and onHandleScreenshot (OS-level Bitmap) delivered to Android's Default Digital
 * Assistant into AgentOrchestrator so Hands-Free and Assistant triggers immediately
 * see the live screen and execute step-by-step plans.
 */
object AssistantScreenContextStore {

    private const val CONTEXT_TTL_MS = 35_000L

    data class AssistSnapshot(
        val packageName: String,
        val screenSummary: String,
        val webUri: String,
        val structuredData: String,
        val screenshotBase64: String?,
        val capturedAtMs: Long
    ) {
        fun isFresh(nowMs: Long = System.currentTimeMillis()): Boolean =
            (nowMs - capturedAtMs) <= CONTEXT_TTL_MS
    }

    @Volatile
    private var latestSnapshot: AssistSnapshot? = null

    fun recordAssistData(structure: AssistStructure?, content: AssistContent?) {
        val pkg = structure?.activityComponent?.packageName.orEmpty()
        val summary = extractStructureText(structure)
        val uri = content?.webUri?.toString().orEmpty()
        val jsonLd = content?.structuredData.orEmpty().take(600)
        val prev = latestSnapshot
        val existingShot = if (prev != null && prev.isFresh()) prev.screenshotBase64 else null
        latestSnapshot = AssistSnapshot(
            packageName = pkg,
            screenSummary = summary,
            webUri = uri,
            structuredData = jsonLd,
            screenshotBase64 = existingShot,
            capturedAtMs = System.currentTimeMillis()
        )
    }

    fun recordScreenshot(bitmap: Bitmap?) {
        if (bitmap == null || bitmap.isRecycled) return
        val b64 = encodeCompactJpeg(bitmap) ?: return
        val prev = latestSnapshot
        latestSnapshot = if (prev != null && prev.isFresh()) {
            prev.copy(screenshotBase64 = b64, capturedAtMs = System.currentTimeMillis())
        } else {
            AssistSnapshot(
                packageName = "",
                screenSummary = "",
                webUri = "",
                structuredData = "",
                screenshotBase64 = b64,
                capturedAtMs = System.currentTimeMillis()
            )
        }
    }

    fun peekFreshSnapshot(nowMs: Long = System.currentTimeMillis()): AssistSnapshot? {
        val snap = latestSnapshot ?: return null
        return if (snap.isFresh(nowMs)) snap else null
    }

    fun clear() {
        latestSnapshot = null
    }

    fun formatAssistContext(
        packageName: String,
        screenSummary: String,
        webUri: String,
        structuredData: String
    ): String = buildString {
        if (packageName.isNotBlank()) append("ASSIST_APP: ").append(packageName).append('\n')
        if (webUri.isNotBlank()) append("ASSIST_URL: ").append(webUri.take(300)).append('\n')
        if (structuredData.isNotBlank()) append("ASSIST_METADATA: ").append(structuredData.take(400)).append('\n')
        if (screenSummary.isNotBlank()) append("ASSIST_UI_TREE:\n").append(screenSummary.take(1800))
    }.trim()

    private fun extractStructureText(structure: AssistStructure?): String {
        if (structure == null) return ""
        val lines = mutableListOf<String>()
        val windowCount = structure.windowNodeCount.coerceAtMost(4)
        for (w in 0 until windowCount) {
            val root = structure.getWindowNodeAt(w)?.rootViewNode ?: continue
            traverseNode(root, lines, 0)
            if (lines.size >= 80) break
        }
        return lines.joinToString("\n")
    }

    private fun traverseNode(node: AssistStructure.ViewNode, out: MutableList<String>, depth: Int) {
        if (depth > 18 || out.size >= 80) return
        // Security: never extract password input fields
        val inputType = node.inputType
        val isPassword = (inputType and 0x80) != 0 || (inputType and 0x10) != 0 && (inputType and 0x01) != 0
        if (!isPassword) {
            val txt = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val hint = node.hint?.trim().orEmpty()
            val label = txt.ifBlank { desc }.ifBlank { hint }
            if (label.isNotBlank() && node.visibility == 0) {
                val flags = buildString {
                    if (node.isClickable) append("C")
                    if (node.isCheckable) append("K")
                    if (node.scrollX != 0 || node.scrollY != 0) append("S")
                    if (node.isFocused) append("F")
                }
                val idEntry = node.idEntry?.take(24).orEmpty()
                val tag = if (flags.isNotEmpty()) "[$flags]" else ""
                val idPart = if (idEntry.isNotEmpty()) " #$idEntry" else ""
                out.add("$tag ${label.take(90)}$idPart".trim())
            }
        }
        val count = node.childCount
        for (i in 0 until count) {
            val child = node.getChildAt(i) ?: continue
            traverseNode(child, out, depth + 1)
            if (out.size >= 80) break
        }
    }

    private fun encodeCompactJpeg(bitmap: Bitmap): String? = try {
        val maxDim = 720
        val w = bitmap.width
        val h = bitmap.height
        val scaled = if (w > maxDim || h > maxDim) {
            val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
            Bitmap.createScaledBitmap(bitmap, (w * ratio).toInt().coerceAtLeast(1), (h * ratio).toInt().coerceAtLeast(1), true)
        } else bitmap
        val baos = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 55, baos)
        if (scaled !== bitmap) scaled.recycle()
        Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    } catch (_: Exception) {
        null
    }
}
