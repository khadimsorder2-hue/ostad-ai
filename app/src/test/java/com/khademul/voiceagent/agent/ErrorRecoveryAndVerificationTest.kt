package com.khademul.voiceagent.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class ErrorRecoveryAndVerificationTest {

    @Test
    fun classifiesNetworkAndHttpErrorsProperly() {
        assertEquals(ErrorCategory.AUTH_ERROR, ErrorRecoveryEngine.classifyHttpStatus(401))
        assertEquals(ErrorCategory.RATE_LIMIT, ErrorRecoveryEngine.classifyHttpStatus(429))
        assertEquals(ErrorCategory.SERVER_ERROR, ErrorRecoveryEngine.classifyHttpStatus(503))
        assertEquals(ErrorCategory.DNS_FAILURE, ErrorRecoveryEngine.classifyException(UnknownHostException("no dns")))
        assertEquals(ErrorCategory.TIMEOUT, ErrorRecoveryEngine.classifyException(SocketTimeoutException("timeout")))
    }

    @Test
    fun neverBlindlyRetriesNonIdempotentHighRiskActions() {
        val plan = ErrorRecoveryEngine.decideRecovery(
            category = ErrorCategory.TIMEOUT,
            attempt = 0,
            isHighRiskNonIdempotent = true
        )
        assertFalse(plan.canRetry)
        assertEquals(RecoveryStrategy.ASK_USER, plan.strategy)
    }

    @Test
    fun escalatesUiMissingRecoveryFromRefreshToVisionToAskUser() {
        val a0 = ErrorRecoveryEngine.decideRecovery(ErrorCategory.UI_ELEMENT_NOT_FOUND, attempt = 0)
        assertEquals(RecoveryStrategy.REFRESH_SCREEN_AND_RETRY, a0.strategy)
        assertTrue(a0.canRetry)

        val a1 = ErrorRecoveryEngine.decideRecovery(ErrorCategory.UI_ELEMENT_NOT_FOUND, attempt = 1)
        assertEquals(RecoveryStrategy.FALLBACK_TO_VISION, a1.strategy)
        assertTrue(a1.canRetry)

        val a2 = ErrorRecoveryEngine.decideRecovery(ErrorCategory.UI_ELEMENT_NOT_FOUND, attempt = 2)
        assertEquals(RecoveryStrategy.ASK_USER, a2.strategy)
        assertFalse(a2.canRetry)
    }

    @Test
    fun verificationEngineDetectsRealUiTransitions() {
        assertTrue(VerificationEngine.verifyUiTransition("Home", "Settings", "com.a", "com.b"))
        assertFalse(VerificationEngine.verifyUiTransition("Same Screen", "Same Screen", "com.a", "com.a"))
        assertTrue(VerificationEngine.verifyTextPresent("Result: Saved successfully", "saved"))
    }
}
