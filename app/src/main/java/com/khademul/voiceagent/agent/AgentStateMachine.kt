package com.khademul.voiceagent.agent

import java.util.concurrent.CopyOnWriteArrayList

/**
 * Ostad v10.0 Explicit Synchronized Agent State Machine.
 * Guarantees lifecycle-safe, thread-safe transitions across Voice, UI,
 * Floating Bubble, Wake Word, and Background execution routes.
 */
enum class AgentState {
    IDLE,
    LISTENING,
    THINKING,
    PLANNING,
    WAITING_FOR_CONFIRMATION,
    EXECUTING,
    VERIFYING,
    RECOVERING,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class StateTransition(
    val from: AgentState,
    val to: AgentState,
    val reason: String,
    val timestampMs: Long = System.currentTimeMillis()
)

class AgentStateMachine {
    interface Listener {
        fun onStateChanged(transition: StateTransition)
    }

    private val lock = Any()
    private val listeners = CopyOnWriteArrayList<Listener>()
    private val history = ArrayDeque<StateTransition>()

    @Volatile
    private var _state: AgentState = AgentState.IDLE

    val currentState: AgentState get() = _state

    val isBusy: Boolean
        get() = _state in setOf(
            AgentState.THINKING,
            AgentState.PLANNING,
            AgentState.EXECUTING,
            AgentState.VERIFYING,
            AgentState.RECOVERING
        )

    fun addListener(listener: Listener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    /**
     * Transitions the state machine safely. Returns the transition record if changed,
     * or null if the machine is already in [target].
     */
    fun transitionTo(target: AgentState, reason: String = ""): StateTransition? {
        val transition = synchronized(lock) {
            val prev = _state
            if (prev == target) return null
            if (!isValidTransition(prev, target)) {
                // Allow forced reset to IDLE or CANCELLED from any state for safety.
                if (target != AgentState.IDLE && target != AgentState.CANCELLED && target != AgentState.FAILED) {
                    return null
                }
            }
            _state = target
            StateTransition(prev, target, reason).also {
                history.addLast(it)
                while (history.size > 40) history.removeFirst()
            }
        }
        listeners.forEach { runCatching { it.onStateChanged(transition) } }
        return transition
    }

    fun reset(reason: String = "reset") {
        transitionTo(AgentState.IDLE, reason)
    }

    fun recentHistory(limit: Int = 10): List<StateTransition> = synchronized(lock) {
        history.takeLast(limit)
    }

    companion object {
        fun isValidTransition(from: AgentState, to: AgentState): Boolean {
            if (to == AgentState.IDLE || to == AgentState.CANCELLED || to == AgentState.FAILED) return true
            return when (from) {
                AgentState.IDLE -> to in setOf(
                    AgentState.LISTENING, AgentState.THINKING, AgentState.PLANNING,
                    AgentState.WAITING_FOR_CONFIRMATION, AgentState.EXECUTING
                )
                AgentState.LISTENING -> to in setOf(AgentState.THINKING, AgentState.PLANNING, AgentState.EXECUTING)
                AgentState.THINKING -> to in setOf(
                    AgentState.PLANNING, AgentState.WAITING_FOR_CONFIRMATION,
                    AgentState.EXECUTING, AgentState.COMPLETED
                )
                AgentState.PLANNING -> to in setOf(
                    AgentState.WAITING_FOR_CONFIRMATION, AgentState.EXECUTING, AgentState.COMPLETED
                )
                AgentState.WAITING_FOR_CONFIRMATION -> to in setOf(
                    AgentState.EXECUTING, AgentState.THINKING, AgentState.PLANNING
                )
                AgentState.EXECUTING -> to in setOf(
                    AgentState.VERIFYING, AgentState.RECOVERING, AgentState.THINKING,
                    AgentState.WAITING_FOR_CONFIRMATION, AgentState.COMPLETED
                )
                AgentState.VERIFYING -> to in setOf(
                    AgentState.THINKING, AgentState.EXECUTING, AgentState.RECOVERING, AgentState.COMPLETED
                )
                AgentState.RECOVERING -> to in setOf(
                    AgentState.THINKING, AgentState.EXECUTING, AgentState.VERIFYING, AgentState.WAITING_FOR_CONFIRMATION
                )
                AgentState.COMPLETED, AgentState.FAILED, AgentState.CANCELLED -> to in setOf(
                    AgentState.LISTENING, AgentState.THINKING, AgentState.PLANNING, AgentState.EXECUTING
                )
            }
        }
    }
}
