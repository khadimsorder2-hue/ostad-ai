package com.khademul.voiceagent

import com.khademul.voiceagent.assistant.AssistantScreenContextStore
import com.khademul.voiceagent.assistant.OstadVoiceInteractionService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DefaultAssistantAndScreenContextTest {

    @Test
    fun formatAssistContext_includesPackageUrlMetadataAndUiTree() {
        val formatted = AssistantScreenContextStore.formatAssistContext(
            packageName = "com.android.chrome",
            screenSummary = "[C] Search button #search_btn\n[S] Main feed",
            webUri = "https://example.com/shop",
            structuredData = "{\"@type\":\"Product\",\"name\":\"Phone\"}"
        )
        assertTrue(formatted.contains("ASSIST_APP: com.android.chrome"))
        assertTrue(formatted.contains("ASSIST_URL: https://example.com/shop"))
        assertTrue(formatted.contains("ASSIST_METADATA:"))
        assertTrue(formatted.contains("[C] Search button #search_btn"))
    }

    @Test
    fun assistSnapshot_respectsFreshnessTtl() {
        val now = 1_000_000L
        val fresh = AssistantScreenContextStore.AssistSnapshot(
            packageName = "com.whatsapp",
            screenSummary = "Chat list",
            webUri = "",
            structuredData = "",
            screenshotBase64 = null,
            capturedAtMs = now - 5_000L
        )
        val stale = fresh.copy(capturedAtMs = now - 60_000L)
        assertTrue(fresh.isFresh(now))
        assertFalse(stale.isFresh(now))
    }

    @Test
    fun assistantPowerStatus_computesReadinessCountAccurately() {
        val status = OstadVoiceInteractionService.AssistantPowerStatus(
            isDefaultAssistant = true,
            hasAccessibility = true,
            hasOverlay = true,
            hasMic = true,
            hasNotificationAccess = false,
            hasCallsAndContacts = false
        )
        assertEquals(4, status.readyCount())
        assertEquals(6, status.totalCount())
    }
}
