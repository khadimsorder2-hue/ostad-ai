package com.khademul.voiceagent.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentStateMachineTest {

    @Test
    fun startsInIdleAndTracksValidLifecycleTransitions() {
        val sm = AgentStateMachine()
        assertEquals(AgentState.IDLE, sm.currentState)
        assertFalse(sm.isBusy)

        assertNotNull(sm.transitionTo(AgentState.LISTENING, "mic opened"))
        assertEquals(AgentState.LISTENING, sm.currentState)

        assertNotNull(sm.transitionTo(AgentState.THINKING, "speech received"))
        assertTrue(sm.isBusy)

        assertNotNull(sm.transitionTo(AgentState.PLANNING, "building plan"))
        assertNotNull(sm.transitionTo(AgentState.EXECUTING, "step 1"))
        assertNotNull(sm.transitionTo(AgentState.VERIFYING, "verifying ui"))
        assertNotNull(sm.transitionTo(AgentState.COMPLETED, "done"))
        assertFalse(sm.isBusy)
        assertEquals(6, sm.recentHistory(10).size)
    }

    @Test
    fun rejectsInvalidForwardJumpButAllowsEmergencyCancelAndReset() {
        val sm = AgentStateMachine()
        // Direct IDLE -> VERIFYING is invalid
        assertNull(sm.transitionTo(AgentState.VERIFYING, "invalid jump"))
        assertEquals(AgentState.IDLE, sm.currentState)

        // Emergency CANCELLED and IDLE reset always work from any active state
        sm.transitionTo(AgentState.THINKING, "start")
        sm.transitionTo(AgentState.EXECUTING, "run")
        assertNotNull(sm.transitionTo(AgentState.CANCELLED, "user stop"))
        assertEquals(AgentState.CANCELLED, sm.currentState)

        sm.reset("clean")
        assertEquals(AgentState.IDLE, sm.currentState)
    }

    @Test
    fun notifiesListenersOnTransitionOnly() {
        val sm = AgentStateMachine()
        val seen = mutableListOf<AgentState>()
        val listener = object : AgentStateMachine.Listener {
            override fun onStateChanged(transition: StateTransition) {
                seen.add(transition.to)
            }
        }
        sm.addListener(listener)
        sm.transitionTo(AgentState.THINKING, "go")
        // Duplicate same-state transition returns null and does not notify
        assertNull(sm.transitionTo(AgentState.THINKING, "dup"))
        assertEquals(listOf(AgentState.THINKING), seen)
        sm.removeListener(listener)
    }
}
