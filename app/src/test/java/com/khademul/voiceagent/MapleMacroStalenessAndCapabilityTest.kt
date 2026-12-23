package com.khademul.voiceagent

import com.khademul.voiceagent.agent.MacroTrajectoryCache
import com.khademul.voiceagent.agent.OperationalPlaybookEngine
import com.khademul.voiceagent.agent.TemporalUiStalenessGuard
import com.khademul.voiceagent.util.AppCapabilityRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MapleMacroStalenessAndCapabilityTest {

    @Test
    fun maplePlaybookSelectsRelevantAppAndGoalRules() {
        val block = OperationalPlaybookEngine.retrievePlaybookBlock(
            context = null,
            currentPackage = "com.bKash.customerapp",
            userCommand = "বিকাশে টাকা পাঠাও"
        )
        assertTrue(block.contains("ASK_CONFIRM"))
        assertTrue(block.contains("Financial Safety"))
    }

    @Test
    fun macroCacheRoundTripAndSafetyFilter() {
        val safeSteps = listOf(
            MacroTrajectoryCache.MacroStep("OPEN_APP", appName = "YouTube"),
            MacroTrajectoryCache.MacroStep("CLICK_BY_TEXT", text = "Search")
        )
        assertTrue(MacroTrajectoryCache.isSafeForReplay(safeSteps))

        val unsafeSteps = listOf(
            MacroTrajectoryCache.MacroStep("SEND_SMS", text = "hello")
        )
        assertFalse(MacroTrajectoryCache.isSafeForReplay(unsafeSteps))

        val raw = MacroTrajectoryCache.serialize(
            listOf(MacroTrajectoryCache.CachedMacro("open youtube", safeSteps, hitCount = 3, updatedAtMs = 1234L))
        )
        val restored = MacroTrajectoryCache.deserialize(raw)
        assertEquals(1, restored.size)
        assertEquals("open youtube", restored[0].normalizedGoal)
        assertEquals(2, restored[0].steps.size)
        assertEquals(3, restored[0].hitCount)
    }

    @Test
    fun temporalStalenessGuardDetectsShiftAndPrunesZeroEffectLoop() {
        val guard = TemporalUiStalenessGuard()
        val fp1 = guard.computeFingerprint("com.app.a", "12:01 85% Button Save")
        val fp1Same = guard.computeFingerprint("com.app.a", "12:02 84% Button Save")
        assertEquals(fp1, fp1Same)

        val fp2 = guard.computeFingerprint("com.app.b", "Popup Ad Close")
        val stale = guard.checkPreDispatchStaleness("com.app.a", fp1, "com.app.b", fp2, "CLICK_NODE")
        assertTrue(stale.isStale)

        guard.recordBeforeAction(fp1, "CLICK_NODE:5")
        assertFalse(guard.recordAfterAction(fp1).shouldPrune)
        guard.recordBeforeAction(fp1, "CLICK_NODE:5")
        val pruned = guard.recordAfterAction(fp1)
        assertTrue(pruned.shouldPrune)
        assertTrue(pruned.escalationHint.contains("CANDID PRUNE"))
    }

    @Test
    fun appCapabilityRouterMatchesAlarmAndSettings() {
        val alarmMatch = AppCapabilityRouter.matchCapabilitiesForPrompt("সকাল ৭টায় অ্যালার্ম দাও")
        assertTrue(alarmMatch.contains("set_alarm"))
        assertEquals(android.provider.Settings.ACTION_WIFI_SETTINGS, AppCapabilityRouter.resolveSettingsAction("wifi"))
    }
}
