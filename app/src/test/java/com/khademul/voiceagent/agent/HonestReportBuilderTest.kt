package com.khademul.voiceagent.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v10.5 Honest Final Report Builder — কাঠামোবদ্ধ সৎ রেজাল্ট-রিপোর্টের টেস্ট। */
class HonestReportBuilderTest {

    @Test
    fun `done report carries verified evidence`() {
        val out = HonestReportBuilder.buildDone(
            baseSummary = "রাফিককে মেসেজ পাঠিয়েছি।",
            evidence = "CLICK: message sent",
            stepsUsed = 5
        )
        assertTrue(out.startsWith("✅"))
        assertTrue(out.contains("রাফিককে মেসেজ পাঠিয়েছি"))
        assertTrue(out.contains("প্রমাণ: CLICK: message sent"))
    }

    @Test
    fun `done without evidence never fabricates one`() {
        val out = HonestReportBuilder.buildDone(baseSummary = "কাজ সম্পন্ন।", evidence = "", stepsUsed = 2)
        assertTrue(out.startsWith("✅"))
        assertTrue(!out.contains("প্রমাণ"))
    }

    @Test
    fun `failure report includes progress blocker and next step`() {
        val out = HonestReportBuilder.buildFailure(
            baseSummary = "কনট্যাক্ট খোঁজা গেছে কিন্তু মেলেনি।",
            blocker = "CONTACT_NOT_FOUND",
            milestones = listOf("CLICK (search opened)", "TYPE (rafiq)"),
            stepsUsed = 6,
            stepsBudget = 30,
            questionsAsked = 1
        )
        assertTrue(out.contains("কাজটি শেষ হয়নি"))
        assertTrue(out.contains("এতদূরে: CLICK (search opened)"))
        assertTrue(out.contains("(+1টি আরও ধাপ)"))
        assertTrue(out.contains("বাধা: CONTACT_NOT_FOUND"))
        assertTrue(out.contains("পরের ধাপ:"))
        assertTrue(out.contains("নাম বা নম্বর"))
    }

    @Test
    fun `failure with zero milestones says so honestly`() {
        val out = HonestReportBuilder.buildFailure(
            baseSummary = "ব্লক হয়েছে।",
            blocker = "Accessibility বন্ধ",
            milestones = emptyList(),
            stepsUsed = 1, stepsBudget = 30, questionsAsked = 0
        )
        assertTrue(out.contains("কোনো যাচাইকৃত অগ্রগতি হয়নি"))
        assertTrue(out.contains("Permission Center"))
    }

    @Test
    fun `next step hint adapts to blocker type`() {
        assertTrue(HonestReportBuilder.nextStepHint("CONTACT_NOT_FOUND: none", 3, 30, 0).contains("নাম বা নম্বর"))
        assertTrue(HonestReportBuilder.nextStepHint("Accessibility বন্ধ আছে", 3, 30, 0).contains("Accessibility চালু"))
        assertTrue(HonestReportBuilder.nextStepHint("READ_CONTACTS permission missing", 3, 30, 0).contains("অনুমতি"))
        assertTrue(HonestReportBuilder.nextStepHint("no answer", 3, 30, 1).contains("উত্তর দিয়ে"))
        assertTrue(HonestReportBuilder.nextStepHint("", 29, 30, 0).contains("চেকপয়েন্ট"))
        assertTrue(HonestReportBuilder.nextStepHint("", 3, 30, 0).contains("আবার বললে"))
    }

    @Test
    fun `long inputs are capped for tts friendliness`() {
        val out = HonestReportBuilder.buildDone(
            baseSummary = "খুব লম্বা সামারি ".repeat(40),
            evidence = "LONG: ".repeat(60),
            stepsUsed = 3
        )
        assertTrue(out.length < 400)
    }
}
