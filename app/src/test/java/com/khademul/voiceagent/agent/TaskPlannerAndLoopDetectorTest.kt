package com.khademul.voiceagent.agent

import com.khademul.voiceagent.util.LoopDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskPlannerAndLoopDetectorTest {

    @Test
    fun buildsMultiStepPlanAndRoundTripsJsonCheckpoint() {
        val plan = TaskPlanner.buildInitialPlan("Open YouTube and search Android tutorials then remind me tomorrow")
        assertTrue(plan.steps.isNotEmpty())
        assertTrue(plan.canSafelyAutoResume())

        plan.steps[0].status = ExecutionStatus.VERIFIED
        plan.steps[0].resultNote = "Opened YouTube"
        val json = plan.toJson()

        val restored = ExecutionPlan.fromJson(json)
        assertNotNull(restored)
        assertEquals(plan.objective, restored!!.objective)
        assertEquals(ExecutionStatus.VERIFIED, restored.steps[0].status)
        assertEquals(1, restored.completedCount())
    }

    @Test
    fun highRiskPlanCannotAutoResumeSilently() {
        val highRisk = TaskPlanner.buildInitialPlan("Send SMS to Rahim and pay bKash 500")
        assertEquals(RiskLevel.HIGH, highRisk.riskLevel)
        assertFalse(highRisk.canSafelyAutoResume())
    }

    @Test
    fun loopDetectorCatchesStuckScreenOscillationAndRepeatedTools() {
        val ld = LoopDetector()
        assertEquals(0, ld.recordScreen("Screen A"))
        assertEquals(1, ld.recordScreen("Screen A"))
        assertEquals(1, ld.recordScreen("Screen A"))
        assertEquals(2, ld.recordScreen("Screen A"))

        ld.reset()
        assertEquals(0, ld.recordScreen("Screen A"))
        assertEquals(0, ld.recordScreen("Screen B"))
        assertEquals(0, ld.recordScreen("Screen A"))
        assertEquals(2, ld.recordScreen("Screen B")) // A -> B -> A -> B oscillation

        ld.reset()
        assertEquals(0, ld.recordToolCall("CLICK", "idx=3"))
        assertEquals(1, ld.recordToolCall("CLICK", "idx=3"))
        assertEquals(2, ld.recordToolCall("CLICK", "idx=3"))
    }
}
