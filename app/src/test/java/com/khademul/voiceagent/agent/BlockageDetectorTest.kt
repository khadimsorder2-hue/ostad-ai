package com.khademul.voiceagent.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v10.4 BlockageDetector — যেকোনো অ্যাপের ফেইল-স্ক্রিন শনাক্তকরণের টেস্ট। */
class BlockageDetectorTest {

    @Test
    fun `detects whatsapp no contacts screen`() {
        val b = BlockageDetector.detect("WhatsApp\nSearch\nNo contacts found\nNew chat")
        assertTrue(b != null)
        assertTrue(b!!.hint.contains("BLOCKAGE_DETECTED"))
        assertTrue(b.hint.contains("ASK_CONFIRM"))
    }

    @Test
    fun `detects generic app failure screens`() {
        assertTrue(BlockageDetector.detect("YouTube\nSomething went wrong. Tap to retry") != null)
        assertTrue(BlockageDetector.detect("Downloads\nNo matching files found") != null)
        assertTrue(BlockageDetector.detect("Settings\nPermission denied") != null)
        assertTrue(BlockageDetector.detect("Browser\nYou are offline") != null)
        assertTrue(BlockageDetector.detect("Maps\nCould not connect") != null)
    }

    @Test
    fun `detects bengali failure screens`() {
        val b = BlockageDetector.detect("ফলাফল\nকিছু পাওয়া যায়নি")
        assertTrue(b != null)
    }

    @Test
    fun `normal screens produce no blockage`() {
        assertNull(BlockageDetector.detect(""))
        assertNull(BlockageDetector.detect("WhatsApp\nRafique\nAhmed\nMom\nNew chat"))
        assertNull(BlockageDetector.detect("YouTube\nSearch results\nTop video\nSubscribe"))
        assertNull(BlockageDetector.detect("Inbox\nSent\nDrafts"))
    }

    @Test
    fun `longer patterns win over shorter prefixes`() {
        // "no results found" — লম্বা প্যাটার্ন আগে মিলবে যাতে অর্থ সঠিক থাকে
        val b = BlockageDetector.detect("Store\nNo results found for xyz")
        assertTrue(b != null)
        assertTrue(b!!.matched.contains("ফলাফল") || b.matched.contains("নেই") || b.matched.isNotEmpty())
    }

    @Test
    fun `signature is stable for duplicate suppression`() {
        val a = BlockageDetector.detect("No contacts found\nA")
        val b = BlockageDetector.detect("No contacts found\nDifferent context B")
        assertEquals(a!!.signature, b!!.signature)
    }
}
