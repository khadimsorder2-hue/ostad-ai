package com.khademul.voiceagent

import android.app.Activity
import android.app.AlertDialog
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import java.io.File

/** Saves the last crash on the device and offers to copy it on the next launch. */
class OstadApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val log = File(filesDir, "last_crash.txt")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { log.writeText(e.stackTraceToString().take(6000)) } catch (_: Exception) {}
            previous?.uncaughtException(t, e)
        }
        registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) {
                a.window.decorView.post { com.khademul.voiceagent.ui.UiPolish.press(a.window.decorView) }
                if (a is SplashActivity || !log.exists()) return
                val text = try { log.readText() } catch (_: Exception) { return }
                log.delete()
                AlertDialog.Builder(a).setTitle("আগের ক্র্যাশ রিপোর্ট").setMessage(text.take(1500))
                    .setPositiveButton("কপি করুন") { _, _ ->
                        (a.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
                            .setPrimaryClip(ClipData.newPlainText("crash", text))
                    }
                    .setNegativeButton("বন্ধ", null).show()
            }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityPostCreated(a: Activity, b: Bundle?) {
                if (a !is SplashActivity && b == null && !com.khademul.voiceagent.storage.SecurePrefs(a).reducedMotionEnabled) {
                    com.khademul.voiceagent.ui.UiPolish.enter(a)
                }
            }
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }
}
