package com.khademul.voiceagent.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineCalcAndEntityDetectorTest {

    @Test
    fun calculatesArithmeticAndBanglaDigitsOffline() {
        val r1 = OfflineCalcEngine.tryHandle("125 * 8")
        assertNotNull(r1)
        assertTrue(r1!!.contains("1000"))

        val r2 = OfflineCalcEngine.tryHandle("৫০ + ২৫")
        assertNotNull(r2)
        assertTrue(r2!!.contains("75"))

        val divZero = OfflineCalcEngine.tryHandle("10 / 0")
        assertNotNull(divZero)
        assertTrue(divZero!!.contains("শূন্য"))
    }

    @Test
    fun convertsUnitsOffline() {
        val km = OfflineCalcEngine.tryHandle("10 km")
        assertNotNull(km)
        assertTrue(km!!.contains("6.21"))

        val temp = OfflineCalcEngine.tryHandle("100 celsius")
        assertNotNull(temp)
        assertTrue(temp!!.contains("212.0"))
    }

    @Test
    fun extractsEntitiesWithoutFalsePositives() {
        val sample = "Your OTP code is 482910. Call +8801712345678 or visit https://example.com or email dev@example.com"
        val detected = EntityDetector.detect(sample)
        assertEquals("482910", detected.otp)
        assertEquals("+8801712345678", detected.phone)
        assertEquals("https://example.com", detected.url)
        assertEquals("dev@example.com", detected.email)

        val empty = EntityDetector.detect("Hello Ostad")
        assertNull(empty.otp)
        assertNull(empty.phone)
    }
}
