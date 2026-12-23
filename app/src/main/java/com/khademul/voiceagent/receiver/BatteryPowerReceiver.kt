package com.khademul.voiceagent.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.khademul.voiceagent.util.TriggerRuleEngine

class BatteryPowerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BATTERY_LOW -> TriggerRuleEngine.onBatteryLow(context)
            Intent.ACTION_POWER_CONNECTED -> TriggerRuleEngine.onPowerConnected(context)
            Intent.ACTION_POWER_DISCONNECTED -> TriggerRuleEngine.onPowerDisconnected(context)
        }
    }
}
