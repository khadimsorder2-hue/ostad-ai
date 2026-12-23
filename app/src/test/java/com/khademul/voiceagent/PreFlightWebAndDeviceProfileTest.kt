package com.khademul.voiceagent

import android.Manifest
import com.khademul.voiceagent.agent.PermissionPreFlightChecker
import com.khademul.voiceagent.util.WebControlBridge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreFlightWebAndDeviceProfileTest {

    @Test
    fun preFlightChecker_identifiesRequiredPermissionsForBanglaAndEnglishCommands() {
        val callReq = PermissionPreFlightChecker.requiredForCommand("রফিককে কল দাও")
        assertTrue(callReq.permissions.contains(Manifest.permission.CALL_PHONE))
        assertTrue(callReq.permissions.contains(Manifest.permission.READ_CONTACTS))

        val torchReq = PermissionPreFlightChecker.requiredForCommand("Turn on flashlight")
        assertTrue(torchReq.permissions.contains(Manifest.permission.CAMERA))

        val simpleReq = PermissionPreFlightChecker.requiredForCommand("আজকের আবহাওয়া বলো")
        assertTrue(simpleReq.permissions.isEmpty())
    }

    @Test
    fun webControlBridge_resolvesSiteShortcutsAndSearchUrls() {
        assertEquals("https://gemini.google.com", WebControlBridge.resolveShortcutUrl("gemini"))
        val ytSearch = WebControlBridge.resolveShortcutUrl("youtube", "bangla natok")
        assertNotNull(ytSearch)
        assertTrue(ytSearch!!.startsWith("https://m.youtube.com/results?search_query="))
        assertTrue(WebControlBridge.getCompactSiteMapSummary().contains("daraz"))
    }
}
