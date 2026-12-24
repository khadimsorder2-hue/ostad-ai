package com.khademul.voiceagent.agent

/**
 * Ostad v10.5 Honest Final Report Builder — কাঠামোবদ্ধ সৎ রেজাল্ট-রিপোর্ট (OpenAI/OpenAdapt স্কিমা সিন্থেসিস)।
 *
 * ইউজারের অভিযোগ ছিল: "task complete dekhay amak kichui boley nah" — অর্থাৎ শেষে কী হলো,
 * কী প্রমাণ পাওয়া গেলো, কোথায় আটকালো, এখন কী করা উচিত — কিছুই বলা হয় না।
 *
 * প্রতিটি টার্মিনাল-পাথ (DONE / FAIL / TIMEOUT / INCOMPLETE / HARD_STOP) এই বিল্ডার দিয়ে যাবে।
 * স্কিমা: [ফলাফল] + [যতদূর হয়েছে] + [প্রমাণ] + [বাধা] + [পরের ধাপ] — সংক্ষিপ্ত, TTS-বান্ধব (≤৩ বাক্য)।
 */
object HonestReportBuilder {

    private const val BASE_CAP = 180
    private const val BLOCKER_CAP = 150
    private const val EVIDENCE_CAP = 110
    private const val MILESTONE_CAP = 70

    /** DONE-পাথ: ফলাফল + যাচাইকৃত প্রমাণ (প্রমাণ না থাকলে শুধু ফলাফল — বানানো হয় না)। */
    fun buildDone(baseSummary: String, evidence: String, stepsUsed: Int): String {
        val base = baseSummary.trim().take(BASE_CAP).ifBlank { "কাজ সম্পন্ন হয়েছে।" }
        val ev = evidence.trim().take(EVIDENCE_CAP)
        val sb = StringBuilder("✅ ")
        sb.append(base)
        if (ev.isNotEmpty()) sb.append(" প্রমাণ: ").append(ev).append('.')
        if (stepsUsed > 6) sb.append(" (").append(stepsUsed).append(" ধাপ)")
        return sb.toString()
    }

    /**
     * ব্যর্থ/অসম্পূর্ণ-পাথ: কী হয়নি + যতদূর হয়েছে + বাধা + পরের ধাপ।
     * @param milestones যাচাইকৃত অগ্রগতির মাইলফলক (খালি হলে "কোনো অগ্রগতি নেই" — বানানো হয় না)
     */
    fun buildFailure(
        baseSummary: String,
        blocker: String,
        milestones: List<String>,
        stepsUsed: Int,
        stepsBudget: Int,
        questionsAsked: Int
    ): String {
        val sb = StringBuilder("কাজটি শেষ হয়নি। ")
        sb.append(baseSummary.trim().take(BASE_CAP))

        val ms = milestones.filter { it.isNotBlank() }
        if (ms.isEmpty()) {
            sb.append(" এতদূরে কোনো যাচাইকৃত অগ্রগতি হয়নি।")
        } else {
            val head = ms.first().take(MILESTONE_CAP)
            val rest = if (ms.size > 1) " (+${ms.size - 1}টি আরও ধাপ)" else ""
            sb.append(" এতদূরে: ").append(head).append(rest).append('.')
        }

        val bl = blocker.trim().take(BLOCKER_CAP)
        if (bl.isNotEmpty()) sb.append(" বাধা: ").append(bl).append('.')

        sb.append(" পরের ধাপ: ").append(nextStepHint(blocker, stepsUsed, stepsBudget, questionsAsked))
        return sb.toString()
    }

    /** বাধা থেকে এক-লাইনের বাস্তব পরামর্শ (generix টেমপ্লেট নয় — বাধা-ভিত্তিক)। */
    fun nextStepHint(blocker: String, stepsUsed: Int, stepsBudget: Int, questionsAsked: Int): String = when {
        blocker.contains("Accessibility", ignoreCase = true) ->
            "Permission Center থেকে Accessibility চালু করে আবার বলুন।"
        blocker.contains("permission", ignoreCase = true) || blocker.contains("অনুমতি", ignoreCase = true) ->
            "দরকারি অনুমতি চালু করে আবার বলুন।"
        blocker.contains("CONTACT_NOT_FOUND", ignoreCase = true) ||
            blocker.contains("কনট্যাক্ট", ignoreCase = true) ||
            blocker.contains("contact", ignoreCase = true) ->
            "সঠিক নাম বা নম্বর বলে দিন — সেটা দিয়ে আবার চেষ্টা করব।"
        blocker.contains("answer", ignoreCase = true) || blocker.contains("উত্তর", ignoreCase = true) ->
            "আমার প্রশ্নের উত্তর দিয়ে আবার কমান্ড দিন।"
        stepsUsed >= stepsBudget - 2 ->
            "আবার কমান্ড দিলে এখনকার জায়গা থেকে চেকপয়েন্ট ধরে চালাব।"
        questionsAsked > 0 ->
            "আমার জিজ্ঞেসা করা তথ্যটা দিলে কাজটা সম্ভব হবে।"
        else -> "ব্লকারটি ঠিক করে আবার বললে চেষ্টা করব।"
    }
}
