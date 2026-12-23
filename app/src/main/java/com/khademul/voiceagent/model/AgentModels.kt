package com.khademul.voiceagent.model

import android.graphics.Rect

data class UiNodeRef(
    val index: Int,
    val className: String,
    val text: String,
    val contentDesc: String,
    val viewId: String,
    val bounds: Rect,
    val isClickable: Boolean,
    val isEditable: Boolean,
    val isScrollable: Boolean,
    val isPassword: Boolean
) {
    fun displayLabel(): String {
        if (isPassword) return "[PASSWORD_FIELD]"
        return when {
            text.isNotBlank() -> text
            contentDesc.isNotBlank() -> contentDesc
            viewId.isNotBlank() -> viewId.substringAfterLast('/')
            else -> className.substringAfterLast('.')
        }.take(70)
    }
}

data class AgentAction(
    val action: String,
    val targetId: Int = -1,
    val x: Int = -1,
    val y: Int = -1,
    val value: Int = -1,
    val secondValue: Int = -1,
    val flag: Boolean = false,
    val text: String = "",
    val url: String = "",
    val appName: String = "",
    val phoneNumber: String = "",
    val stream: String = "media",
    val answer: String = "",
    val reason: String = "",
    val plan: String = "",
    val progress: String = ""
)

data class TaskMemoryItem(
    val id: Long,
    val command: String,
    val status: String,
    val summary: String,
    val steps: Int,
    val timestamp: Long
)
