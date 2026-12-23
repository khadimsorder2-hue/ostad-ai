package com.khademul.voiceagent.agent

import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Ostad v10.0 AI Reliability Layer (Item 80):
 * Explicitly separates intention, execution, verification, and failure.
 */
enum class ExecutionStatus {
    PLANNED,
    STARTED,
    EXECUTED,
    VERIFIED,
    FAILED,
    UNKNOWN
}

data class ToolValidationResult(
    val valid: Boolean,
    val error: String? = null
)

data class ToolExecutionResult(
    val toolName: String,
    val status: ExecutionStatus,
    val output: String,
    val latencyMs: Long = 0L,
    val errorCategory: ErrorCategory? = null,
    val confirmationToken: String? = null
)

data class ToolSpec(
    val name: String,
    val description: String,
    val parameterSchema: Map<String, String>,
    val requiredPermissions: List<String> = emptyList(),
    val riskLevel: RiskLevel = RiskLevel.LOW,
    val timeoutMs: Long = 15_000L,
    val validator: (JSONObject) -> ToolValidationResult = { ToolValidationResult(true) },
    val executor: suspend (JSONObject) -> String,
    val verifier: (suspend (JSONObject, String) -> Boolean)? = null
)

/**
 * Dynamic Tool Registry (Item 5).
 * Replaces monolithic hardcoded if/else tool routing with self-describing,
 * schema-validated, risk-tagged tools.
 */
class ToolRegistry {
    private val tools = ConcurrentHashMap<String, ToolSpec>()

    fun register(spec: ToolSpec) {
        tools[spec.name.trim().uppercase()] = spec
    }

    fun unregister(name: String) {
        tools.remove(name.trim().uppercase())
    }

    fun get(name: String): ToolSpec? = tools[name.trim().uppercase()]

    fun listNames(): List<String> = tools.keys.sorted()

    fun listAll(): List<ToolSpec> = tools.values.sortedBy { it.name }

    fun size(): Int = tools.size

    fun buildCompactCatalogForPrompt(): String = listAll().joinToString("\n") { spec ->
        val params = spec.parameterSchema.entries.joinToString(", ") { "${it.key}:${it.value}" }
        "- ${spec.name}($params) [${spec.riskLevel}]: ${spec.description}"
    }
}

/**
 * Structured Tool Calling Engine & Dispatcher (Item 6).
 * Validates JSON arguments, enforces SecurityGateway, executes with bounded timeout,
 * runs optional post-execution verifier, and reports accurate ExecutionStatus.
 */
class ToolDispatcher(
    private val registry: ToolRegistry,
    private val onTelemetry: ((ToolExecutionResult) -> Unit)? = null
) {
    suspend fun dispatch(
        toolName: String,
        arguments: JSONObject,
        origin: ExecutionOrigin,
        confirmBeforeSend: Boolean,
        userConfirmed: Boolean = false,
        confirmationToken: String? = null
    ): ToolExecutionResult {
        val normalized = toolName.trim().uppercase()
        val spec = registry.get(normalized) ?: return record(
            ToolExecutionResult(
                toolName = normalized,
                status = ExecutionStatus.FAILED,
                output = "Unknown tool: $normalized",
                errorCategory = ErrorCategory.UNSUPPORTED_ACTION
            )
        )

        // 1. Validate arguments before touching any backend or OS API.
        val validation = try {
            spec.validator(arguments)
        } catch (e: Exception) {
            ToolValidationResult(false, "Validation exception: ${e.message}")
        }
        if (!validation.valid) {
            return record(
                ToolExecutionResult(
                    toolName = normalized,
                    status = ExecutionStatus.FAILED,
                    output = "Invalid arguments for $normalized: ${validation.error ?: "schema mismatch"}",
                    errorCategory = ErrorCategory.VALIDATION_ERROR
                )
            )
        }

        // 2. Enforce centralized SecurityGateway.
        val decision = SecurityGateway.evaluateTool(
            toolName = normalized,
            argumentsSummary = arguments.toString().take(240),
            origin = origin,
            confirmBeforeSendEnabled = confirmBeforeSend,
            userConfirmed = userConfirmed,
            confirmationToken = confirmationToken
        )
        if (!decision.allowed) {
            return record(
                ToolExecutionResult(
                    toolName = normalized,
                    status = ExecutionStatus.PLANNED,
                    output = decision.reason,
                    errorCategory = ErrorCategory.SECURITY_BLOCKED,
                    confirmationToken = decision.confirmationToken
                )
            )
        }

        // 3. Execute with per-tool timeout.
        val startMs = System.currentTimeMillis()
        val rawOutput = try {
            withTimeoutOrNull(spec.timeoutMs) {
                spec.executor(arguments)
            }
        } catch (e: SecurityException) {
            return record(
                ToolExecutionResult(
                    toolName = normalized,
                    status = ExecutionStatus.FAILED,
                    output = "Permission denied for $normalized: ${e.message}",
                    latencyMs = System.currentTimeMillis() - startMs,
                    errorCategory = ErrorCategory.PERMISSION_DENIED
                )
            )
        } catch (e: Exception) {
            return record(
                ToolExecutionResult(
                    toolName = normalized,
                    status = ExecutionStatus.FAILED,
                    output = "Tool $normalized failed: ${e.message ?: "unknown error"}",
                    latencyMs = System.currentTimeMillis() - startMs,
                    errorCategory = ErrorRecoveryEngine.classifyException(e)
                )
            )
        }

        val elapsed = System.currentTimeMillis() - startMs
        if (rawOutput == null) {
            return record(
                ToolExecutionResult(
                    toolName = normalized,
                    status = ExecutionStatus.FAILED,
                    output = "Tool $normalized timed out after ${spec.timeoutMs}ms.",
                    latencyMs = elapsed,
                    errorCategory = ErrorCategory.TIMEOUT
                )
            )
        }

        // 4. Verify post-condition if a verifier is registered.
        val status = if (spec.verifier != null) {
            val verified = runCatching { spec.verifier.invoke(arguments, rawOutput) }.getOrDefault(false)
            if (verified) ExecutionStatus.VERIFIED else ExecutionStatus.EXECUTED
        } else {
            if (rawOutput.startsWith("ERR", ignoreCase = true) || rawOutput.contains("failed", ignoreCase = true) || rawOutput.contains("missing", ignoreCase = true)) {
                ExecutionStatus.FAILED
            } else {
                ExecutionStatus.EXECUTED
            }
        }

        return record(
            ToolExecutionResult(
                toolName = normalized,
                status = status,
                output = rawOutput,
                latencyMs = elapsed,
                errorCategory = if (status == ExecutionStatus.FAILED) ErrorCategory.EXECUTION_ERROR else null
            )
        )
    }

    private fun record(result: ToolExecutionResult): ToolExecutionResult {
        onTelemetry?.invoke(result)
        return result
    }
}
