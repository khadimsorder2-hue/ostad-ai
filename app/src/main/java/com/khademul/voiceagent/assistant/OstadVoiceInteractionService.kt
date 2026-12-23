package com.khademul.voiceagent.assistant

import android.Manifest
import android.app.Activity
import android.app.role.RoleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import androidx.core.content.ContextCompat
import com.khademul.voiceagent.service.AgentAccessibilityService
import com.khademul.voiceagent.service.AgentNotificationListener

/**
 * Ostad v10.0 Real Android Default Digital Assistant Service (VoiceInteractionService).
 * Allows Android Settings -> Default Apps -> Digital Assistant App to bind Ostad natively.
 * Supports Home/Power long-press, corner swipe, lock-screen invocation, and OS Assist APIs.
 */
class OstadVoiceInteractionService : VoiceInteractionService() {

    companion object {
        const val REQ_CODE_ASSISTANT_ROLE = 4901

        @Volatile
        var IS_BOUND_READY: Boolean = false
            private set

        fun componentName(context: Context): ComponentName =
            ComponentName(context, OstadVoiceInteractionService::class.java)

        /**
         * Checks whether Ostad is currently the device's active Default Digital Assistant
         * across RoleManager (API 29+), VoiceInteractionService.isActiveService, and Settings.Secure.
         */
        fun isActiveDefaultAssistant(context: Context): Boolean {
            if (IS_BOUND_READY) return true
            try {
                if (isActiveService(context, componentName(context))) return true
            } catch (_: Exception) {}
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    val rm = context.getSystemService(RoleManager::class.java)
                    if (rm != null && rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)) return true
                } catch (_: Exception) {}
            }
            return try {
                val raw = Settings.Secure.getString(context.contentResolver, "assistant").orEmpty()
                val active = ComponentName.unflattenFromString(raw)
                active?.packageName == context.packageName
            } catch (_: Exception) {
                false
            }
        }

        /**
         * Opens the official Android Default Digital Assistant selector.
         * Uses RoleManager.createRequestRoleIntent(ROLE_ASSISTANT) on Android 10+ when available,
         * with graceful fallback to Settings.ACTION_VOICE_INPUT_SETTINGS.
         */
        fun openDefaultAssistantSetup(activity: Activity) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                try {
                    val rm = activity.getSystemService(RoleManager::class.java)
                    if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_ASSISTANT) && !rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
                        val roleIntent = rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT)
                        @Suppress("DEPRECATION")
                        activity.startActivityForResult(roleIntent, REQ_CODE_ASSISTANT_ROLE)
                        return
                    }
                } catch (_: Exception) {}
            }
            try {
                activity.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
            } catch (_: Exception) {
                try {
                    activity.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
                } catch (_: Exception) {
                    activity.startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            }
        }

        fun getPowerStatus(context: Context): AssistantPowerStatus {
            val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val hasContacts = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
            val hasCall = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
            val hasOverlay = Settings.canDrawOverlays(context)
            val hasA11y = AgentAccessibilityService.isConnected() || isSecureServiceEnabled(
                context, "enabled_accessibility_services", AgentAccessibilityService::class.java
            )
            val hasNotif = isSecureServiceEnabled(
                context, "enabled_notification_listeners", AgentNotificationListener::class.java
            )
            return AssistantPowerStatus(
                isDefaultAssistant = isActiveDefaultAssistant(context),
                hasAccessibility = hasA11y,
                hasOverlay = hasOverlay,
                hasMic = hasMic,
                hasNotificationAccess = hasNotif,
                hasCallsAndContacts = hasContacts && hasCall
            )
        }

        private fun isSecureServiceEnabled(context: Context, key: String, cls: Class<*>): Boolean {
            val target = ComponentName(context, cls)
            return Settings.Secure.getString(context.contentResolver, key).orEmpty()
                .split(':')
                .any { ComponentName.unflattenFromString(it) == target }
        }
    }

    data class AssistantPowerStatus(
        val isDefaultAssistant: Boolean,
        val hasAccessibility: Boolean,
        val hasOverlay: Boolean,
        val hasMic: Boolean,
        val hasNotificationAccess: Boolean,
        val hasCallsAndContacts: Boolean
    ) {
        fun readyCount(): Int = listOf(
            isDefaultAssistant, hasAccessibility, hasOverlay,
            hasMic, hasNotificationAccess, hasCallsAndContacts
        ).count { it }

        fun totalCount(): Int = 6
    }

    override fun onReady() {
        super.onReady()
        IS_BOUND_READY = true
    }

    override fun onShutdown() {
        IS_BOUND_READY = false
        super.onShutdown()
    }

    override fun onLaunchVoiceAssistFromKeyguard() {
        val args = Bundle().apply { putBoolean("from_keyguard", true) }
        showSession(
            args,
            VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT
        )
    }
}
