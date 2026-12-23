package com.khademul.voiceagent.util

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Environment
import android.os.StatFs

object ThermalStorageGuard {
    fun getHealthReport(context: Context): String {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tempC = (intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10.0
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val availRamMb = mi.availMem / (1024L * 1024L)
        val totalRamMb = mi.totalMem / (1024L * 1024L)
        val stat = StatFs(Environment.getDataDirectory().path)
        val freeGb = (stat.availableBlocksLong * stat.blockSizeLong) / (1024.0 * 1024.0 * 1024.0)
        val warn = buildList {
            if (tempC >= 40.0) add("ফোন গরম!")
            if (availRamMb < 250) add("RAM কম!")
            if (freeGb < 1.5) add("স্টোরেজ কম!")
        }.joinToString(" ")
        return "তাপমাত্রা: ${"%.1f".format(tempC)}°C • RAM খালি: ${availRamMb}/${totalRamMb} MB • স্টোরেজ ফ্রি: ${"%.1f".format(freeGb)} GB" +
            if (warn.isNotEmpty()) "\nসতর্কতা: $warn" else "\nডিভাইস একদম সুস্থ আছে!"
    }
}
