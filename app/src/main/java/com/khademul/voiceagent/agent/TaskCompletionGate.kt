package com.khademul.voiceagent.agent

/**
 * v10.4 Honest-Completion Gate — ভুয়া "টাস্ক কমপ্লিট" বন্ধ করার পিওর-লজিক গেট।
 * (v10.3-এ শুধু মেসেজিং ছিল; v10.4-এ সব টাস্ক-ক্যাটাগরিতে সাধারণীকৃত।)
 *
 * মডেলের DONE ঘোষণা টুল-আউটপুট থেকে প্রমাণ যাচাই না করে গ্রহণ হয় না।
 * প্রতিটি ক্যাটাগরির নিয়ম:
 *  - চেষ্টার প্রমাণ (attempt): সঠিক টুল সফলভাবে চালানো হয়েছে
 *  - চূড়ান্তকরণের প্রমাণ (finalize): পাঠানো/চালু করার শেষ ক্রিয়া (যেখানে দরকার)
 *  - ব্লকেজ (blocked): টুল স্পষ্টভাবে ব্যর্থ — ASK_CONFIRM/সৎ FAIL নির্দেশনা
 * প্রমাণ না পেলে DONE রিজেক্ট — এজেন্ট হয় যাচাই করবে, নয়তো সৎ FAIL দেবে।
 */
object TaskCompletionGate {

    enum class Decision { ACCEPT, REJECT }

    /** কমান্ড অনুযায়ী টাস্কের ধরন — যাচাই-নিয়ম এখান থেকে বেছে নেওয়া হয়। */
    enum class TaskCategory {
        MESSAGING, CALL, EMAIL, FILE_OPERATION, REMINDER_ALARM,
        SYSTEM_SETTING, NAVIGATION, MEDIA, APP_OPEN, SEARCH_RESEARCH, GENERIC
    }

    private val MESSAGING_INTENT = Regex(
        "(?i)whatsapp|হোয়াটস|wa me|whats app|\\bsms\\b|text (him|her|them|my)|send (a )?(message|msg|sms)|" +
            "মেসেজ|বার্তা|চ্যাট|জিজ্ঞেস|jiges|jiggess|kemon acho|কেমন আছ"
    )
    private val CALL_INTENT = Regex("(?i)\\bcall\\b|dial|ফোন ?কর|কল ?কর|ডাকো|phone (him|her|them)")
    private val EMAIL_INTENT = Regex("(?i)\\bemail\\b|\\bmail\\b|মেইল")
    private val FILE_INTENT = Regex(
        "(?i)download|\\bfile\\b|folder|\\bpdf\\b|সেভ|ফাইল|ফোল্ডার|ডাউনলোড|save (this|the|it|photo|image|picture)"
    )
    private val REMINDER_INTENT = Regex(
        "(?i)reminder|\\balarm\\b|\\btimer\\b|calendar|রিমাইন্ডার|অ্যালার্ম|টাইমার|ক্যালেন্ডার|মনে করাই"
    )
    private val SETTING_INTENT = Regex(
        "(?i)volume|brightness|torch|flashlight|\\bdnd\\b|do not disturb|ভলিউম|শব্দ|ব্রাইটনেস|আলো|টর্চ|বাতি"
    )
    private val NAVIGATION_INTENT = Regex("(?i)navigate|navigation|\\bmaps\\b|route|direction|ম্যাপ|রাস্তা|দিক")
    private val MEDIA_INTENT = Regex(
        "(?i)\\bplay\\b|\\bpause\\b|next (song|track)|previous (song|track)|music|bajao|bajay|bajao|বাজাও|বাজাই|গান চালাও|গান শুন"
    )
    private val APP_OPEN_INTENT = Regex("(?i)\\bopen\\b|\\blaunch\\b|\\bstart\\b.*app|kholo|kholun|খোলো|খুলো|খোল|চালু ?কর")
    private val SEARCH_INTENT = Regex(
        "(?i)\\bsearch\\b|\\bfind\\b|youtube|google|play ?store|khonjo|khujje|খোঁজ|খুঁজ|ভিডিও|video|gaan|গান|রিসার্চ|research|dekhe dekho|দেখাও"
    )

    private val SUCCESS_STATUS = Regex("\\[(SUCCESS|EXECUTED|OK)]")
    private val FAILED_TOOL = Regex("(?i)\\[(FAILED|ERROR|BLOCKED)]|ERR: |CONTACT_NOT_FOUND")

    // ── প্রতি-ক্যাটাগরি প্রমাণ-রেগেক্স (আসল টুল-আউটপুট ফরম্যাট অনুযায়ী) ──
    private val SEND_ATTEMPT = Regex("(?i)(WHATSAPP_SEND|SEND_SMS)\\[(SUCCESS|EXECUTED|OK)]|WhatsApp chat opened")
    private val SEND_FINALIZED = Regex(
        "(?i)CLICK\\[(SUCCESS|EXECUTED|OK)]|CLICK_AND_TYPE\\[(SUCCESS|EXECUTED|OK)]|PRESS_ENTER\\[(SUCCESS|EXECUTED|OK)]|" +
            "message sent|sent successfully|পাঠানো হয়েছে|message bubble|sms sent"
    )
    private val CALL_ATTEMPT = Regex("(?i)CALL\\[(SUCCESS|EXECUTED|OK)]|Dialing|Calling now|কল করা হচ্ছে")
    private val EMAIL_ATTEMPT = Regex("(?i)COMPOSE_EMAIL\\[(SUCCESS|EXECUTED|OK)]|Email draft opened|draft opened for")
    private val EMAIL_FINALIZED = Regex("(?i)CLICK\\[(SUCCESS|EXECUTED|OK)]|PRESS_ENTER\\[(SUCCESS|EXECUTED|OK)]|sent successfully|message sent|পাঠানো হয়েছে")
    private val FILE_ATTEMPT = Regex("(?i)ডাউনলোড শুরু|Download started|Downloads/Ostad|Folder created|folder created|saved|Copied .* to|found \\d+ file|SEARCH_FILES\\[(SUCCESS|EXECUTED|OK)]|DOWNLOAD_FILE\\[(SUCCESS|EXECUTED|OK)]")
    private val REMINDER_ATTEMPT = Regex("(?i)Reminder set|Alarm set|Timer set|Event added|SET_(REMINDER|ALARM|TIMER)\\[(SUCCESS|EXECUTED|OK)]|ADD_CALENDAR\\[(SUCCESS|EXECUTED|OK)]")
    private val SETTING_ATTEMPT = Regex("(?i)Brightness set to|volume \\d+%|DND (ON|OFF)|Flashlight (ON|OFF)|SET_(BRIGHTNESS|VOLUME|TORCH|DND)\\[(SUCCESS|EXECUTED|OK)]")
    private val NAVIGATION_ATTEMPT = Regex("(?i)MAPS_NAVIGATE\\[(SUCCESS|EXECUTED|OK)]|Maps navigation opened|Navigating to")
    private val APP_OPEN_ATTEMPT = Regex("(?i)OPEN_APP\\[(SUCCESS|EXECUTED|OK)]|Opened [A-Za-z]")
    private val SEARCH_ATTEMPT = Regex("(?i)(YOUTUBE_SEARCH|WEB_RESEARCH|OPEN_URL|PLAYSTORE_SEARCH)\\[(SUCCESS|EXECUTED|OK)]|SOURCES:|WEB_DATA\\[|search opened|OPEN_APP\\[(SUCCESS|EXECUTED|OK)]|Opened [A-Za-z]")

    private val GENERIC_BLOCKED = Regex(
        "(?i)No results found|No matching files|No web results|not found|couldn't find|No contacts|Something went wrong|ERR: (No email app|Maps unavailable|App not found)|CONTACT_NOT_FOUND"
    )

    fun classify(command: String): TaskCategory = when {
        MESSAGING_INTENT.containsMatchIn(command) -> TaskCategory.MESSAGING
        CALL_INTENT.containsMatchIn(command) -> TaskCategory.CALL
        EMAIL_INTENT.containsMatchIn(command) -> TaskCategory.EMAIL
        FILE_INTENT.containsMatchIn(command) -> TaskCategory.FILE_OPERATION
        REMINDER_INTENT.containsMatchIn(command) -> TaskCategory.REMINDER_ALARM
        SETTING_INTENT.containsMatchIn(command) -> TaskCategory.SYSTEM_SETTING
        NAVIGATION_INTENT.containsMatchIn(command) -> TaskCategory.NAVIGATION
        MEDIA_INTENT.containsMatchIn(command) -> TaskCategory.MEDIA
        APP_OPEN_INTENT.containsMatchIn(command) -> TaskCategory.APP_OPEN
        SEARCH_INTENT.containsMatchIn(command) -> TaskCategory.SEARCH_RESEARCH
        else -> TaskCategory.GENERIC
    }

    /** কোনো কমান্ডে মেসেজ পাঠানো-প্রমাণ বাধ্যতামূলক কিনা (পুরনো API, টেস্ট-সামঞ্জস্য)। */
    fun requiresMessagingProof(command: String): Boolean = classify(command) == TaskCategory.MESSAGING

    private fun anyMatch(toolOutputs: List<String>, re: Regex): Boolean = toolOutputs.any { re.containsMatchIn(it) }
    private fun lastMatch(toolOutputs: List<String>, re: Regex): Int = toolOutputs.indexOfLast { re.containsMatchIn(it) }

    /**
     * DONE গ্রহণযোগ্য কিনা বিচার করে।
     * @param doneRejects আগে কতবার DONE রিজেক্ট হয়েছে (২ বারের পর সৎ FAIL বাধ্যতামূলক)
     */
    fun evaluate(
        command: String,
        toolOutputs: List<String>,
        doneRejects: Int,
        stepsExecuted: Int
    ): Pair<Decision, String> = evaluate(command, toolOutputs, doneRejects, stepsExecuted, foregroundPkg = "")

    /** foregroundPkg: বর্তমান ফোরগ্রাউন্ড অ্যাপের প্যাকেজ (যাচাইয়ে বাড়তি প্রমাণ)। */
    fun evaluate(
        command: String,
        toolOutputs: List<String>,
        doneRejects: Int,
        stepsExecuted: Int,
        foregroundPkg: String
    ): Pair<Decision, String> {
        val anyRealAction = toolOutputs.any { !FAILED_TOOL.containsMatchIn(it) && (it.contains('[') || SUCCESS_STATUS.containsMatchIn(it)) }
        val blockedSomewhere = anyMatch(toolOutputs, GENERIC_BLOCKED)

        val category = classify(command)
        val (attempt, finalize) = when (category) {
            TaskCategory.MESSAGING -> SEND_ATTEMPT to SEND_FINALIZED
            TaskCategory.CALL -> CALL_ATTEMPT to null
            TaskCategory.EMAIL -> EMAIL_ATTEMPT to EMAIL_FINALIZED
            TaskCategory.FILE_OPERATION -> FILE_ATTEMPT to null
            TaskCategory.REMINDER_ALARM -> REMINDER_ATTEMPT to null
            TaskCategory.SYSTEM_SETTING -> SETTING_ATTEMPT to null
            TaskCategory.NAVIGATION -> NAVIGATION_ATTEMPT to null
            TaskCategory.MEDIA -> Regex("(?i)MEDIA_CONTROL\\[(SUCCESS|EXECUTED|OK)]|Playing|Paused|YOUTUBE_SEARCH\\[(SUCCESS|EXECUTED|OK)]|OPEN_APP\\[(SUCCESS|EXECUTED|OK)]") to null
            TaskCategory.APP_OPEN -> APP_OPEN_ATTEMPT to null
            TaskCategory.SEARCH_RESEARCH -> SEARCH_ATTEMPT to null
            TaskCategory.GENERIC -> null to null
        }

        // শেষ সফল-প্রমাণ কোন লাইনে, শেষ ব্লকেজ কোন লাইনে — ব্লকেজ পরে হলে সফলতা বাতিল
        val lastSuccessIdx = if (attempt == null) {
            toolOutputs.indexOfLast { SUCCESS_STATUS.containsMatchIn(it) && !FAILED_TOOL.containsMatchIn(it) }
        } else maxOf(lastMatch(toolOutputs, attempt), if (finalize != null) lastMatch(toolOutputs, finalize) else -1)
        val lastBlockedIdx = lastMatch(toolOutputs, GENERIC_BLOCKED)
        val successVetoedByLaterBlockage = lastBlockedIdx >= 0 && lastBlockedIdx > lastSuccessIdx

        val attempted = attempt != null && lastMatch(toolOutputs, attempt) >= 0
        val finalized = finalize == null || lastMatch(toolOutputs, finalize) >= 0

        return when {
            attempt == null && stepsExecuted >= 1 && anyRealAction && !successVetoedByLaterBlockage ->
                Decision.ACCEPT to ""
            attempted && finalized && !successVetoedByLaterBlockage ->
                Decision.ACCEPT to ""
            successVetoedByLaterBlockage || blockedSomewhere -> Decision.REJECT to
                "DONE rejected: টুল/স্ক্রিন স্পষ্টভাবে ব্যর্থ দেখাচ্ছে — এটা সফল টাস্ক নয়। ASK_CONFIRM দিয়ে ইউজারকে জিজ্ঞেস করুন (সঠিক নাম/নম্বর/কোয়েরি), নাহলে সৎ FAIL দিন।"
            attempted && !finalized -> Decision.REJECT to
                "DONE rejected: কাজের শেষ ক্রিয়ার প্রমাণ নেই (যেমন send-button click)। স্ক্রিন যাচাই করে চূড়ান্ত করুন, পারফেক্ট না হলে ASK_CONFIRM/FAIL।"
            else -> if (attempt == null)
                Decision.REJECT to "DONE rejected: কোনো সফল অ্যাকশনের প্রমাণ নেই। স্ক্রিন/টুল ফলাফল যাচাই করুন — কাজ সত্যিই শেষ হলে DONE দিন, নাহলে ASK_CONFIRM বা FAIL।"
            else
                Decision.REJECT to "DONE rejected: এই কাজের (${category.name}) প্রমাণ নেই — সঠিক টুল ব্যবহার করে সত্যিই সম্পন্ন করুন; ব্লক হলে ASK_CONFIRM/FAIL। কখনো বানিয়ে সফল দাবি করবেন না।"
        }
    }
}
