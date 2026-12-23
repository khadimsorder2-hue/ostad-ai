package com.khademul.voiceagent

import com.khademul.voiceagent.agent.ExecutionStatus
import com.khademul.voiceagent.agent.TaskPlanner
import com.khademul.voiceagent.voice.VoiceTurnManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HandsFreeAndFullControlTest {

    @Test
    fun voiceTurnManager_classifiesStopPauseResumeBackchannelAndSteering() {
        assertEquals(VoiceTurnManager.MidTaskIntent.STOP_TASK, VoiceTurnManager.classifyDuringActiveTask("থামো"))
        assertEquals(VoiceTurnManager.MidTaskIntent.STOP_TASK, VoiceTurnManager.classifyDuringActiveTask("Ostad stop"))
        assertEquals(VoiceTurnManager.MidTaskIntent.PAUSE_TASK, VoiceTurnManager.classifyDuringActiveTask("অপেক্ষা করো"))
        assertEquals(VoiceTurnManager.MidTaskIntent.PAUSE_TASK, VoiceTurnManager.classifyDuringActiveTask("pause"))
        assertEquals(VoiceTurnManager.MidTaskIntent.RESUME_TASK, VoiceTurnManager.classifyDuringActiveTask("চালিয়ে যাও", isPaused = true))
        assertEquals(VoiceTurnManager.MidTaskIntent.RESUME_TASK, VoiceTurnManager.classifyDuringActiveTask("continue", isPaused = true))
        assertEquals(VoiceTurnManager.MidTaskIntent.BACKCHANNEL_IGNORE, VoiceTurnManager.classifyDuringActiveTask("হুম"))
        assertEquals(VoiceTurnManager.MidTaskIntent.BACKCHANNEL_IGNORE, VoiceTurnManager.classifyDuringActiveTask("okay"))
        assertEquals(VoiceTurnManager.MidTaskIntent.STEER_TASK, VoiceTurnManager.classifyDuringActiveTask("না, ২ নম্বরটা ক্লিক করো"))
    }

    @Test
    fun taskPlanner_advancesSubgoalsAndCompressesLongStepHistory() {
        val plan = TaskPlanner.buildInitialPlan("Wi-Fi settings খোলো তারপর Bluetooth অন করো তারপর Home-এ যাও")
        assertTrue(plan.steps.size >= 2)
        TaskPlanner.advanceCurrentSubgoal(plan, "Opened Wi-Fi")
        assertEquals(ExecutionStatus.VERIFIED, plan.steps[0].status)
        assertEquals(ExecutionStatus.STARTED, plan.steps[1].status)

        val longSteps = (1..12).map { "CLICK id=$it app=settings" }
        val compressed = TaskPlanner.compressStepHistory(longSteps, keepRecent = 6)
        assertEquals(7, compressed.size)
        assertTrue(compressed.first().startsWith("[EARLIER 6 STEPS SUMMARY]:"))
        assertEquals("CLICK id=12 app=settings", compressed.last())
    }
}
