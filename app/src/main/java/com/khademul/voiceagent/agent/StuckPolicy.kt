package com.khademul.voiceagent.agent

/**
 * Ostad v10.5 Deterministic Stuck-Policy — রিসার্চ-সিন্থেসাইজড এসকালেশন ল্যাডার।
 *
 * Sources (deep research, Dec 2026):
 *  - mobile-use (minitap-ai) deterministic loop detector: nudge → forced replan
 *  - mobile-use failure_streak.py: same tool + same normalized error 2x → STRATEGY_SWITCH
 *  - Reflexion (Shinn et al.): same action + same observation 3 cycles → treat as failing, ask help
 *  - CrewAI fixed 5-identical-call guard: absolute stop, non-configurable
 *  - Mobile-Agent-v3 InfoPool err_to_manager_thresh=2: 2 consecutive B/C outcomes → escalate
 *  - "When to Ask for Help" (Xie et al.) + KnowNo: ask the human at the obstacle, capped
 *
 * Ladder (সব কাউন্টার consecutive — নতুন অবস্থা দেখলেই রিসেট):
 *  1x no-change          → NOTE (warn the brain)
 *  2x no-change / 2x err → STRATEGY_SWITCH (একইভাবে আর নয়)
 *  3x no-change / 3x err → ASK_USER (প্রশ্ন-বাজেট থাকলে — human-in-the-loop)
 *  5x no-change / 4x err / প্রশ্ন-বাজেট শেষ → HARD_STOP (সৎ FAIL, কখনো ভুয়া সফলতা নয়)
 */
object StuckPolicy {

    enum class Verdict { NONE, NOTE, STRATEGY_SWITCH, ASK_USER, HARD_STOP }

    /** এক টাস্কে সর্বোচ্চ কতবার ইউজারকে প্রশ্ন করা যাবে (KnowNo/AutoGen TERMINATE-মোড সিন্থেসিস)। */
    const val MAX_QUESTIONS_PER_TASK = 2

    /** একই টুল একই normalized error কতবার হলে STRATEGY_SWITCH জারি হয় (mobile-use threshold)। */
    const val ERROR_STREAK_SWITCH = 2

    private const val NO_CHANGE_NOTE = 1
    private const val NO_CHANGE_STRATEGY = 2
    private const val NO_CHANGE_ASK = 3
    private const val NO_CHANGE_STOP = 5
    private const val TOOL_REPEAT_STRATEGY = 1
    private const val TOOL_REPEAT_ASK = 2
    private const val TOOL_REPEAT_STOP = 3
    private const val ERROR_STREAK_ASK = 3
    private const val ERROR_STREAK_STOP = 4

    data class StuckState(
        /** টানা কত ধাপ একই স্ক্রিন (LoopDetector.consecutiveSameScreens; 1 = একবার রিপিট)। */
        val screenNoChangeCount: Int = 0,
        /** A→B→A→B অসিলেশন ধরা পড়েছে কিনা। */
        val oscillating: Boolean = false,
        /** টানা কতবার হুবহু একই টুল-কল (0 = প্রথমবার, 1 = ২ তম একই কল...)। */
        val toolRepeatCount: Int = 0,
        /** একই টুল + একই normalized এরর টানা কতবার। */
        val errorStreak: Int = 0,
        /** এই টাস্কে এখন পর্যন্ত কতটি প্রশ্ন করা হয়েছে। */
        val asksUsed: Int = 0,
        /** স্টেপ-বাজেটে এখনো কত ধাপ বাকি। */
        val stepsRemaining: Int = Int.MAX_VALUE
    )

    /**
     * @return (verdict, brain-নোট) — নোট ইংরেজিতে (মডেল-মুখী); ইউজার-মুখী টেক্সট অর্কেস্ট্রেটর/HonestReportBuilder বানায়।
     */
    fun evaluate(s: StuckState): Pair<Verdict, String> {
        val canAsk = s.asksUsed < MAX_QUESTIONS_PER_TASK && s.stepsRemaining > 0

        // ── HARD_STOP: একদম শেষ সীমা (CrewAI 5-guard অনুপ্রাণিত, non-negotiable) ──
        if (s.screenNoChangeCount >= NO_CHANGE_STOP) {
            return Verdict.HARD_STOP to HARD_STOP_SCREEN_MSG
        }
        if (s.toolRepeatCount >= TOOL_REPEAT_STOP) {
            return Verdict.HARD_STOP to HARD_STOP_TOOL_MSG
        }
        if (s.errorStreak >= ERROR_STREAK_STOP) {
            return Verdict.HARD_STOP to HARD_STOP_ERROR_MSG
        }

        // ── ASK_USER: প্রশ্ন-বাজেট থাকলে বাধার জায়গাতেই ইউজারকে জিজ্ঞেস করো ──
        val asksHelp = s.screenNoChangeCount >= NO_CHANGE_ASK ||
            s.toolRepeatCount >= TOOL_REPEAT_ASK ||
            s.errorStreak >= ERROR_STREAK_ASK ||
            s.oscillating
        if (asksHelp) {
            return if (canAsk) {
                Verdict.ASK_USER to askMsg(s.screenNoChangeCount, s.toolRepeatCount, s.errorStreak)
            } else {
                val hardMsg = when {
                    s.screenNoChangeCount >= NO_CHANGE_ASK -> HARD_STOP_SCREEN_MSG
                    s.toolRepeatCount >= TOOL_REPEAT_ASK -> HARD_STOP_TOOL_MSG
                    else -> HARD_STOP_ERROR_MSG
                }
                Verdict.HARD_STOP to hardMsg
            }
        }

        // ── STRATEGY_SWITCH: ২ তম একই ব্যর্থতা — পথ বদলাও ──
        if (s.screenNoChangeCount >= NO_CHANGE_STRATEGY) {
            return Verdict.STRATEGY_SWITCH to SCREEN_STRATEGY_MSG
        }
        if (s.toolRepeatCount >= TOOL_REPEAT_STRATEGY || s.errorStreak >= ERROR_STREAK_SWITCH) {
            return Verdict.STRATEGY_SWITCH to TOOL_STRATEGY_MSG
        }

        // ── NOTE: ১ বার no-change — সতর্কবার্তা ──
        if (s.screenNoChangeCount >= NO_CHANGE_NOTE) {
            return Verdict.NOTE to SCREEN_NOTE_MSG
        }
        return Verdict.NONE to ""
    }

    // ── মডেল-মুখী নোট (ইংরেজি — brain-প্রম্পটে যায়) ──
    const val SCREEN_NOTE_MSG =
        "NOTE: screen unchanged since last step. Refresh, scroll, or try a different UI element/approach."
    const val SCREEN_STRATEGY_MSG =
        "STRATEGY_SWITCH_REQUIRED: the screen has not changed 2 steps in a row. Do NOT repeat the same tap/type — change element, scroll, press BACK, or use a different tool."
    const val TOOL_STRATEGY_MSG =
        "STRATEGY_SWITCH_REQUIRED: the same action/target or the same error is repeating. Do not call it the same way again — change the target, the tool, or the approach."

    const val HARD_STOP_SCREEN_MSG =
        "HARD_STOP: 5 consecutive unchanged screens — automation cannot progress. Fail honestly with the exact blocker; never claim success."
    const val HARD_STOP_TOOL_MSG =
        "HARD_STOP: the identical action repeated 4+ times — infinite retry loop. Fail honestly with the exact blocker; never claim success."
    const val HARD_STOP_ERROR_MSG =
        "HARD_STOP: the same tool failed 4x with the same error. Fail honestly with the exact blocker; never claim success."

    private fun askMsg(screen: Int, tool: Int, err: Int): String =
        "STUCK: progress stopped (screen=${screen}x unchanged, toolRepeat=${tool}x, errorStreak=${err}x). " +
            "You may not make headway alone — use ASK_CONFIRM with ONE short, specific question giving the user what you tried and the exact options."
}
