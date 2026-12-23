package com.khademul.voiceagent.util

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.os.StatFs
import com.khademul.voiceagent.assistant.OstadVoiceInteractionService

/**
 * Ostad v10.0 Full Device Knowledge Profile Indexer.
 * Collects and caches (2-min TTL) the device's display layout geometry, hardware/OS specs,
 * live settings & permission readiness, installed apps map, and built-in web shortcuts so
 * Ostad identifies device capabilities and executes tasks accurately without guesswork.
 */
object DeviceProfileIndexer {

    private const val CACHE_TTL_MS = 120_000L

    @Volatile private var cachedAtMs: Long = 0L
    @Volatile private var cachedCompact: String = ""

    fun getCompactProfile(context: Context, forceRefresh: Boolean = false): String {
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedCompact.isNotBlank() && (now - cachedAtMs) < CACHE_TTL_MS) {
            return cachedCompact
        }
        val dm = context.resources.displayMetrics
        val widthDp = (dm.widthPixels / dm.density).toInt()
        val heightDp = (dm.heightPixels / dm.density).toInt()
        val orient = if (dm.widthPixels > dm.heightPixels) "LANDSCAPE" else "PORTRAIT"

        val abis = Build.SUPPORTED_ABIS?.joinToString(",") ?: "unknown"
        val battery = DeviceInfoHelper.getBatteryPercent(context)
        val settings = SystemControlHelper.getSettingsInfoSummary(context)
        val power = OstadVoiceInteractionService.getPowerStatus(context)

        var availRamMb = -1L
        var totalRamMb = -1L
        try {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            if (am != null) {
                val mi = ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                availRamMb = mi.availMem / (1024L * 1024L)
                totalRamMb = mi.totalMem / (1024L * 1024L)
            }
        } catch (_: Exception) {}

        var freeStorageGb = -1.0
        try {
            val stat = StatFs(Environment.getDataDirectory().path)
            freeStorageGb = (stat.availableBlocksLong * stat.blockSizeLong) / (1024.0 * 1024.0 * 1024.0)
        } catch (_: Exception) {}

        val pm = context.packageManager
        val appCount = try {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .distinctBy { it.activityInfo.packageName }.size
        } catch (_: Exception) { 0 }

        val profile = buildString {
            append("DEVICE: ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) | ABI: $abis\n")
            append("LAYOUT: ${dm.widthPixels}x${dm.heightPixels}px (${widthDp}x${heightDp}dp, ${dm.densityDpi}dpi, $orient)\n")
            append("RESOURCES: RAM ${availRamMb}/${totalRamMb}MB | FreeStorage ${String.format("%.1f", freeStorageGb)}GB | Battery $battery%\n")
            append("SETTINGS: $settings\n")
            append("PERMISSIONS: DefaultAssistant=${power.isDefaultAssistant}, A11y=${power.hasAccessibility}, Overlay=${power.hasOverlay}, Mic=${power.hasMic}, Notif=${power.hasNotificationAccess}, Calls=${power.hasCallsAndContacts}\n")
            append("INSTALLED_APPS_COUNT: $appCount | WEB_SHORTCUTS: ${WebControlBridge.SITE_SHORTCUTS.joinToString(",") { it.id }}")
        }

        cachedCompact = profile
        cachedAtMs = now
        return profile
    }

    fun getDetailedReportBn(context: Context): String {
        val compact = getCompactProfile(context, forceRefresh = true)
        val apps = AppLauncher.listInstalledAppNames(context, 45)
        return "$compact\n\nTOP APPS:\n$apps\n\nWEB SITE MAP:\n${WebControlBridge.getCompactSiteMapSummary()}"
    }
}
