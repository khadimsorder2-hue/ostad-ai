package com.khademul.voiceagent.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v10.5 Deterministic Stuck-Policy — research-সিন্থেসাইজড এসকালেশন ল্যাডারের টেস্ট। */
class StuckPolicyTest {

    private fun state(
        screen: Int = 0,
        oscillating: Boolean = false,
        toolRepeat: Int = 0,
        errorStreak: Int = 0,
        asksUsed: Int = 0,
        stepsRemaining: Int = 20
    ) = StuckPolicy.StuckState(screen, oscillating, toolRepeat, errorStreak, asksUsed, stepsRemaining)

    @Test
    fun `healthy state returns NONE`() {
        val (verdict, note) = StuckPolicy.evaluate(state())
        assertEquals(StuckPolicy.Verdict.NONE, verdict)
        assertTrue(note.isEmpty())
    }

    @Test
    fun `first no-change is only a NOTE`() {
        val (verdict, note) = StuckPolicy.evaluate(state(screen = 1))
        assertEquals(StuckPolicy.Verdict.NOTE, verdict)
        assertTrue(note.contains("screen unchanged", ignoreCase = true))
    }

    @Test
    fun `second no-change demands strategy switch`() {
        val (verdict, note) = StuckPolicy.evaluate(state(screen = 2))
        assertEquals(StuckPolicy.Verdict.STRATEGY_SWITCH, verdict)
        assertTrue(note.contains("STRATEGY_SWITCH_REQUIRED"))
    }

    @Test
    fun `third no-change asks the user when question budget remains`() {
        val (verdict, note) = StuckPolicy.evaluate(state(screen = 3, asksUsed = 0))
        assertEquals(StuckPolicy.Verdict.ASK_USER, verdict)
        assertTrue(note.contains("STUCK"))
        assertTrue(note.contains("ASK_CONFIRM"))
    }

    @Test
    fun `third no-change hard-stops when question budget exhausted`() {
        val (verdict, note) = StuckPolicy.evaluate(state(screen = 3, asksUsed = 2))
        assertEquals(StuckPolicy.Verdict.HARD_STOP, verdict)
        assertTrue(note.contains("never claim success", ignoreCase = true))
    }

    @Test
    fun `fifth no-change is an absolute stop even with budget`() {
        val (verdict, note) = StuckPolicy.evaluate(state(screen = 5, asksUsed = 0))
        assertEquals(StuckPolicy.Verdict.HARD_STOP, verdict)
        assertTrue(note.contains("5 consecutive unchanged screens"))
    }

    @Test
    fun `second identical tool call warns before third`() {
        val (verdict, note) = StuckPolicy.evaluate(state(toolRepeat = 1))
        assertEquals(StuckPolicy.Verdict.STRATEGY_SWITCH, verdict)
        assertTrue(note.contains("Do not call it the same way again"))
    }

    @Test
    fun `third identical tool call asks user, fourth is absolute stop`() {
        assertEquals(
            StuckPolicy.Verdict.ASK_USER,
            StuckPolicy.evaluate(state(toolRepeat = 2, asksUsed = 0)).first
        )
        assertEquals(
            StuckPolicy.Verdict.HARD_STOP,
            StuckPolicy.evaluate(state(toolRepeat = 3, asksUsed = 0)).first
        )
    }

    @Test
    fun `error streak 2 switches strategy and 4 hard-stops`() {
        assertEquals(
            StuckPolicy.Verdict.STRATEGY_SWITCH,
            StuckPolicy.evaluate(state(errorStreak = 2)).first
        )
        assertEquals(
            StuckPolicy.Verdict.ASK_USER,
            StuckPolicy.evaluate(state(errorStreak = 3, asksUsed = 0)).first
        )
        assertEquals(
            StuckPolicy.Verdict.HARD_STOP,
            StuckPolicy.evaluate(state(errorStreak = 4)).first
        )
    }

    @Test
    fun `oscillation escalates to user while budget remains`() {
        val (verdict, _) = StuckPolicy.evaluate(state(oscillating = true, asksUsed = 0))
        assertEquals(StuckPolicy.Verdict.ASK_USER, verdict)
    }

    @Test
    fun `no steps remaining means no more questions`() {
        assertEquals(
            StuckPolicy.Verdict.HARD_STOP,
            StuckPolicy.evaluate(state(screen = 3, asksUsed = 0, stepsRemaining = 0)).first
        )
    }

    @Test
    fun `hard stop always forbids fake success`() {
        val cases = listOf(
            state(screen = 5),
            state(toolRepeat = 3),
            state(errorStreak = 4),
            state(screen = 3, asksUsed = StuckPolicy.MAX_QUESTIONS_PER_TASK)
        )
        cases.forEach { s ->
            val (verdict, note) = StuckPolicy.evaluate(s)
            assertEquals(StuckPolicy.Verdict.HARD_STOP, verdict)
            assertFalse(note.isBlank())
            assertTrue(note.contains("never claim success", ignoreCase = true))
        }
    }
}
