package com.khademul.voiceagent.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v10.5 LoopDetector error-streak + এক্সপোজড কাউন্টার টেস্ট (mobile-use failure_streak নিয়ম)। */
class LoopDetectorStreakTest {

    @Test
    fun `identical errors across ids count as one streak`() {
        val d = com.khademul.voiceagent.util.LoopDetector()
        assertEquals(1, d.recordError("CLICK_BY_TEXT", "ERR: Element 'Rafiq' not found (id=12)"))
        assertEquals(2, d.recordError("CLICK_BY_TEXT", "ERR: Element 'Rafiq' not found (id=15)"))
        assertEquals(3, d.recordError("CLICK_BY_TEXT", "ERR: element 'RAFIQ' NOT found (id=99)"))
        assertEquals(3, d.errorStreak)
    }

    @Test
    fun `different tool or error resets streak to one`() {
        val d = com.khademul.voiceagent.util.LoopDetector()
        d.recordError("CLICK_BY_TEXT", "ERR: Element 'Rafiq' not found")
        assertEquals(1, d.recordError("SCROLL_DOWN", "ERR: Element 'Rafiq' not found"))
        assertEquals(1, d.recordError("CLICK_BY_TEXT", "ERR: No editable field"))
        assertEquals(1, d.errorStreak)
    }

    @Test
    fun `success breaks the error streak`() {
        val d = com.khademul.voiceagent.util.LoopDetector()
        d.recordError("TYPE", "ERR: Type failed")
        d.recordError("TYPE", "ERR: type failed")
        assertEquals(2, d.errorStreak)
        d.clearErrorStreak()
        assertEquals(0, d.errorStreak)
        assertEquals(1, d.recordError("TYPE", "ERR: Type failed"))
    }

    @Test
    fun `screen and tool counters are exposed for StuckPolicy`() {
        val d = com.khademul.voiceagent.util.LoopDetector()
        d.recordScreen("whatsapp search screen")
        assertEquals(0, d.consecutiveSameScreens)
        d.recordScreen("whatsapp search screen")
        assertEquals(1, d.consecutiveSameScreens)
        d.recordScreen("whatsapp search screen")
        assertEquals(2, d.consecutiveSameScreens)

        assertEquals(0, d.recordToolCall("CLICK", "3:com.whatsapp:hello"))
        assertEquals(1, d.recordToolCall("CLICK", "3:com.whatsapp:hello"))
        assertEquals(1, d.toolRepeatStreak)
        assertEquals(2, d.recordToolCall("CLICK", "3:com.whatsapp:hello"))

        d.reset()
        assertEquals(0, d.errorStreak)
        assertEquals(0, d.toolRepeatStreak)
        assertEquals(0, d.consecutiveSameScreens)
        assertTrue(!d.oscillating)
    }

    @Test
    fun `oscillation flag is detectable`() {
        val d = com.khademul.voiceagent.util.LoopDetector()
        d.recordScreen("A")
        d.recordScreen("B")
        d.recordScreen("A")
        d.recordScreen("B")
        assertTrue(d.oscillating)
    }
}
