package com.khademul.voiceagent.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import com.khademul.voiceagent.service.AgentAccessibilityService
import com.khademul.voiceagent.service.UiNodeExtractor
import com.khademul.voiceagent.storage.LocalMemoryDb
import com.khademul.voiceagent.storage.SecurePrefs
import java.util.regex.Pattern

/**
 * Ostad v10.0 Zero-Token Local Intent Router.
 * Fixes v9.1 double-expense-logging bug and Android 10+ Bluetooth Settings bug,
 * and uses singleton LocalMemoryDb.
 */
object LocalIntentRouter {
    fun normalizeBanglaDigits(input: String): String {
        val bn = charArrayOf('০','১','২','৩','৪','৫','৬','৭','৮','৯')
        var out = input
        for (i in 0..9) out = out.replace(bn[i], ('0' + i))
        return out
    }

    private fun extractFirstNumber(text: String): Int? {
        val m = Pattern.compile("(\\d{1,4})").matcher(text)
        return if (m.find()) m.group(1)?.toIntOrNull() else null
    }

    private val PHONE_RE = Pattern.compile("(\\+?8801\\d{9}|0?1\\d{9}|\\d{10,14})")

    private fun extractPhone(raw: String): String? {
        val stripped = raw.replace(Regex("[\\s\\-()\\.।]"), "")
        val m = PHONE_RE.matcher(stripped)
        return if (m.find()) m.group(1) else null
    }

    private fun extractSimIndex(c: String): Int? {
        val m = Pattern.compile("(?:sim|সিম|চিপ)\\s*(?:no\\.?|নম্বর|নং)?\\s*(1|2|3|এক|দুই|তিন|one|two|three|first|second|third|প্রথম|দ্বিতীয়|তৃতীয়)").matcher(c)
        if (!m.find()) return null
        return when (m.group(1)?.lowercase()) {
            "1", "এক", "one", "first", "প্রথম" -> 0
            "2", "দুই", "two", "second", "দ্বিতীয়" -> 1
            "3", "তিন", "three", "third", "তৃতীয়" -> 2
            else -> null
        }
    }

    private val CALL_WORDS = Regex("(?i)(call|কল|dial|ডায়াল|ফোন\\s*(দাও|দিবো|দে)|phone)")
    private val SIM_RE = Regex("(?i)(sim|সিম)\\s*(no\\.?|নম্বর|নং)?\\s*(1|2|3|এক|দুই|তিন|one|two|three|first|second|third|প্রথম|দ্বিতীয়|তৃতীয়)")

    private fun tryOfflineCall(context: Context, c: String): String? {
        val callKw = CALL_WORDS.containsMatchIn(c) ||
            (c.contains("নাম্বার") || c.contains("number")) && (c.contains("দাও") || c.contains("দিবো") || c.contains("dao") || c.contains("dibo"))
        if (!callKw) return null
        val sim = extractSimIndex(c)
        val simTxt = if (sim != null) " (${ContactsHelper.simLabel(context, sim)} থেকে)" else ""
        val phone = extractPhone(c)
        if (phone != null && phone.length >= 10) {
            return if (ContactsHelper.placeCall(context, phone, sim))
                "📞 $phone-এ কল লাগাচ্ছি$simTxt — ডায়ালার খুলে দিয়েছি।"
            else "কল শুরু করা যায়নি — ডায়ালার অ্যাপটি পাওয়া যায়নি।"
        }
        val name = c
            .replace(SIM_RE, " ")
            .replace(CALL_WORDS, " ")
            .replace(Regex("(?i)(theke|থেকে|diye|দিয়ে|no\\b|number|নাম্বার|ei|এই|ta|টা|তা|tah|ke|কে|dao|dibo|দাও|দিবো|de|দে|deou|দেও)"), " ")
            .replace(Regex("\\d+"), " ").trim()
        if (name.length in 2..30) {
            return if (ContactsHelper.placeCall(context, name, sim))
                "📞 $name-কে কল লাগাচ্ছি$simTxt।"
            else null
        }
        return null
    }

    private fun tryOfflineBrowser(context: Context, c: String): String? {
        if (c.contains("search bar") || c.contains("searchbar") || c.contains("সার্চ বার") ||
            c.contains("app er") || c.contains("apps er") || c.contains("অ্যাপ") ||
            c.contains("খুলে") || c.contains("open kore") || c.contains("open korey") ||
            c.contains("app e giye") || c.contains("moddhe")) return null
        val kw = c.contains("browser") || c.contains("ব্রাউজার") || c.contains("গুগল") ||
            c.contains("google") || c.contains("search") || c.contains("সার্চ") ||
            c.contains("খোঁজ") || c.contains("খোজো") || c.contains("khojo")
        if (!kw) return null
        val query = c
            .replace(Regex("(?i)(browser|ব্রাউজার|google|গুগল|search|সার্চ|খোঁজ|খোজো|khojo|koro|করো|করুন|open|ওপেন|খোলো|খুলো|chalo|চালাও|দাও|দিবো|de|দে|e\\b|te\\b|তে|এ$)"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (query.isEmpty()) return null
        return try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=" + Uri.encode(query)))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            "🌐 ব্রাউজারে \"$query\" খুঁজে দিয়েছি (অফলাইন ফাস্ট পাথ)।"
        } catch (_: Exception) { null }
    }

    private fun tryOfflineYouTube(context: Context, c: String): String? {
        val kw = c.contains("youtube") || c.contains("ইউটিউব") || c.contains("ইউটুব") || c.contains("ইউ টিউব")
        if (!kw) return null
        val query = c
            .replace(Regex("(?i)(youtube|ইউটিউব|ইউটুব|ইউ টিউব|e\\b|te\\b|তে|এ|chalao|chalu|চালাও|চালু|খোলো|খুলো|open|ওপেন|করো|দাও|দিবো|de|দে|gaan|গান|video|ভিডিও)"), " ")
            .replace(Regex("\\s+"), " ").trim()
        return if (AppLauncher.openYouTubeSearch(context, query.ifEmpty { "Bangla trending" }))
            "▶️ ইউটিউবে \"${query.ifEmpty { "Bangla trending" }}\" খুঁজে খুলে দিয়েছি।"
        else "ইউটিউব খুলতে সমস্যা হয়েছে।"
    }

    private fun tryOfflineNetwork(context: Context, c: String): String? {
        val internetPanel: () -> Intent = {
            Intent(android.provider.Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
        }
        when {
            c.contains("wifi") || c.contains("ওয়াইফাই") || c.contains("wi-fi") || c.contains("wi fi") -> {
                val i = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) internetPanel()
                else Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(i)
                return "📶 Wi-Fi কুইক সেটিংস প্যানেল খুলে দিয়েছি — এক ট্যাপে চালু/বন্ধ করুন।"
            }
            c.contains("bluetooth") || c.contains("ব্লুটুথ") -> {
                // v10.0 Fix: always open Bluetooth settings (not Internet panel on Android 10+!)
                val i = Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(i)
                return "🔵 ব্লুটুথ সেটিংস খুলে দিয়েছি।"
            }
            (c.contains("data") || c.contains("ডেটা") || c.contains("নেট চালু") || c.contains("net on")) &&
                (c.contains("on") || c.contains("অন") || c.contains("চালু") || c.contains("off") || c.contains("বন্ধ")) -> {
                val i = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) internetPanel()
                else Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(i)
                return "📡 মোবাইল ডেটা প্যানেল খুলে দিয়েছি।"
            }
        }
        return null
    }

    private fun tryOfflineCursor(c: String): String? {
        val isCursor = c.contains("cursor") || c.contains("কার্সর") || c.contains("কারসর")
        if (!isCursor) return null
        val svc = AgentAccessibilityService.instance
            ?: return "টাচ কার্সর চালাতে অ্যাক্সেসিবিলিটি সার্ভিস চালু করুন।"
        return when {
            c.contains("double") || c.contains("ডাবল") -> {
                svc.doubleClickAtCursor()
                "👆 কার্সর পজিশনে ডাবল-ক্লিক করা হয়েছে।"
            }
            c.contains("long") || c.contains("লং") || c.contains("চেপে") -> {
                svc.longPressAtCursor()
                "👆 কার্সর পজিশনে লং-প্রেস করা হয়েছে।"
            }
            c.contains("click") || c.contains("tap") || c.contains("ক্লিক") || c.contains("ট্যাপ") -> {
                svc.clickAtCursor()
                "👆 কার্সর পজিশনে ক্লিক করা হয়েছে।"
            }
            c.contains("up") || c.contains("উপরে") || c.contains("উপর") -> {
                val steps = extractFirstNumber(c)?.coerceIn(1, 10) ?: 1
                svc.moveCursor(0f, -steps.toFloat())
                "⬆️ কার্সর উপরে সরানো হয়েছে।"
            }
            c.contains("down") || c.contains("নিচে") || c.contains("নিচ") -> {
                val steps = extractFirstNumber(c)?.coerceIn(1, 10) ?: 1
                svc.moveCursor(0f, steps.toFloat())
                "⬇️ কার্সর নিচে সরানো হয়েছে।"
            }
            c.contains("left") || c.contains("বামে") || c.contains("বাম") -> {
                val steps = extractFirstNumber(c)?.coerceIn(1, 10) ?: 1
                svc.moveCursor(-steps.toFloat(), 0f)
                "⬅️ কার্সর বামে সরানো হয়েছে।"
            }
            c.contains("right") || c.contains("ডানে") || c.contains("ডান") -> {
                val steps = extractFirstNumber(c)?.coerceIn(1, 10) ?: 1
                svc.moveCursor(steps.toFloat(), 0f)
                "➡️ কার্সর ডানে সরানো হয়েছে।"
            }
            else -> null
        }
    }

    fun tryHandleLocally(context: Context, command: String): String? {
        val raw = normalizeBanglaDigits(command.trim())

        VoiceMacroStore.tryMatchMacro(context, raw)?.let { (trigger, steps) ->
            val results = mutableListOf<String>()
            for (step in steps) {
                tryHandleStep(context, step)?.let { results.add(it) }
            }
            if (results.isNotEmpty()) {
                return "ম্যাক্রো '$trigger' সম্পন্ন:\n" + results.joinToString("\n")
            }
        }
        return tryHandleStep(context, raw)
    }

    private fun tryHandleStep(context: Context, raw: String): String? {
        val c = raw.trim().lowercase()
        val prefs = SecurePrefs(context)
        val db = LocalMemoryDb.getInstance(context)

        // Compute side-effecting helpers ONCE to prevent duplicate writes!
        val rNet = tryOfflineNetwork(context, c)
        if (rNet != null) return rNet
        val rYt = tryOfflineYouTube(context, c)
        if (rYt != null) return rYt
        val rWeb = tryOfflineBrowser(context, c)
        if (rWeb != null) return rWeb
        val rCall = tryOfflineCall(context, c)
        if (rCall != null) return rCall
        val rCur = tryOfflineCursor(c)
        if (rCur != null) return rCur

        return when {
            c == "undo" || c.contains("আগের অবস্থায়") || c.contains("রোলব্যাক") -> UndoManager.performUndo(context)
            c.contains("ওস্তাদ সাহায্য") || c == "sos" || c.contains("emergency") -> triggerSos(context)
            c == "ice" || c.contains("জরুরি তথ্য") || c.contains("রক্তের গ্রুপ") -> {
                val info = prefs.iceEmergencyInfo
                if (info.isBlank()) "ICE জরুরি তথ্য সেভ নেই। Keys ট্যাবে গিয়ে লিখে রাখুন।" else "ICE জরুরি তথ্য:\n$info"
            }

            c.contains("দ্রুত পড়ো") || c.contains("দ্রুত পড়ো") || c.contains("read faster") -> {
                prefs.readingSpeed = (prefs.readingSpeed + 0.25f).coerceAtMost(2.0f)
                "পড়ার গতি বাড়ানো হলো: ${"%.2f".format(prefs.readingSpeed)}x"
            }
            c.contains("ধীরে পড়ো") || c.contains("ধীরে পড়ো") || c.contains("read slower") -> {
                prefs.readingSpeed = (prefs.readingSpeed - 0.25f).coerceAtLeast(0.6f)
                "পড়ার গতি কমানো হলো: ${"%.2f".format(prefs.readingSpeed)}x"
            }

            c.contains("ভয়েস প্যাক") || c.contains("ভয়েস প্যাক") || c.contains("voice pack") || c.contains("offline pack") -> {
                OfflinePackManager.openTtsVoicePackDownloader(context)
                "অফলাইন ভয়েস প্যাক ডাউনলোড সেটিংস খুলে দিয়েছি।"
            }

            c.contains("ফোকাস") || c.contains("focus mode") || c.contains("deep work") -> {
                val mins = extractFirstNumber(c) ?: 45
                FocusSessionManager.startFocus(context, mins)
            }

            c.contains("ডাক্তার") || c.contains("ডক্টর") || c.contains("diagnostic") -> DiagnosticDoctor.runFullCheck(context, true)
            c.contains("হেলথ") || c.contains("তাপমাত্রা") || c.contains("স্টোরেজ") || c.contains("ram") -> ThermalStorageGuard.getHealthReport(context)
            c.contains("নোটিফিকেশন ডাইজেস্ট") || c.contains("digest") -> NotificationDigest.buildDigest()

            c.startsWith("todo add ") || c.startsWith("টুডু যোগ ") || c.startsWith("কাজ যোগ ") -> {
                val title = raw.replaceFirst(Regex("(?i)^(todo add|টুডু যোগ|কাজ যোগ)\\s+"), "").trim()
                if (title.isNotEmpty()) { db.addTodo(title); "✅ টু-ডু যোগ হয়েছে: $title" } else null
            }
            c == "todo list" || c == "todos" || c.contains("টুডু দেখাও") || c.contains("কাজের তালিকা") -> {
                val todos = db.getTodos(false)
                if (todos.isEmpty()) "কোনো পেন্ডিং টু-ডু কাজ নেই।"
                else "📋 পেন্ডিং কাজ (${todos.size}):\n" + todos.joinToString("\n") { "• #${it.id}: ${it.title}" }
            }
            c == "routine list" || c == "list routines" || c.contains("রুটিন দেখাও") || c.contains("সব রুটিন") -> {
                val routines = db.getRoutines()
                if (routines.isEmpty()) "কোনো কাস্টম রুটিন সেভ করা নেই। Studio v10 থেকে যোগ করুন।"
                else "🔁 সেভ করা রুটিন (${routines.size}):\n" + routines.joinToString("\n") { "• ${it.name}: ${it.stepsCommand}" }
            }

            c.startsWith("নোট রাখো ") || c.startsWith("save note ") || c.startsWith("note ") -> {
                val note = raw.replaceFirst(Regex("(?i)^(নোট রাখো|save note|note)\\s+"), "").trim()
                if (note.isNotEmpty()) { db.savePersonalNote(note); "নোট সেভ হয়েছে: $note" } else null
            }

            c.contains("টর্চ অন") || c.contains("torch on") || c.contains("flashlight on") -> SystemControlHelper.setTorch(context, true)
            c.contains("টর্চ অফ") || c.contains("টর্চ বন্ধ") || c.contains("torch off") || c.contains("flashlight off") -> SystemControlHelper.setTorch(context, false)
            c.contains("ঘুম মোড") || c.contains("sleep mode") -> SystemControlHelper.runMacro(context, "sleep")
            c.contains("ওয়ার্ক মোড") || c.contains("ওয়ার্ক মোড") || c.contains("work mode") -> SystemControlHelper.runMacro(context, "work")
            c.contains("পাওয়ার সেভার") || c.contains("পাওয়ার সেভার") || c.contains("battery saver") -> SystemControlHelper.runMacro(context, "saver")

            c.contains("ব্রাইটনেস") || c.contains("brightness") || c.contains("আলো") -> {
                val pct = extractFirstNumber(c) ?: when {
                    c.contains("ফুল") || c.contains("full") || c.contains("বাড়াও") || c.contains("বাড়াও") -> 100
                    c.contains("কম") || c.contains("low") || c.contains("dim") -> 20
                    else -> 50
                }
                SystemControlHelper.setBrightness(context, pct.coerceIn(5, 100))
            }
            c.contains("মিউট") || c == "mute" -> SystemControlHelper.setVolume(context, "media", 0)
            c.contains("ভলিউম") || c.contains("volume") || c.contains("সাউন্ড") -> {
                val pct = extractFirstNumber(c) ?: when {
                    c.contains("ফুল") || c.contains("full") || c.contains("বাড়াও") || c.contains("বাড়াও") -> 100
                    c.contains("কম") || c.contains("low") -> 25
                    else -> 60
                }
                SystemControlHelper.setVolume(context, "media", pct.coerceIn(0, 100))
            }

            c.contains("সাইলেন্ট অন") || c.contains("ডিএনডি অন") || c.contains("dnd on") -> SystemControlHelper.setDnd(context, true)
            c.contains("সাইলেন্ট অফ") || c.contains("ডিএনডি অফ") || c.contains("dnd off") -> SystemControlHelper.setDnd(context, false)

            (c.contains("alarm") || c.contains("অ্যালার্ম")) && c.contains(":") -> {
                val m = Pattern.compile("(\\d{1,2}):(\\d{2})").matcher(c)
                if (m.find()) {
                    val h = (m.group(1)?.toIntOrNull() ?: 7).coerceIn(0, 23)
                    val min = (m.group(2)?.toIntOrNull() ?: 0).coerceIn(0, 59)
                    SystemControlHelper.setAlarm(context, h, min, "ওস্তাদ অ্যালার্ম")
                } else null
            }
            c.contains("timer") || c.contains("টাইমার") -> {
                val n = extractFirstNumber(c) ?: 5
                val secs = if (c.contains("sec") || c.contains("সেকেন্ড")) n else n * 60
                SystemControlHelper.setTimer(context, secs, "ওস্তাদ টাইমার")
            }
            (c.contains("রিমাইন্ডার") || c.contains("reminder")) && extractFirstNumber(c) != null -> {
                val mins = (extractFirstNumber(c) ?: 10).coerceIn(1, 1440)
                val msg = raw.replace(Regex("(?i)(রিমাইন্ডার|reminder|মিনিট পর|মিনিট|min|minutes)"), "").replace(Regex("\\d+"), "").trim()
                    .ifBlank { "সময় হয়ে গেছে!" }
                SystemControlHelper.scheduleReminder(context, msg, mins)
            }

            c.contains("স্ক্রিনের নম্বর") || c.contains("screen phone") -> {
                val t = AgentAccessibilityService.instance?.let { UiNodeExtractor.extract(it.rootInActiveWindow).first }.orEmpty()
                val e = EntityDetector.detect(t)
                if (e.phone != null) {
                    context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${e.phone}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    "স্ক্রিন থেকে নম্বর পেয়েছি: ${e.phone}"
                } else "স্ক্রিনে কোনো ফোন নম্বর পাওয়া যায়নি।"
            }
            c.contains("স্ক্রিনের otp") || c.contains("otp কপি") -> {
                val t = AgentAccessibilityService.instance?.let { UiNodeExtractor.extract(it.rootInActiveWindow).first }.orEmpty()
                val e = EntityDetector.detect(t)
                if (e.otp != null) {
                    SystemControlHelper.writeClipboard(context, e.otp)
                    "OTP কপি করা হয়েছে: ${e.otp}"
                } else "স্ক্রিনে কোনো OTP পাওয়া যায়নি।"
            }

            c == "battery" || c.contains("ব্যাটারি কত") || c.contains("চার্জ কত") -> DeviceInfoHelper.getBatteryStatus(context)
            c.contains("settings info") || c.contains("সেটিংস ইনফো") -> SystemControlHelper.getSettingsInfoSummary(context)
            c.contains("ক্লিপবোর্ড পড়ো") || c.contains("ক্লিপবোর্ড পড়ো") || c.contains("read clipboard") -> SystemControlHelper.readClipboard(context)
            c.contains("পরের গান") || c == "next song" || c == "next" -> SystemControlHelper.dispatchMediaControl(context, "next")
            c.contains("আগের গান") || c == "previous song" -> SystemControlHelper.dispatchMediaControl(context, "previous")
            c == "pause" || c == "play" || c.contains("গান থামাও") || c.contains("গান চালাও") -> SystemControlHelper.dispatchMediaControl(context, "play_pause")
            c.contains("দিনের খবর") || c.contains("morning briefing") || c.contains("ব্রিফিং") -> buildDailyBriefing(context)

            c.startsWith("open ") || c.startsWith("ওপেন ") || c.startsWith("খোলো ") ||
                c.startsWith("খুলো ") || c.startsWith("launch ") || c.startsWith("লঞ্চ ") ||
                c.startsWith("ওপেন কর") || c.startsWith("খুলে দাও") || c.startsWith("খোলে দাও") ||
                c.startsWith("চালাও ") -> {
                val appName = raw
                    .replaceFirst(Regex("(?i)^(open|launch|ওপেন|লঞ্চ|খোলো|খুলো|খুলে দাও|খোলে দাও|ওপেন করো|ওপেন কর|চালাও)\\s*"), "")
                    .replace(Regex("(?i)\\s*(app|অ্যাপ|please|একটু)$"), "")
                    .trim()
                if (appName.isNotEmpty() && AppLauncher.launchApp(context, appName)) "$appName খুলে দিয়েছি (অফলাইন)।" else null
            }
            c.startsWith("call ") || c.startsWith("কল ") -> {
                val target = raw.replaceFirst(Regex("(?i)^(call|কল)\\s+"), "").trim()
                if (target.isNotEmpty() && ContactsHelper.placeCall(context, target)) "$target-কে কল লাগাচ্ছি (অফলাইন)।" else null
            }
            else -> {
                // v10.0 Fix: compute ExpenseTracker and OfflineCalcEngine ONCE (fixes double expense logging!)
                ExpenseTracker.tryLogOrQuery(context, raw) ?: OfflineCalcEngine.tryHandle(raw)
            }
        }
    }

    fun buildDailyBriefing(context: Context): String {
        val db = LocalMemoryDb.getInstance(context)
        val bat = DeviceInfoHelper.getBatteryStatus(context)
        val exp = db.getExpenseSummary().lines().firstOrNull().orEmpty()
        val digest = NotificationDigest.buildDigest()
        return "আজকের ব্রিফিং:\n• $bat\n• $exp\n• $digest"
    }

    private fun triggerSos(context: Context): String {
        val contact = SecurePrefs(context).sosContact
        return if (contact.isBlank()) {
            "SOS কন্ট্যাক্ট সেট করা নেই! Keys ট্যাবে গিয়ে নাম বা নম্বর দিন।"
        } else {
            val ok = ContactsHelper.placeCall(context, contact)
            ContactsHelper.sendSms(context, contact, "জরুরি সাহায্য দরকার! আমি ওস্তাদ থেকে SOS পাঠালাম।")
            if (ok) "জরুরি SOS কল ও SMS পাঠানো হয়েছে: $contact" else "SOS SMS পাঠানো হয়েছে: $contact"
        }
    }
}
