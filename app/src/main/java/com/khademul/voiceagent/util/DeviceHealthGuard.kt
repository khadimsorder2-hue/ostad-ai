package com.khademul.voiceagent.util

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager

/**
 * Ostad v10.0 Thermal & Low-Memory Adaptive Guard (Android Thermal API + ActivityManager).
 * Protects ARM32 low-RAM and sustained hands-free sessions from OOM crashes and thermal
 * throttling by stepping down screenshot vision and adding gentle cooldowns when stressed.
 */
object DeviceHealthGuard {

    data class HealthPolicy(
        val allowScreenshotVision: Boolean,
        val extraCooldownMs: Long,
        val advisoryNote: String = ""
    )

    fun evaluate(context: Context, batteryPct: Int): HealthPolicy {
        var lowMem = false
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val mi = ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                lowMem = mi.lowMemory
            }
        } catch (_: Exception) {}

        var thermalStatus = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                if (pm != null) thermalStatus = pm.currentThermalStatus
            } catch (_: Exception) {}
        }
        return evaluatePolicy(lowMem, thermalStatus, batteryPct)
    }

    internal fun evaluatePolicy(lowMemory: Boolean, thermalStatus: Int, batteryPct: Int): HealthPolicy {
        // PowerManager.THERMAL_STATUS_SEVERE = 3, CRITICAL = 4, EMERGENCY = 5
        return when {
            thermalStatus >= 3 -> HealthPolicy(
                allowScreenshotVision = false,
                extraCooldownMs = 600L,
                advisoryNote = "Thermal protection active (text-only mode)"
            )
            lowMemory -> HealthPolicy(
                allowScreenshotVision = false,
                extraCooldownMs = 350L,
                advisoryNote = "Low-RAM protection active (screenshot skipped)"
            )
            batteryPct in 1..14 -> HealthPolicy(
                allowScreenshotVision = false,
                extraCooldownMs = 200L,
                advisoryNote = "Low-battery mode ($batteryPct%)"
            )
            else -> HealthPolicy(allowScreenshotVision = true, extraCooldownMs = 0L)
        }
    }
}
