package com.khademul.voiceagent.agent

import com.khademul.voiceagent.util.GoalPlanner
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Ostad v10.0 Intelligent Task Planner & Checkpoint Serializer (Items 4, 8, 69).
 * Turns natural-language user goals into structured multi-step plans with
 * per-step execution status and resumable JSON checkpoints.
 */
data class PlanStep(
    val index: Int,
    val description: String,
    val toolHint: String = "",
    var status: ExecutionStatus = ExecutionStatus.PLANNED,
    var resultNote: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("index", index)
        put("description", description)
        put("toolHint", toolHint)
        put("status", status.name)
        put("resultNote", resultNote)
    }

    companion object {
        fun fromJson(o: JSONObject): PlanStep = PlanStep(
            index = o.optInt("index", 1),
            description = o.optString("description", ""),
            toolHint = o.optString("toolHint", ""),
            status = runCatching { ExecutionStatus.valueOf(o.optString("status", "PLANNED")) }.getOrDefault(ExecutionStatus.PLANNED),
            resultNote = o.optString("resultNote", "")
        )
    }
}

data class ExecutionPlan(
    val id: String = UUID.randomUUID().toString().take(12),
    val objective: String,
    val steps: MutableList<PlanStep>,
    val riskLevel: RiskLevel = RiskLevel.LOW,
    val createdAtMs: Long = System.currentTimeMillis()
) {
    fun currentStep(): PlanStep? = steps.firstOrNull {
        it.status == ExecutionStatus.PLANNED || it.status == ExecutionStatus.STARTED
    }

    fun completedCount(): Int = steps.count {
        it.status == ExecutionStatus.EXECUTED || it.status == ExecutionStatus.VERIFIED
    }

    fun isComplete(): Boolean = steps.isNotEmpty() && steps.all {
        it.status == ExecutionStatus.EXECUTED || it.status == ExecutionStatus.VERIFIED
    }

    fun canSafelyAutoResume(): Boolean = riskLevel != RiskLevel.HIGH && !isComplete()

    fun formatCompact(): String = buildString {
        append("Objective: ").append(objective).append('\n')
        for (s in steps) {
            val icon = when (s.status) {
                ExecutionStatus.VERIFIED -> "✓"
                ExecutionStatus.EXECUTED -> "•"
                ExecutionStatus.STARTED -> "▶"
                ExecutionStatus.FAILED -> "✗"
                else -> "○"
            }
            append("$icon ${s.index}. ${s.description}")
            if (s.resultNote.isNotBlank()) append(" — ${s.resultNote.take(60)}")
            append('\n')
        }
    }.trim()

    fun toJson(): String = JSONObject().apply {
        put("id", id)
        put("objective", objective)
        put("riskLevel", riskLevel.name)
        put("createdAtMs", createdAtMs)
        val arr = JSONArray()
        steps.forEach { arr.put(it.toJson()) }
        put("steps", arr)
    }.toString()

    companion object {
        fun fromJson(raw: String): ExecutionPlan? = try {
            val o = JSONObject(raw)
            val arr = o.optJSONArray("steps") ?: JSONArray()
            val list = mutableListOf<PlanStep>()
            for (i in 0 until arr.length()) {
                list.add(PlanStep.fromJson(arr.getJSONObject(i)))
            }
            ExecutionPlan(
                id = o.optString("id", UUID.randomUUID().toString().take(12)),
                objective = o.optString("objective", ""),
                steps = list,
                riskLevel = runCatching { RiskLevel.valueOf(o.optString("riskLevel", "LOW")) }.getOrDefault(RiskLevel.LOW),
                createdAtMs = o.optLong("createdAtMs", System.currentTimeMillis())
            )
        } catch (_: Exception) {
            null
        }
    }
}

object TaskPlanner {
    fun buildInitialPlan(command: String): ExecutionPlan {
        val rawSteps = GoalPlanner.splitIntoSteps(command)
        val (risk, _) = SecurityGateway.classifyCommandRisk(command)
        val steps = rawSteps.mapIndexed { idx, text ->
            PlanStep(
                index = idx + 1,
                description = text,
                toolHint = inferToolHint(text),
                status = ExecutionStatus.PLANNED
            )
        }.toMutableList()
        return ExecutionPlan(objective = command.trim(), steps = steps, riskLevel = risk)
    }

    fun updateFromModelPlan(existing: ExecutionPlan, modelPlanText: String): ExecutionPlan {
        val lines = modelPlanText.lineSequence()
            .map { it.trim().replaceFirst(Regex("^\\d+[.)\\-:]\\s*"), "") }
            .filter { it.length >= 3 }
            .take(12)
            .toList()
        if (lines.size < 2) return existing
        val updated = lines.mapIndexed { idx, desc ->
            val prior = existing.steps.getOrNull(idx)
            PlanStep(
                index = idx + 1,
                description = desc,
                toolHint = inferToolHint(desc),
                status = prior?.status ?: ExecutionStatus.PLANNED,
                resultNote = prior?.resultNote.orEmpty()
            )
        }.toMutableList()
        return existing.copy(steps = updated)
    }

    fun advanceCurrentSubgoal(plan: ExecutionPlan, completedNote: String = ""): ExecutionPlan {
        val current = plan.currentStep() ?: return plan
        current.status = ExecutionStatus.VERIFIED
        if (completedNote.isNotBlank()) current.resultNote = completedNote.take(80)
        plan.steps.firstOrNull { it.status == ExecutionStatus.PLANNED }?.status = ExecutionStatus.STARTED
        return plan
    }

    fun markCurrentSubgoalFailed(plan: ExecutionPlan, reason: String): ExecutionPlan {
        val current = plan.currentStep() ?: return plan
        current.status = ExecutionStatus.FAILED
        current.resultNote = reason.take(80)
        return plan
    }

    /**
     * Hierarchical Context Compression (Mobile-Agent-v3.5):
     * Keeps the most recent `keepRecent` actions verbatim and compresses older steps into
     * a single compact summary line so long 20-80 step workflows stay sharp and token-efficient.
     */
    fun compressStepHistory(steps: List<String>, keepRecent: Int = 6): List<String> {
        if (steps.size <= keepRecent) return steps
        val older = steps.dropLast(keepRecent)
        val recent = steps.takeLast(keepRecent)
        val summary = older.map { it.substringBefore(' ').trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" -> ")
            .take(260)
        return listOf("[EARLIER ${older.size} STEPS SUMMARY]: $summary") + recent
    }

    private fun inferToolHint(stepText: String): String {
        val c = stepText.lowercase()
        return when {
            c.contains("youtube") || c.contains("ইউটিউব") -> "YOUTUBE_SEARCH"
            c.contains("search") || c.contains("খোঁজ") || c.contains("find") || c.contains("compare") -> "WEB_RESEARCH"
            c.contains("remind") || c.contains("রিমাইন্ডার") -> "SET_REMINDER"
            c.contains("save") || c.contains("মনে রাখ") || c.contains("নোট") -> "SAVE_MEMORY"
            c.contains("call") || c.contains("কল") -> "CALL"
            c.contains("sms") || c.contains("message") || c.contains("মেসেজ") -> "SEND_SMS"
            c.contains("whatsapp") || c.contains("হোয়াটসঅ্যাপ") -> "WHATSAPP_SEND"
            c.contains("open") || c.contains("খোল") || c.contains("চালু") -> "OPEN_APP"
            else -> ""
        }
    }
}
