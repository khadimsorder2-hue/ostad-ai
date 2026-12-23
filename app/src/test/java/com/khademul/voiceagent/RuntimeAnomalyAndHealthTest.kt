package com.khademul.voiceagent

import com.khademul.voiceagent.agent.RuntimeAnomalyGuard
import com.khademul.voiceagent.util.DeviceHealthGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeAnomalyAndHealthTest {

    @Test
    fun runtimeAnomalyGuard_detectsUnexpectedAppJumpOnlyWhenUnintended() {
        val guard = RuntimeAnomalyGuard()
        assertEquals("", guard.checkAppJump("OPEN_APP", "com.whatsapp"))
        // Intentional app switch should not alert
        assertEquals("", guard.checkAppJump("OPEN_APP", "com.android.chrome"))
        // Unexpected jump after CLICK should trigger context-disruption recovery hint
        val alert = guard.checkAppJump("CLICK", "com.random.ad.app")
        assertTrue(alert.contains("ANOMALY_CONTEXT_DISRUPTION"))
        assertTrue(alert.contains("com.android.chrome"))
    }

    @Test
    fun deviceHealthGuard_stepsDownVisionUnderThermalOrLowRamStress() {
        val normal = DeviceHealthGuard.evaluatePolicy(lowMemory = false, thermalStatus = 0, batteryPct = 75)
        assertTrue(normal.allowScreenshotVision)
        assertEquals(0L, normal.extraCooldownMs)

        val lowRam = DeviceHealthGuard.evaluatePolicy(lowMemory = true, thermalStatus = 0, batteryPct = 75)
        assertFalse(lowRam.allowScreenshotVision)
        assertTrue(lowRam.extraCooldownMs > 0L)

        val hot = DeviceHealthGuard.evaluatePolicy(lowMemory = false, thermalStatus = 3, batteryPct = 75)
        assertFalse(hot.allowScreenshotVision)
        assertEquals(600L, hot.extraCooldownMs)
    }
}
