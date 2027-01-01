package com.khademul.voiceagent.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import java.net.URLEncoder

object AppLauncher {
    private val ALIASES = mapOf(
        "brave" to "com.brave.browser", "ব্রেভ" to "com.brave.browser",
        "chrome" to "com.android.chrome", "ক্রোম" to "com.android.chrome",
        "firefox" to "org.mozilla.firefox",
        "whatsapp" to "com.whatsapp", "হোয়াটসঅ্যাপ" to "com.whatsapp", "হোয়াটসঅ্যাপ" to "com.whatsapp",
        "telegram" to "org.telegram.messenger", "টেলিগ্রাম" to "org.telegram.messenger",
        "messenger" to "com.facebook.orca", "মেসেঞ্জার" to "com.facebook.orca",
        "fb" to "com.facebook.katana", "facebook" to "com.facebook.katana", "ফেসবুক" to "com.facebook.katana",
        "instagram" to "com.instagram.android", "insta" to "com.instagram.android", "ইনস্টাগ্রাম" to "com.instagram.android",
        "gallery" to "com.google.android.apps.photos", "গ্যালারি" to "com.google.android.apps.photos",
        "playstore" to "com.android.vending", "play store" to "com.android.vending", "প্লে স্টোর" to "com.android.vending",
        "youtube" to "com.google.android.youtube", "ইউটিউব" to "com.google.android.youtube",
        "settings" to "com.android.settings", "সেটিংস" to "com.android.settings",
        "camera" to "com.android.camera", "ক্যামেরা" to "com.android.camera",
        "messages" to "com.google.android.apps.messaging", "মেসেজ" to "com.google.android.apps.messaging",
        "google" to "com.google.android.googlequicksearchbox", "গুগল" to "com.google.android.googlequicksearchbox",
        "maps" to "com.google.android.apps.maps", "ম্যাপ" to "com.google.android.apps.maps", "গুগল ম্যাপ" to "com.google.android.apps.maps",
        "gmail" to "com.google.android.gm", "জিমেইল" to "com.google.android.gm", "ইমেইল" to "com.google.android.gm",
        "clock" to "com.google.android.deskclock", "ঘড়ি" to "com.google.android.deskclock",
        "calculator" to "com.google.android.calculator", "ক্যালকুলেটর" to "com.google.android.calculator",
        "calendar" to "com.google.android.calendar", "ক্যালেন্ডার" to "com.google.android.calendar",
        "contacts" to "com.google.android.contacts", "কনট্যাক্ট" to "com.google.android.contacts",
        "files" to "com.google.android.apps.nbu.files", "ফাইল" to "com.google.android.apps.nbu.files"
    )

    fun listInstalledAppNames(context: Context, max: Int = 80): String {
        val apps = DeviceAppMap.indexAll(context)
        if (apps.isNotEmpty()) return apps.take(max).map { it.label }.sorted().joinToString(", ")
        val pm = context.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .mapNotNull { it.loadLabel(pm)?.toString()?.trim() }.distinct().sorted().take(max).joinToString(", ")
    }

    fun getAllAppsInfoDetailed(context: Context, max: Int = 100): String {
        val apps = DeviceAppMap.indexAll(context)
        if (apps.isNotEmpty()) return apps.take(max).joinToString(" | ") { "${it.label} (${it.pkg})" }
        val pm = context.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .distinctBy { it.activityInfo.packageName }.take(max).joinToString(" | ") { ri ->
                val pkg = ri.activityInfo.packageName
                val ver = try { pm.getPackageInfo(pkg, 0).versionName.orEmpty() } catch (_: Exception) { "?" }
                "${ri.loadLabel(pm)} ($pkg v$ver)"
            }
    }

    fun resolvePackage(context: Context, spokenName: String): String? {
        val pm = context.packageManager; val norm = spokenName.trim().lowercase()
        if (norm.isEmpty()) return null
        // ডিভাইস অ্যাপ-ম্যাপ ইঞ্জিন (লাইট ভ্যারিয়েন্ট + বাংলা উপনাম + ফাজি) আগে — খালি হলে পুরনো পথ
        DeviceAppMap.resolvePackage(context, spokenName)?.let { return it }
        ALIASES[norm]?.let { if (isInstalled(pm, it)) return it }
        if (norm.contains(".") && isInstalled(pm, norm)) return norm
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        return (apps.firstOrNull { it.loadLabel(pm).toString().trim().lowercase() == norm }
            ?: apps.firstOrNull { it.loadLabel(pm).toString().trim().lowercase().contains(norm) })?.activityInfo?.packageName
    }

    fun launchExact(context: Context, spokenName: String): Boolean {
        val norm = spokenName.trim().lowercase()
        if (ALIASES.containsKey(norm)) return launchApp(context, norm)
        val pm = context.packageManager
        val pkg = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .firstOrNull { it.loadLabel(pm).toString().trim().lowercase() == norm }?.activityInfo?.packageName
        return pkg != null && startPkg(context, pkg)
    }

    fun launchApp(context: Context, spokenName: String): Boolean {
        val norm = spokenName.trim().lowercase()
        if (norm == "gallery" || norm == "গ্যালারি") {
            for (pkg in listOf("com.sec.android.gallery3d", "com.miui.gallery", "com.coloros.gallery3d", "com.google.android.apps.photos", "com.android.gallery3d")) {
                if (startPkg(context, pkg)) return true
            }
        }
        DeviceAppMap.launch(context, spokenName).let { if (it) return true }
        return resolvePackage(context, spokenName)?.let { startPkg(context, it) } ?: false
    }

    fun openUrl(context: Context, rawUrl: String, preferredApp: String = ""): Boolean {
        val url = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) rawUrl else "https://$rawUrl"
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            if (preferredApp.isNotBlank()) resolvePackage(context, preferredApp)?.let { intent.setPackage(it) }
            context.startActivity(intent); true
        } catch (_: Exception) { false }
    }

    fun openYouTubeSearch(context: Context, query: String): Boolean {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        return openUrl(context, "https://www.youtube.com/results?search_query=$q", "youtube")
            || openUrl(context, "https://www.youtube.com/results?search_query=$q")
    }

    fun openPlayStoreSearch(context: Context, query: String): Boolean = try {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=$q")).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); setPackage("com.android.vending") })
        true
    } catch (_: Exception) { openUrl(context, "https://play.google.com/store/search?q=$query") }

    fun openWhatsAppChatWithMessage(context: Context, phoneOrName: String, message: String): Boolean {
        val raw = if (phoneOrName.any { it.isDigit() }) phoneOrName else ContactsHelper.findPhoneNumber(context, phoneOrName) ?: return false
        var digits = raw.filter { it.isDigit() }
        if (digits.startsWith("01") && digits.length == 11) digits = "88$digits"
        return try {
            val enc = URLEncoder.encode(message, "UTF-8")
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$digits&text=$enc")).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); setPackage("com.whatsapp") })
            true
        } catch (_: Exception) { false }
    }

    fun shareText(context: Context, text: String): Boolean = try {
        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
        context.startActivity(Intent.createChooser(send, "Share via ওস্তাদ").apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        true
    } catch (_: Exception) { false }

    private fun startPkg(context: Context, pkg: String): Boolean = try {
        val l = context.packageManager.getLaunchIntentForPackage(pkg) ?: return false
        l.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        context.startActivity(l); true
    } catch (_: Exception) { false }

    private fun isInstalled(pm: PackageManager, pkg: String): Boolean = try { pm.getLaunchIntentForPackage(pkg) != null } catch (_: Exception) { false }

    fun openMapsNavigation(context: Context, destination: String): Boolean {
        val clean = destination.trim()
        if (clean.isEmpty()) return false
        val enc = URLEncoder.encode(clean, "UTF-8")
        return try {
            val nav = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=$enc")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                setPackage("com.google.android.apps.maps")
            }
            context.startActivity(nav)
            true
        } catch (_: Exception) {
            try {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=$enc")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            } catch (_: Exception) { false }
        }
    }

    fun composeEmail(context: Context, recipient: String, subject: String, body: String): Boolean {
        return try {
            val uri = Uri.parse("mailto:${Uri.encode(recipient.trim())}")
            val intent = Intent(Intent.ACTION_SENDTO, uri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (subject.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
                if (body.isNotBlank()) putExtra(Intent.EXTRA_TEXT, body)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) { false }
    }
}
