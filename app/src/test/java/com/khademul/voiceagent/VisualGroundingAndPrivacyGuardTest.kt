package com.khademul.voiceagent

import com.khademul.voiceagent.agent.AdaptiveStepPacer
import com.khademul.voiceagent.agent.SensitiveScreenGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualGroundingAndPrivacyGuardTest {

    @Test
    fun sensitiveScreenGuard_flagsBankingWalletsAndOtpScreens() {
        assertTrue(SensitiveScreenGuard.inspect("com.bKash.customerapp", "Home").isSensitive)
        assertTrue(SensitiveScreenGuard.inspect("com.konasl.nagad", "Send Money").isSensitive)
        assertTrue(SensitiveScreenGuard.inspect("com.android.chrome", "Please enter OTP verification code").isSensitive)
        assertTrue(SensitiveScreenGuard.inspect("com.example.shop", "আপনার গোপন পিন দিন").isSensitive)
        assertFalse(SensitiveScreenGuard.inspect("com.google.android.youtube", "Trending videos").isSensitive)
    }

    @Test
    fun adaptiveStepPacer_pacesFastVsHeavyActions() {
        assertEquals(1150L, AdaptiveStepPacer.delayAfterActionMs("OPEN_APP"))
        assertEquals(700L, AdaptiveStepPacer.delayAfterActionMs("CLICK"))
        assertEquals(480L, AdaptiveStepPacer.delayAfterActionMs("SCROLL_DOWN"))
        assertEquals(350L, AdaptiveStepPacer.delayAfterActionMs("TYPE"))
        assertEquals(0L, AdaptiveStepPacer.delayAfterActionMs("GET_BATTERY"))
    }
}
