package com.khademul.voiceagent.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v10.3 Honest-Completion Gate — ভুয়া DONE রিজেক্ট লজিকের টেস্ট। */
class TaskCompletionGateTest {

    @Test
    fun `messaging command detection covers bangla and english`() {
        assertTrue(TaskCompletionGate.requiresMessagingProof("whatsapp e rafique ke message dao kemon acho"))
        assertTrue(TaskCompletionGate.requiresMessagingProof("রফিককে হোয়াটসঅ্যাপে মেসেজ পাঠাও"))
        assertTrue(TaskCompletionGate.requiresMessagingProof("send sms to father"))
        assertFalse(TaskCompletionGate.requiresMessagingProof("calculator open koro"))
        assertFalse(TaskCompletionGate.requiresMessagingProof("youtube e gaana bajao"))
    }

    @Test
    fun `fake done without send evidence is rejected`() {
        val (decision, reason) = TaskCompletionGate.evaluate(
            command = "whatsapp e rafique ke message dao",
            toolOutputs = listOf(
                "OPEN_APP[SUCCESS]: Opened WhatsApp",
                "CLICK[SUCCESS]: Clicked",
                "TYPE[SUCCESS]: Typed"
            ),
            doneRejects = 0,
            stepsExecuted = 3
        )
        assertEquals(TaskCompletionGate.Decision.REJECT, decision)
        assertTrue(reason.contains("প্রমাণ"))
    }

    @Test
    fun `done after send attempt plus click is accepted`() {
        val (decision, _) = TaskCompletionGate.evaluate(
            command = "whatsapp e rafique ke message dao kemon acho",
            toolOutputs = listOf(
                "LOOKUP_CONTACT[SUCCESS]: CONTACT_FOUND: rafique → +8801711000000",
                "WHATSAPP_SEND[SUCCESS]: WhatsApp chat opened",
                "CLICK[SUCCESS]: Clicked send button"
            ),
            doneRejects = 0,
            stepsExecuted = 3
        )
        assertEquals(TaskCompletionGate.Decision.ACCEPT, decision)
    }

    @Test
    fun `done after contact not found is rejected with ask guidance`() {
        val (decision, reason) = TaskCompletionGate.evaluate(
            command = "whatsapp e unknown person ke message dao",
            toolOutputs = listOf(
                "OPEN_APP[SUCCESS]: Opened WhatsApp",
                "TYPE[SUCCESS]: Typed search",
                "LOOKUP_CONTACT[SUCCESS]: CONTACT_NOT_FOUND: no device contact"
            ),
            doneRejects = 0,
            stepsExecuted = 3
        )
        assertEquals(TaskCompletionGate.Decision.REJECT, decision)
        assertTrue(reason.contains("ASK_CONFIRM"))
    }

    @Test
    fun `non messaging done without any successful action is rejected`() {
        val (decision, _) = TaskCompletionGate.evaluate(
            command = "youtube theke video khujje dekho",
            toolOutputs = listOf("OPEN_APP[FAILED]: ERR: App not found"),
            doneRejects = 0,
            stepsExecuted = 1
        )
        assertEquals(TaskCompletionGate.Decision.REJECT, decision)
    }

    @Test
    fun `non messaging done with successful action is accepted`() {
        val (decision, _) = TaskCompletionGate.evaluate(
            command = "youtube theke video khujje dekho",
            toolOutputs = listOf("OPEN_APP[SUCCESS]: Opened YouTube", "CLICK[SUCCESS]: Clicked"),
            doneRejects = 0,
            stepsExecuted = 2
        )
        assertEquals(TaskCompletionGate.Decision.ACCEPT, decision)
    }
}
