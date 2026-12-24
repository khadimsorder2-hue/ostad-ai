package com.khademul.voiceagent.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v10.4 Honest-Completion Gate — সব টাস্ক-ক্যাটাগরির ভুয়া DONE রিজেক্ট লজিকের টেস্ট। */
class TaskCompletionGateTest {

    // ── ক্লাসিফিকেশন ──
    @Test
    fun `classification covers all task categories`() {
        assertEquals(TaskCompletionGate.TaskCategory.MESSAGING, TaskCompletionGate.classify("whatsapp e rafique ke message dao kemon acho"))
        assertEquals(TaskCompletionGate.TaskCategory.CALL, TaskCompletionGate.classify("father ke call dao"))
        assertEquals(TaskCompletionGate.TaskCategory.EMAIL, TaskCompletionGate.classify("boss ke email pathao"))
        assertEquals(TaskCompletionGate.TaskCategory.FILE_OPERATION, TaskCompletionGate.classify("ei pdf ta download koro"))
        assertEquals(TaskCompletionGate.TaskCategory.REMINDER_ALARM, TaskCompletionGate.classify("kal sokal 8 tay alarm set koro"))
        assertEquals(TaskCompletionGate.TaskCategory.SYSTEM_SETTING, TaskCompletionGate.classify("volume bariye dao"))
        assertEquals(TaskCompletionGate.TaskCategory.NAVIGATION, TaskCompletionGate.classify("maps e gulshan er route dekhao"))
        assertEquals(TaskCompletionGate.TaskCategory.MEDIA, TaskCompletionGate.classify("ei gaan bajao"))
        assertEquals(TaskCompletionGate.TaskCategory.APP_OPEN, TaskCompletionGate.classify("camera kholo"))
        assertEquals(TaskCompletionGate.TaskCategory.SEARCH_RESEARCH, TaskCompletionGate.classify("youtube theke tutorial khonjo"))
        assertEquals(TaskCompletionGate.TaskCategory.GENERIC, TaskCompletionGate.classify("screen er ta click koro"))
    }

    // ── মেসেজিং (v10.3 আচরণ অক্ষত) ──
    @Test
    fun `messaging fake done without send evidence is rejected`() {
        val (decision, reason) = TaskCompletionGate.evaluate(
            command = "whatsapp e rafique ke message dao",
            toolOutputs = listOf("OPEN_APP[SUCCESS]: Opened WhatsApp", "CLICK[SUCCESS]: Clicked", "TYPE[SUCCESS]: Typed"),
            doneRejects = 0, stepsExecuted = 3
        )
        assertEquals(TaskCompletionGate.Decision.REJECT, decision)
        assertTrue(reason.isNotEmpty())
    }

    @Test
    fun `messaging done after send attempt plus click is accepted`() {
        val (decision, _) = TaskCompletionGate.evaluate(
            command = "whatsapp e rafique ke message dao kemon acho",
            toolOutputs = listOf(
                "LOOKUP_CONTACT[SUCCESS]: CONTACT_FOUND: rafique → +8801711000000",
                "WHATSAPP_SEND[SUCCESS]: WhatsApp chat opened",
                "CLICK[SUCCESS]: Clicked send button"
            ),
            doneRejects = 0, stepsExecuted = 3
        )
        assertEquals(TaskCompletionGate.Decision.ACCEPT, decision)
    }

    @Test
    fun `messaging done after contact not found is rejected with ask guidance`() {
        val (decision, reason) = TaskCompletionGate.evaluate(
            command = "whatsapp e unknown person ke message dao",
            toolOutputs = listOf("OPEN_APP[SUCCESS]: Opened WhatsApp", "LOOKUP_CONTACT[SUCCESS]: CONTACT_NOT_FOUND: no device contact"),
            doneRejects = 0, stepsExecuted = 2
        )
        assertEquals(TaskCompletionGate.Decision.REJECT, decision)
        assertTrue(reason.contains("ASK_CONFIRM"))
    }

    // ── অ্যাপ ওপেন ──
    @Test
    fun `app open done accepted only with OPEN_APP success`() {
        val (ok, _) = TaskCompletionGate.evaluate(
            command = "camera kholo",
            toolOutputs = listOf("OPEN_APP[SUCCESS]: Opened Camera"),
            doneRejects = 0, stepsExecuted = 1, foregroundPkg = "com.android.camera"
        )
        val (bad, reason) = TaskCompletionGate.evaluate(
            command = "camera kholo",
            toolOutputs = listOf("OPEN_APP[FAILED]: ERR: App not found"),
            doneRejects = 0, stepsExecuted = 1
        )
        assertEquals(TaskCompletionGate.Decision.ACCEPT, ok)
        assertEquals(TaskCompletionGate.Decision.REJECT, bad)
        assertTrue(reason.contains("ASK_CONFIRM"))
    }

    // ── সার্চ/গবেষণা ──
    @Test
    fun `search done accepted via ui open and rejected on no results`() {
        val (ok, _) = TaskCompletionGate.evaluate(
            command = "youtube theke tutorial khonjo",
            toolOutputs = listOf("OPEN_APP[SUCCESS]: Opened YouTube", "CLICK[SUCCESS]: Clicked"),
            doneRejects = 0, stepsExecuted = 2
        )
        val (bad, reason) = TaskCompletionGate.evaluate(
            command = "youtube theke tutorial khonjo",
            toolOutputs = listOf("OPEN_APP[SUCCESS]: Opened YouTube", "TYPE[SUCCESS]: Typed", "BLOCKAGE: No results found on screen"),
            doneRejects = 0, stepsExecuted = 3
        )
        assertEquals(TaskCompletionGate.Decision.ACCEPT, ok)
        assertEquals(TaskCompletionGate.Decision.REJECT, bad)
        assertTrue(reason.contains("ASK_CONFIRM"))
    }

    // ── সেটিংস ──
    @Test
    fun `settings done requires SET_ tool success`() {
        val (ok, _) = TaskCompletionGate.evaluate(
            command = "volume 70 koro",
            toolOutputs = listOf("SET_VOLUME[SUCCESS]: media volume 70%. (verified now: 70%)"),
            doneRejects = 0, stepsExecuted = 1
        )
        val (bad, _) = TaskCompletionGate.evaluate(
            command = "volume 70 koro",
            toolOutputs = listOf("CLICK[SUCCESS]: Clicked"),
            doneRejects = 0, stepsExecuted = 1
        )
        assertEquals(TaskCompletionGate.Decision.ACCEPT, ok)
        assertEquals(TaskCompletionGate.Decision.REJECT, bad)
    }

    // ── ইমেইল: ড্রাফট শেষ নয়, সেন্ড-ক্লিক লাগবে ──
    @Test
    fun `email draft alone is not done but send click is`() {
        val (draftOnly, reason) = TaskCompletionGate.evaluate(
            command = "boss ke email pathao",
            toolOutputs = listOf("COMPOSE_EMAIL[SUCCESS]: Email draft opened for boss@x.com"),
            doneRejects = 0, stepsExecuted = 1
        )
        val (sent, _) = TaskCompletionGate.evaluate(
            command = "boss ke email pathao",
            toolOutputs = listOf("COMPOSE_EMAIL[SUCCESS]: Email draft opened for boss@x.com", "CLICK[SUCCESS]: Clicked send"),
            doneRejects = 0, stepsExecuted = 2
        )
        assertEquals(TaskCompletionGate.Decision.REJECT, draftOnly)
        assertTrue(reason.contains("শেষ ক্রিয়া"))
        assertEquals(TaskCompletionGate.Decision.ACCEPT, sent)
    }

    // ── ফাইল/রিমাইন্ডার/নেভিগেশন ──
    @Test
    fun `file download and reminder accepted with tool success`() {
        val (dl, _) = TaskCompletionGate.evaluate(
            command = "ei poster ta download koro",
            toolOutputs = listOf("DOWNLOAD_FILE[SUCCESS]: ডাউনলোড শুরু হয়েছে: Downloads/Ostad/poster.jpg (ID #12)"),
            doneRejects = 0, stepsExecuted = 1
        )
        val (rem, _) = TaskCompletionGate.evaluate(
            command = "5 minute por e reminder dao",
            toolOutputs = listOf("SET_REMINDER[SUCCESS]: Reminder set for 5 minutes."),
            doneRejects = 0, stepsExecuted = 1
        )
        val (nav, _) = TaskCompletionGate.evaluate(
            command = "maps e route dekhao airport er",
            toolOutputs = listOf("MAPS_NAVIGATE[SUCCESS]: Maps navigation opened for airport"),
            doneRejects = 0, stepsExecuted = 1
        )
        assertEquals(TaskCompletionGate.Decision.ACCEPT, dl)
        assertEquals(TaskCompletionGate.Decision.ACCEPT, rem)
        assertEquals(TaskCompletionGate.Decision.ACCEPT, nav)
    }

    // ── জেনেরিক (v10.3 আচরণ অক্ষত) ──
    @Test
    fun `generic done without any successful action is rejected`() {
        val (decision, _) = TaskCompletionGate.evaluate(
            command = "screen er ta click koro",
            toolOutputs = listOf("OPEN_APP[FAILED]: ERR: App not found"),
            doneRejects = 0, stepsExecuted = 1
        )
        assertEquals(TaskCompletionGate.Decision.REJECT, decision)
    }

    @Test
    fun `generic done with successful action is accepted`() {
        val (decision, _) = TaskCompletionGate.evaluate(
            command = "screen er ta click koro",
            toolOutputs = listOf("CLICK[SUCCESS]: Clicked"),
            doneRejects = 0, stepsExecuted = 1
        )
        assertEquals(TaskCompletionGate.Decision.ACCEPT, decision)
    }

    @Test
    fun `messaging proof detection still works for legacy callers`() {
        assertTrue(TaskCompletionGate.requiresMessagingProof("sms pathao bhai ke"))
        assertFalse(TaskCompletionGate.requiresMessagingProof("volume komao"))
    }
}
