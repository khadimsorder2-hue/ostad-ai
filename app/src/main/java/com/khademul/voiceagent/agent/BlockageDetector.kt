package com.khademul.voiceagent.agent

/**
 * v10.4 Blockage Detector — যেকোনো অ্যাপের স্ক্রিন-টেক্সট থেকে ব্যর্থতা/ব্লকেজ
 * প্যাটার্ন শনাক্ত করে (v10.3-এর WhatsApp-কনটাক্ট-না-পাওয়া ধরনের সমস্যার
 * সার্বজনীন সংস্করণ)। ধরা পড়লে এজেন্টের ব্রেনে স্পষ্ট নির্দেশনা যায়:
 * "সফল ভাবো না — ইউজারকে জিজ্ঞেস করো বা সৎ FAIL দাও"।
 *
 * পিওর-লজিক: Android ডিপেন্ডেন্সি নেই, ইউনিট-টেস্টেবল।
 */
object BlockageDetector {

    data class Blockage(val matched: String, val hint: String, val signature: String)

    /** স্ক্রিনে যে ব্যর্থতা-বার্তাগুলো "কাজ এগোচ্ছে না" নির্দিষ্টভাবে বোঝায়। */
    private val PATTERNS = listOf(
        "no contacts found" to "কনটাক্ট তালিকায় এই নাম নেই",
        "no results" to "কোনো ফলাফল নেই",
        "no results found" to "কোনো ফলাফল নেই",
        "not found" to "পাওয়া যায়নি",
        "couldn't find" to "খুঁজে পাওয়া যায়নি",
        "can't find" to "খুঁজে পাওয়া যায়নি",
        "no match" to "মিল পাওয়া যায়নি",
        "nothing found" to "কিছু পাওয়া যায়নি",
        "no matching files" to "কোনো ফাইল মেলেনি",
        "no data" to "কোনো ডেটা নেই",
        "something went wrong" to "অ্যাপে সমস্যা হচ্ছে",
        "error occurred" to "অ্যাপে এরর",
        "failed to load" to "লোড ব্যর্থ",
        "couldn't load" to "লোড ব্যর্থ",
        "could not load" to "লোড ব্যর্থ",
        "couldn't connect" to "সংযোগ ব্যর্থ",
        "could not connect" to "সংযোগ ব্যর্থ",
        "no internet connection" to "অ্যাপ ইন্টারনেট পাচ্ছে না",
        "you are offline" to "অ্যাপ অফলাইন দেখাচ্ছে",
        "try again" to "অ্যাপ 'আবার চেষ্টা করুন' দেখাচ্ছে",
        "unavailable" to "কনটেন্ট/সার্ভিস অপ্রাপ্য",
        "permission denied" to "অ্যাপে পারমিশন ব্লক",
        "access denied" to "অ্যাক্সেস ব্লক",
        "sign in required" to "সাইন-ইন দরকার",
        "please sign in" to "সাইন-ইন দরকার",
        "storage full" to "স্টোরেজ পূর্ণ",
        "insufficient storage" to "স্টোরেজ পূর্ণ",
        "invalid username" to "ভুল ইউজারনেম/নম্বর",
        "invalid number" to "ভুল নম্বর",
        "পাওয়া যায়নি" to "পাওয়া যায়নি",
        "খুঁজে পাওয়া যায়নি" to "খুঁজে পাওয়া যায়নি",
        "কিছু পাওয়া যায়নি" to "কিছু পাওয়া যায়নি",
        "কোনো ফলাফল" to "কোনো ফলাফল নেই",
        "ব্যর্থ হয়েছে" to "ব্যর্থ হয়েছে",
        "সংযোগ দিন" to "সংযোগ দরকার"
    )

    /**
     * স্ক্রিন-টেক্সটে প্রথম মিলিত ব্লকেজ দেয় (কেস-অসংবেদনশীল)।
     * নির্দিষ্ট বার্তা আগে মিলবে (লম্বা প্যাটার্ন আগে রাখা), যাতে "no results"
     * "no results found"-কে আগে গিলে না নেয়।
     */
    fun detect(screenText: String): Blockage? {
        if (screenText.isBlank()) return null
        val lower = screenText.lowercase()
        for ((pattern, meaning) in PATTERNS.sortedByDescending { it.first.length }) {
            val idx = lower.indexOf(pattern)
            if (idx >= 0) {
                val context = screenText.drop(idx.coerceAtMost(screenText.length)).take(80).replace('\n', ' ')
                return Blockage(
                    matched = "$meaning (\"${context.take(60)}\")",
                    hint = "BLOCKAGE_DETECTED: screen says \"$context\" — this step has NOT succeeded. Do NOT continue as if successful: retry a different approach, ASK_CONFIRM the user, or FAIL honestly with this exact blocker.",
                    signature = pattern
                )
            }
        }
        return null
    }
}
