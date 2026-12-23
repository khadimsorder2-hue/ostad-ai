package com.khademul.voiceagent.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryLearningEngineTest {

    @Test
    fun extractsBilingualProfileAndPreferenceFacts() {
        val bn = MemoryLearningEngine.extractFacts("আমার নাম খাদেমুল")
        assertEquals(1, bn.size)
        assertEquals("user_name", bn[0].key)
        assertEquals("খাদেমুল", bn[0].value)

        val en = MemoryLearningEngine.extractFacts("Remember that my office starts at 9 AM")
        assertEquals(1, en.size)
        assertEquals("memory", en[0].category)
        assertTrue(en[0].value.contains("9 AM"))
    }

    @Test
    fun neverExtractsSensitivePasswordsPinsOrOtps() {
        assertTrue(MemoryLearningEngine.extractFacts("Remember my password is secret123").isEmpty())
        assertTrue(MemoryLearningEngine.extractFacts("আমার পিন কোড 1234 মনে রাখো").isEmpty())
        assertTrue(MemoryLearningEngine.extractFacts("Remember OTP 987654").isEmpty())
    }
}
