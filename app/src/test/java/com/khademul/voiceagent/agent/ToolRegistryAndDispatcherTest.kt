package com.khademul.voiceagent.agent

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test

class ToolRegistryAndDispatcherTest {

    private lateinit var registry: ToolRegistry
    private lateinit var dispatcher: ToolDispatcher

    @Before
    fun setUp() {
        SecurityGateway.clearAllPending()
        registry = ToolRegistry()
        dispatcher = ToolDispatcher(registry)
    }

    @Test
    fun rejectsUnknownToolAndInvalidArguments() = runTest {
        val unknown = dispatcher.dispatch("NON_EXISTENT", JSONObject(), ExecutionOrigin.MAIN_UI, true)
        assertEquals(ExecutionStatus.FAILED, unknown.status)
        assertEquals(ErrorCategory.UNSUPPORTED_ACTION, unknown.errorCategory)

        registry.register(
            ToolSpec(
                name = "ECHO_TEXT",
                description = "Echoes text",
                parameterSchema = mapOf("text" to "required string"),
                validator = { args ->
                    if (args.optString("text").isBlank()) ToolValidationResult(false, "text is required")
                    else ToolValidationResult(true)
                },
                executor = { args -> "Echo: ${args.optString("text")}" },
                verifier = { _, out -> out.startsWith("Echo:") }
            )
        )

        val invalid = dispatcher.dispatch("ECHO_TEXT", JSONObject(), ExecutionOrigin.MAIN_UI, true)
        assertEquals(ExecutionStatus.FAILED, invalid.status)
        assertEquals(ErrorCategory.VALIDATION_ERROR, invalid.errorCategory)

        val verified = dispatcher.dispatch("ECHO_TEXT", JSONObject().put("text", "Ostad"), ExecutionOrigin.MAIN_UI, true)
        assertEquals(ExecutionStatus.VERIFIED, verified.status)
        assertEquals("Echo: Ostad", verified.output)
    }

    @Test
    fun blocksHighRiskToolWithoutConfirmationAndRespectsTimeout() = runTest {
        registry.register(
            ToolSpec(
                name = "SEND_SMS",
                description = "Sends SMS",
                parameterSchema = mapOf("to" to "phone"),
                riskLevel = RiskLevel.HIGH,
                executor = { "SENT" }
            )
        )
        val blocked = dispatcher.dispatch("SEND_SMS", JSONObject().put("to", "01700000000"), ExecutionOrigin.VOICE, confirmBeforeSend = true)
        assertEquals(ExecutionStatus.PLANNED, blocked.status)
        assertEquals(ErrorCategory.SECURITY_BLOCKED, blocked.errorCategory)
        assertNotNull(blocked.confirmationToken)

        registry.register(
            ToolSpec(
                name = "SLOW_TOOL",
                description = "Simulates hang",
                parameterSchema = emptyMap(),
                timeoutMs = 50L,
                executor = {
                    delay(500L)
                    "LATE"
                }
            )
        )
        val timedOut = dispatcher.dispatch("SLOW_TOOL", JSONObject(), ExecutionOrigin.MAIN_UI, false)
        assertEquals(ExecutionStatus.FAILED, timedOut.status)
        assertEquals(ErrorCategory.TIMEOUT, timedOut.errorCategory)
    }
}
