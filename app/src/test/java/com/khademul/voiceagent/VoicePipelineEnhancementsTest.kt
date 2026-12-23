package com.khademul.voiceagent

import com.khademul.voiceagent.voice.SpeechTextNormalizer
import com.khademul.voiceagent.voice.VoiceEchoGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class VoicePipelineEnhancementsTest {

    @Before
    fun setUp() {
        VoiceEchoGuard.clear()
    }

    @Test
    fun normalizesMarkdownUrlsCurrencyAndPercentForBanglaTts() {
        val raw = "**ব্যাটারি** 85% এবং আজকের খরচ ৳150। দেখুন https://example.com 🔥"
        val clean = SpeechTextNormalizer.normalizeForSpeech(raw, preferBangla = true)
        assertFalse(clean.contains("**"))
        assertFalse(clean.contains("https://"))
        assertTrue(clean.contains("85 শতাংশ"))
        assertTrue(clean.contains("150 টাকা"))
        assertTrue(clean.contains("লিঙ্ক"))
    }

    @Test
    fun echoGuardBlocksSelfTranscriptionAndAllowsGenuineUserCommand() {
        VoiceEchoGuard.recordAgentUtterance("আপনার ব্রাইটনেস ষাট শতাংশ করা হয়েছে")
        assertTrue(VoiceEchoGuard.isLikelySelfEcho("ব্রাইটনেস ষাট শতাংশ করা হয়েছে"))
        assertFalse(VoiceEchoGuard.isLikelySelfEcho("ইউটিউব খুলে নতুন নাটক চালাও"))
    }
}
