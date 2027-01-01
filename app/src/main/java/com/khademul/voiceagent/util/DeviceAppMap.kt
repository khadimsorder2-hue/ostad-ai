package com.khademul.voiceagent.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * DeviceAppMap — পুরো ডিভাইসের প্রতিটি ইনস্টল করা অ্যাপের পূর্ণাঙ্গ ম্যাপ (ফেসবুক লাইট,
 * ইনস্টাগ্রাম লাইট, মেসেঞ্জার লাইটসহ — কোনো বাদ নেই)।
 *
 * - QUERY_ALL_PACKAGES দিয়ে সব লঞ্চেবল অ্যাপ ইনডেক্স করে (লেবেল, প্যাকেজ, লঞ্চ অ্যাক্টিভিটি,
 *   সিস্টেম/ইউজার অ্যাপ, ইনস্টল সোর্স) এবং ফাইলে ক্যাশ করে (২৪ঘ ভ্যালিড)।
 * - বাংলা + ইংরেজি + উপনাম (fb lite, insta lite, bkash...) ম্যাচিং ইঞ্জিন — ভয়েস কমান্ড
 *   "fb lite খোলো" থেকে সরাসরি অ্যাপ শনাক্ত করে।
 * - AI ব্রেনের জন্য কমপ্যাক্ট সামারি ও সার্চ API দেয় — এজেন্ট যেকোনো অ্যাপে গিয়ে কাজ করতে পারে।
 */
object DeviceAppMap {

    data class AppEntry(
        val label: String,
        val pkg: String,
        val activity: String,
        val isSystem: Boolean,
        val category: String,
        val installedAtMs: Long,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("l", label).put("p", pkg).put("a", activity)
            .put("s", if (isSystem) 1 else 0).put("c", category).put("i", installedAtMs)

        companion object {
            fun fromJson(o: JSONObject) = AppEntry(
                label = o.optString("l"), pkg = o.optString("p"), activity = o.optString("a"),
                isSystem = o.optInt("s") == 1, category = o.optString("c"), installedAtMs = o.optLong("i"),
            )
        }
    }

    /** বাংলা/ইংরেজি/উপনাম → প্যাকেজ সিগনেচার টেবিল (বাংলাদেশ-প্রথম)। লাইট ভ্যারিয়েন্ট আলাদা। */
    private val ALIASES: Map<String, List<String>> = linkedMapOf(
        "fb" to listOf("com.facebook.katana"), "ফেসবুক" to listOf("com.facebook.katana"),
        "facebook" to listOf("com.facebook.katana"),
        "fb lite" to listOf("com.facebook.lite"), "facebook lite" to listOf("com.facebook.lite"),
        "ফেসবুক লাইট" to listOf("com.facebook.lite"), "ফেব লাইট" to listOf("com.facebook.lite"),
        "messenger" to listOf("com.facebook.orca"), "msgr" to listOf("com.facebook.orca"),
        "মেসেঞ্জার" to listOf("com.facebook.orca"),
        "messenger lite" to listOf("com.facebook.mlite"), "মেসেঞ্জার লাইট" to listOf("com.facebook.mlite"),
        "instagram" to listOf("com.instagram.android"), "insta" to listOf("com.instagram.android"),
        "ইনস্টাগ্রাম" to listOf("com.instagram.android"), "ইনস্টা" to listOf("com.instagram.android"),
        "instagram lite" to listOf("com.instagram.lite"), "insta lite" to listOf("com.instagram.lite"),
        "ইনস্টাগ্রাম লাইট" to listOf("com.instagram.lite"),
        "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"), "wa" to listOf("com.whatsapp"),
        "হোয়াটসঅ্যাপ" to listOf("com.whatsapp", "com.whatsapp.w4b"), "ওয়াটসঅ্যাপ" to listOf("com.whatsapp"),
        "imo" to listOf("com.imo.android.imoim"), "ইমো" to listOf("com.imo.android.imoim"),
        "telegram" to listOf("org.telegram.messenger", "org.telegram.messenger.web"),
        "টেলিগ্রাম" to listOf("org.telegram.messenger", "org.telegram.messenger.web"),
        "tiktok" to listOf("com.zhiliaoapp.musically", "com.zhiliaoapp.musically.go"),
        "টিকটক" to listOf("com.zhiliaoapp.musically", "com.zhiliaoapp.musically.go"),
        "tiktok lite" to listOf("com.zhiliaoapp.musically.go"), "টিকটক লাইট" to listOf("com.zhiliaoapp.musically.go"),
        "youtube" to listOf("com.google.android.youtube"), "yt" to listOf("com.google.android.youtube"),
        "ইউটিউব" to listOf("com.google.android.youtube"),
        "yt shorts" to listOf("com.google.android.youtube"),
        "gmail" to listOf("com.google.android.gm"), "জিমেইল" to listOf("com.google.android.gm"),
        "মেইল" to listOf("com.google.android.gm"),
        "maps" to listOf("com.google.android.apps.maps"), "ম্যাপ" to listOf("com.google.android.apps.maps"),
        "গুগল ম্যাপ" to listOf("com.google.android.apps.maps"),
        "play store" to listOf("com.android.vending"), "প্লে স্টোর" to listOf("com.android.vending"),
        "chrome" to listOf("com.android.chrome"), "ক্রোম" to listOf("com.android.chrome"),
        "browser" to listOf("com.android.chrome", "org.mozilla.firefox"),
        "bkash" to listOf("com.bKash.customerapp"), "বিকাশ" to listOf("com.bKash.customerapp"),
        "nagad" to listOf("com.pmi.nagad"), "নগদ" to listOf("com.pmi.nagad"),
        "rocket" to listOf("com.dutchbangrohinternetbank.rocket"),
        "রকেট" to listOf("com.dutchbangrohinternetbank.rocket"),
        "upay" to listOf("com.upay.bd"), "উপায়" to listOf("com.upay.bd"),
        "cellfin" to listOf("com.robi.cellfin"), "সেলফিন" to listOf("com.robi.cellfin"),
        "pathao" to listOf("com.pathao.user"), "পাঠাও" to listOf("com.pathao.user"),
        "ubereats" to listOf("com.ubercab.eats"), "foodpanda" to listOf("com.global.foodpanda.android"),
        "ফুডপান্ডা" to listOf("com.global.foodpanda.android"),
        "daraz" to listOf("com.daraz.android"), "দারাজ" to listOf("com.daraz.android"),
        "x" to listOf("com.twitter.android"), "twitter" to listOf("com.twitter.android"),
        "টুইটার" to listOf("com.twitter.android"),
        "snapchat" to listOf("com.snapchat.android"), "স্ন্যাপচ্যাট" to listOf("com.snapchat.android"),
        "pinterest" to listOf("com.pinterest"), "পিন্টারেস্ট" to listOf("com.pinterest"),
        "linkedin" to listOf("com.linkedin.android"), "লিংকডইন" to listOf("com.linkedin.android"),
        "camera" to listOf("com.android.camera2", "com.sec.android.app.camera"),
        "ক্যামেরা" to listOf("com.android.camera2", "com.sec.android.app.camera"),
        "gpay" to listOf("com.google.android.apps.nbu.paisa.user"),
        "settings" to listOf("com.android.settings"), "সেটিংস" to listOf("com.android.settings"),
        "জেনারেল সেটিংস" to listOf("com.android.settings"),
    )

    private const val CACHE_FILE = "device_app_map.json"
    private const val CACHE_TTL_MS = 24L * 60 * 60 * 1000
    @Volatile private var memCache: List<AppEntry>? = null

    // ---------- ইনডেক্সিং ----------

    /** সব লঞ্চেবল অ্যাপের পূর্ণাঙ্গ ইনডেক্স (ক্যাশসহ)। QUERY_ALL_PACKAGES ছাড়া হলে ফিল্টার্ড লিস্ট ফেরে। */
    fun indexAll(context: Context, forceRefresh: Boolean = false): List<AppEntry> {
        memCache?.let { if (!forceRefresh) return it }
        val cache = File(context.filesDir, CACHE_FILE)
        if (!forceRefresh && cache.exists() && System.currentTimeMillis() - cache.lastModified() < CACHE_TTL_MS) {
            try {
                val arr = JSONArray(cache.readText())
                val list = List(arr.length()) { AppEntry.fromJson(arr.getJSONObject(it)) }
                if (list.isNotEmpty()) { memCache = list; return list }
            } catch (_: Exception) {}
        }
        val pm = context.packageManager
        val list = mutableListOf<AppEntry>()
        try {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val resolved = if (Build.VERSION.SDK_INT >= 33)
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
            else @Suppress("DEPRECATION") pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            val seen = HashSet<String>()
            for (ri in resolved) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (!seen.add(pkg)) continue
                val label = try { ri.loadLabel(pm)?.toString().orEmpty().ifBlank { pkg } } catch (_: Exception) { pkg }
                val sys = try { ri.activityInfo.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0 } catch (_: Exception) { false }
                val installedAt = try {
                    if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(pkg).initiatingPackageName.orEmpty()
                    else @Suppress("DEPRECATION") pm.getInstallerPackageName(pkg).orEmpty()
                } catch (_: Exception) { "" }
                list.add(
                    AppEntry(
                        label = label, pkg = pkg,
                        activity = ri.activityInfo.name ?: "",
                        isSystem = sys,
                        category = categoryOf(label, pkg),
                        installedAtMs = 0L,
                    ).let { e -> if (installedAt.isNotBlank()) e.copy(category = "${e.category}|$installedAt") else e }
                )
            }
        } catch (_: Exception) {}
        if (list.isNotEmpty()) {
            memCache = list
            try { cache.writeText(JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()) } catch (_: Exception) {}
        }
        return list
    }

    private fun categoryOf(label: String, pkg: String): String = when {
        pkg.startsWith("com.google.android.gms") -> "google-core"
        pkg.contains("facebook") -> "social"
        pkg.contains("instagram") || pkg.contains("twitter") || pkg.contains("snapchat") -> "social"
        pkg.contains("bKash") || pkg.contains("nagad") || pkg.contains("rocket") || pkg.contains("upay") -> "mfs"
        label.contains("Bank", true) || pkg.contains("bank") -> "banking"
        else -> "app"
    }

    // ---------- স্পোকেন নাম শনাক্তকরণ ----------

    private fun normalize(s: String): String = s.lowercase()
        .replace(Regex("[০-৯]")) { d -> mapOf('০' to "0", '১' to "1", '২' to "2", '৩' to "3", '৪' to "4", '৫' to "5", '৬' to "6", '৭' to "7", '৮' to "8", '৯' to "9")[d.value[0]] ?: d.value }
        .replace(Regex("[\\p{Punct}&&[^.]]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    private val FILLER = setOf(
        "খোলো", "খুলে", "খোল", "দাও", "দিয়ে", "open", "launch", "start", "go", "to", "the",
        "অ্যাপ", "app", "amar", "আমার", "এবার", "এখন", "now", "please", "চলো", "দেখাও", "show",
    )

    /**
     * ভয়েস/টেক্সট কমান্ড থেকে অ্যাপ শনাক্ত — উপনাম টেবিল → নিখুঁত লেবেল → ফাজি স্কোরিং।
     * "fb lite খোলো", "ফেসবুক লাইট খুলে দাও", "instagram lite open" — সব ধরে।
     */
    fun resolveSmart(context: Context, spoken: String): AppEntry? {
        if (spoken.isBlank()) return null
        val apps = indexAll(context)
        if (apps.isEmpty()) return null
        val norm = normalize(spoken)

        // ১) উপনাম টেবিল — লম্বা উপনাম আগে (lite ভ্যারিয়েন্ট আগে ম্যাচ হয়)
        val aliasKeys = ALIASES.keys.sortedByDescending { it.length }
        for (key in aliasKeys) {
            val k = normalize(key)
            if (norm == k || norm.startsWith("$k ") || norm.endsWith(" $k") || norm.contains(" $k ")) {
                apps.firstOrNull { it.pkg in ALIASES[key]!! }?.let { return it }
                // ইনস্টল নেই হলে এই উপনামের ফাইল তবু সেরা ম্যাচ দেখে নেই
            }
        }

        // ২) সরাসরি প্যাকেজ নাম বলা হলে
        if (norm.contains(".")) apps.firstOrNull { it.pkg.equals(norm, true) }?.let { return it }

        // ৩) লেবেল ফাজি ম্যাচ (টোকেন ওভারল্যাপ + সাবস্ট্রিং)
        val tokens = norm.split(" ").filter { it.isNotBlank() && it !in FILLER }
        if (tokens.isEmpty()) return null
        val query = tokens.joinToString(" ")
        var best: AppEntry? = null
        var bestScore = 0.0
        for (app in apps) {
            val score = matchScore(normalize(app.label), app.pkg, query, tokens, app.isSystem)
            if (score > bestScore && score >= 0.5) { bestScore = score; best = app }
        }
        return best
    }

    /** বিশুদ্ধ স্কোরিং ফাংশন (ইউনিট-টেস্টযোগ্য): লেবেল/টোকেন ওভারল্যাপ + সাবস্ট্রিং বোনাস। */
    internal fun matchScore(labelNorm: String, pkg: String, query: String, tokens: List<String>, isSystem: Boolean): Double {
        var score = 0.0
        if (labelNorm == query) score = 1.0
        else if (labelNorm.contains(query) || query.contains(labelNorm)) score = 0.85
        else {
            val lblTokens = labelNorm.split(" ").toSet()
            val overlap = tokens.count { it in lblTokens }.toDouble()
            score = if (lblTokens.isNotEmpty()) overlap / lblTokens.size else 0.0
            if (tokens.any { labelNorm.startsWith(it, 0) && it.length >= 3 }) score += 0.15
        }
        if (pkg.isNotBlank() && query.replace(" ", "").equals(pkg.replace(".", ""), true)) score = 1.0
        if (isSystem) score -= 0.05 // ইউজার অ্যাপ প্রায়োরিটি
        return score
    }

    /** স্পোকেন নাম থেকে প্যাকেজ — AppLauncher-এর জন্য কম্প্যাট ব্রিজ। */
    fun resolvePackage(context: Context, spokenName: String): String? = resolveSmart(context, spokenName)?.pkg

    /** অ্যাপ লঞ্চ (ম্যাপ থেকে)। ফেল হলে ফলব্যাক লঞ্চ ইন্টেন্ট। */
    fun launch(context: Context, spokenName: String): Boolean {
        val entry = resolveSmart(context, spokenName) ?: return false
        return try {
            val pm = context.packageManager
            val intent = pm.getLaunchIntentForPackage(entry.pkg) ?: return false
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: Exception) { false }
    }

    // ---------- AI ব্রেন কনটেক্সট ----------

    /** AI-এর জন্য পূর্ণ অ্যাপ-ম্যাপ সামারি (বাংলা) — যেকোনো অ্যাপ ব্যবহারযোগ্য। */
    fun allAppsSummaryBn(context: Context, max: Int = 150): String {
        val apps = indexAll(context)
        if (apps.isEmpty()) return "অ্যাপ ইনডেক্স খালি।"
        val userApps = apps.filter { !it.isSystem }
        val picked = (userApps + apps.filter { it.isSystem }).take(max)
        val sb = StringBuilder("ডিভাইসে ${apps.size}টি অ্যাপ ইনস্টল করা (সব ব্যবহারযোগ্য):\n")
        picked.forEach { sb.append("- ${it.label} (${it.pkg})\n") }
        if (apps.size > max) sb.append("…মোট ${apps.size}টি।\n")
        return sb.toString().trim()
    }

    /** সার্চ (সেটিংস/চিপ ইউআইয়ের জন্য)। */
    fun search(context: Context, query: String, limit: Int = 20): List<AppEntry> {
        val q = normalize(query)
        if (q.isBlank()) return emptyList()
        return indexAll(context)
            .filter { normalize(it.label).contains(q) || it.pkg.contains(q, true) }
            .sortedWith(compareBy({ it.isSystem }, { normalize(it.label).startsWith(q) == false }))
            .take(limit)
    }

    /** ফ্লোটিং প্যানেলের কুইক চিপের জন্য সেরা অ্যাপ সেট (ইউজার অ্যাপ আগে, প্রিয় নাম অগ্রাধিকার)। */
    fun quickChips(context: Context, limit: Int = 8): List<AppEntry> {
        val apps = indexAll(context)
        val priority = listOf(
            "com.facebook.lite", "com.instagram.lite", "com.google.android.youtube",
            "com.whatsapp", "com.facebook.orca", "com.facebook.katana", "com.instagram.android",
            "org.telegram.messenger", "com.bKash.customerapp", "com.pmi.nagad",
        )
        val out = mutableListOf<AppEntry>()
        priority.forEach { p -> apps.firstOrNull { it.pkg == p }?.let { out.add(it) } }
        apps.filter { !it.isSystem && it !in out }.take(limit * 2).let { out.addAll(it) }
        return out.distinctBy { it.pkg }.take(limit)
    }

    /** সেটিংসের অ্যাপ-ডিটেইল পেজ খোলা (পারমিশন/ফোর্সস্টপ ফিক্সের জন্য)। */
    fun openAppSettings(context: Context, pkg: String): Boolean = try {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        true
    } catch (_: Exception) { false }

    fun invalidateCache(context: Context) {
        memCache = null
        try { File(context.filesDir, CACHE_FILE).delete() } catch (_: Exception) {}
    }
}
