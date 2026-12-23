package com.khademul.voiceagent.agent

/**
 * v10.3 Honest-Completion Gate — ভুয়া "টাস্ক কমপ্লিট" বন্ধ করার পিওর-লজিক গেট।
 *
 * সমস্যা: মডেল প্রমাণ ছাড়াই DONE ঘোষণা করত (যেমন WhatsApp-এ কনটাক্ট না পেয়েও
 * "কাজ সম্পন্ন")। এই গেট টুল-আউটপুট থেকে প্রমাণ যাচাই করে:
 *  - মেসেজিং টাস্কে WHATSAPP_SEND/SEND_SMS সফল হয়েছে কিনা
 *  - সফল হলেও পাঠানো-ক্রিয়া (CLICK/PRESS_ENTER) বা স্ক্রিন-প্রমাণ আছে কিনা
 * প্রমাণ না পেলে DONE রিজেক্ট করে — এজেন্ট হয় সত্যি অবস্থা যাচাই করবে,
 * নয়তো ASK_CONFIRM করবে, নয়তো সৎ FAIL দেবে।
 */
object TaskCompletionGate {

    enum class Decision { ACCEPT, REJECT }

    /** WhatsApp / SMS / বার্তা সংক্রান্ত কমান্ড কিনা — এগুলোতে পাঠানো-প্রমাণ বাধ্যতামূলক। */
    private val MESSAGING_INTENT = Regex(
        "(?i)whatsapp|হোয়াটস|wa me|whats app|\\bsms\\b|text (him|her|them|my)|send (a )?(message|msg|sms)|" +
            "মেসেজ|বার্তা|চ্যাট|জিজ্ঞেস|jiges|jiggess|kemon acho|কেমন আছ"
    )

    /** পাঠানো-চেষ্টার প্রমাণ: টুল লাইনে WHATSAPP_SEND/SEND_SMS এর সফল এক্সিকিউশন। */
    private val SEND_ATTEMPT = Regex("(?i)(WHATSAPP_SEND|SEND_SMS)\\[(SUCCESS|EXECUTED|OK)]|WhatsApp chat opened")

    /** পাঠানো-সম্পন্নের প্রমাণ: সেন্ড-বাটন ক্লিক বা স্ক্রিনে sent বাবল। */
    private val SEND_FINALIZED = Regex(
        "(?i)CLICK\\[(SUCCESS|EXECUTED|OK)]|CLICK_AND_TYPE\\[(SUCCESS|EXECUTED|OK)]|PRESS_ENTER\\[(SUCCESS|EXECUTED|OK)]|" +
            "message sent|sent successfully|পাঠানো হয়েছে|message bubble|sms sent"
    )

    private val FAILED_TOOL = Regex("(?i)\\[(FAILED|ERROR|BLOCKED)]|ERR: |CONTACT_NOT_FOUND")

    fun requiresMessagingProof(command: String): Boolean = MESSAGING_INTENT.containsMatchIn(command)

    /**
     * DONE গ্রহণযোগ্য কিনা বিচার করে।
     * @param doneRejects আগে কতবার DONE রিজেক্ট হয়েছে (২ বারের পর সৎ FAIL বাধ্যতামূলক)
     */
    fun evaluate(
        command: String,
        toolOutputs: List<String>,
        doneRejects: Int,
        stepsExecuted: Int
    ): Pair<Decision, String> {
        val anyRealAction = toolOutputs.any { !FAILED_TOOL.containsMatchIn(it) && it.contains('[') }
        if (!requiresMessagingProof(command)) {
            // সাধারণ টাস্ক: কমপক্ষে একটি সফল অ্যাকশন না হলে খালি DONE মেনে নেওয়া যায় না
            return if (stepsExecuted >= 1 && anyRealAction) Decision.ACCEPT to ""
            else Decision.REJECT to "DONE rejected: কোনো সফল অ্যাকশনের প্রমাণ নেই। স্ক্রিন/টুল ফলাফল যাচাই করুন — কাজ সত্যিই শেষ হলে DONE দিন, নাহলে ASK_CONFIRM বা FAIL।"
        }
        // মেসেজিং টাস্ক: পাঠানো-চেষ্টা + চূড়ান্ত পাঠানো-প্রমাণ দুটোই লাগবে
        val attempted = toolOutputs.any { SEND_ATTEMPT.containsMatchIn(it) }
        val finalized = toolOutputs.any { SEND_FINALIZED.containsMatchIn(it) }
        val blocked = toolOutputs.any { it.contains("CONTACT_NOT_FOUND") || it.contains("ERR: Contact/WhatsApp missing") }
        return when {
            attempted && finalized -> Decision.ACCEPT to ""
            blocked -> Decision.REJECT to "DONE rejected: কনটাক্ট/WhatsApp পাওয়া যায়নি — এটা সফল টাস্ক নয়। ASK_CONFIRM দিয়ে ইউজারকে সঠিক নাম/নম্বর জিজ্ঞেস করুন, নাহলে সৎ FAIL দিন।"
            else -> Decision.REJECT to "DONE rejected: মেসেজ সত্যিই পাঠানো হয়েছে কিনা প্রমাণ নেই (send-button click বা sent বাবল দেখা যায়নি)। স্ক্রিন যাচাই করে পাঠান, পারফেক্ট না হলে ASK_CONFIRM/FAIL।"
        }
    }
}
