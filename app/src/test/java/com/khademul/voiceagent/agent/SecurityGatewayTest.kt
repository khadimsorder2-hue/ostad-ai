package com.khademul.voiceagent.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SecurityGatewayTest {

    @Before
    fun setUp() {
        SecurityGateway.clearAllPending()
    }

    @Test
    fun classifiesLowAndHighRiskCommandsAccurately() {
        val (lowRisk, _) = SecurityGateway.classifyCommandRisk("ব্যাটারি কত শতাংশ")
        assertEquals(RiskLevel.LOW, lowRisk)

        val (payRisk, _) = SecurityGateway.classifyCommandRisk("বিকাশ থেকে 500 টাকা পাঠাও")
        assertEquals(RiskLevel.HIGH, payRisk)

        val (commRisk, _) = SecurityGateway.classifyCommandRisk("Send SMS to Rahim saying hello")
        assertEquals(RiskLevel.HIGH, commRisk)
    }

    @Test
    fun blocksHighRiskUntilConfirmedWithSingleUseToken() {
        val decision = SecurityGateway.evaluateCommand(
            command = "bKash payment 1000 taka",
            origin = ExecutionOrigin.VOICE,
            confirmBeforeSendEnabled = true,
            userConfirmed = false
        )
        assertFalse(decision.allowed)
        assertTrue(decision.requiresConfirmation)
        val token = decision.confirmationToken
        assertNotNull(token)

        // Approving with the issued token succeeds once
        val approved = SecurityGateway.evaluateCommand(
            command = "bKash payment 1000 taka",
            origin = ExecutionOrigin.VOICE,
            confirmBeforeSendEnabled = true,
            userConfirmed = false,
            confirmationToken = token
        )
        assertTrue(approved.allowed)

        // Reusing the same token must fail (single-use)
        val replay = SecurityGateway.evaluateCommand(
            command = "bKash payment 1000 taka",
            origin = ExecutionOrigin.VOICE,
            confirmBeforeSendEnabled = true,
            userConfirmed = false,
            confirmationToken = token
        )
        assertFalse(replay.allowed)
    }

    @Test
    fun backgroundOriginNeverSilentlyExecutesHighRiskEvenIfConfirmSettingIsOff() {
        val decision = SecurityGateway.evaluateCommand(
            command = "Delete all files now",
            origin = ExecutionOrigin.BACKGROUND,
            confirmBeforeSendEnabled = false,
            userConfirmed = true
        )
        assertFalse(decision.allowed)
        assertTrue(decision.requiresConfirmation)
    }
}
