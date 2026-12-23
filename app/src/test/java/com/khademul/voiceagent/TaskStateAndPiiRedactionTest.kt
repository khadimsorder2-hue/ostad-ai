package com.khademul.voiceagent

import com.khademul.voiceagent.agent.PiiRedactor
import com.khademul.voiceagent.agent.TaskStateTracker
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskStateAndPiiRedactionTest {

    @Test
    fun taskStateTracker_tracksObjectiveMilestonesAppsAndBudget() {
        val tracker = TaskStateTracker()
        tracker.start("Find hotel price and message Rafiq", "Search hotels")
        tracker.recordAppVisit("com.android.chrome")
        tracker.recordTransition("CLICK", "PROGRESSED", "Copy price")
        tracker.recordAppVisit("com.whatsapp")
        val block = tracker.buildStateBlock(stepsRemaining = 14)

        assertTrue(block.contains("OBJECTIVE: Find hotel price and message Rafiq"))
        assertTrue(block.contains("ACTIVE_SUBGOAL: Copy price"))
        assertTrue(block.contains("STEPS_LEFT: 14"))
        assertTrue(block.contains("chrome -> whatsapp"))
        assertTrue(block.contains("VERIFIED_MILESTONES:"))
    }

    @Test
    fun piiRedactor_alwaysRedactsSecretsOtpsAndCardsAndMasksContactInfoInStrictMode() {
        val sample = "Your OTP: 482910. Key AIzaSyD1234567890abcdefghijklmno. Contact user@example.com or 01712345678."
        val normal = PiiRedactor.redact(sample, strictAnonymous = false)
        assertTrue(normal.text.contains("[OTP_REDACTED]"))
        assertTrue(normal.text.contains("[SECRET_REDACTED]"))
        assertTrue(normal.text.contains("user@example.com"))

        val strict = PiiRedactor.redact(sample, strictAnonymous = true)
        assertTrue(strict.text.contains("[EMAIL_REDACTED]"))
        assertTrue(strict.text.contains("[PHONE_REDACTED]"))
        assertFalse(strict.text.contains("482910"))
        assertFalse(strict.text.contains("01712345678"))
    }
}
