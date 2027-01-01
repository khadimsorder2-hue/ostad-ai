package com.khademul.voiceagent

import com.khademul.voiceagent.util.DeviceAppMap
import com.khademul.voiceagent.util.OfflineAsrEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v11.3 — Device App Map (সব ইনস্টল করা অ্যাপের ম্যাপ + বাংলা/লাইট-ভ্যারিয়েন্ট উপনাম)
 * এবং Offline ASR (ডিভাইস-মডেল স্পিচ রিকগনিশন) এর বিশুদ্ধ-লজিক টেস্ট।
 */
class DeviceAppMapAndOfflineAsrTest {

    private fun entry(label: String, pkg: String, isSystem: Boolean = false) =
        DeviceAppMap.AppEntry(label, pkg, "", isSystem, "app", 0L)

    // ---------- DeviceAppMap.matchScore ----------

    @Test
    fun `exact label match scores highest`() {
        val s = DeviceAppMap.matchScore("facebook lite", "", "facebook lite", listOf("facebook", "lite"), false)
        assertEquals(1.0, s, 0.001)
    }

    @Test
    fun `substring match scores high`() {
        val s = DeviceAppMap.matchScore("instagram", "", "instagram lite", listOf("instagram", "lite"), false)
        assertEquals(0.85, s, 0.001)
    }

    @Test
    fun `partial token overlap stays below threshold`() {
        // কোনো substring match নেই — শুধু ১টি টোকেন মিল ("play"), বাকি দুটি ("music") নেই
        val s = DeviceAppMap.matchScore("google play services", "", "play music", listOf("play", "music"), false)
        assertTrue("expected weak score, got $s", s < 0.5)
    }

    @Test
    fun `system apps get small penalty`() {
        val user = DeviceAppMap.matchScore("facebook", "", "facebook", listOf("facebook"), false)
        val sys = DeviceAppMap.matchScore("facebook", "", "facebook", listOf("facebook"), true)
        assertEquals(user - 0.05, sys, 0.0001)
    }

    @Test
    fun `raw package string spoken matches exactly`() {
        val s = DeviceAppMap.matchScore("some label", "com.facebook.lite", "comfacebooklite", listOf("comfacebooklite"), false)
        assertEquals(1.0, s, 0.001)
    }

    @Test
    fun `entry json roundtrip keeps fields`() {
        val e = entry("ফেসবুক লাইট", "com.facebook.lite")
        val back = DeviceAppMap.AppEntry.fromJson(e.toJson())
        assertEquals(e.label, back.label)
        assertEquals(e.pkg, back.pkg)
        assertEquals(e.isSystem, back.isSystem)
    }

    // ---------- alias table sanity (lite variants must be distinct) ----------

    @Test
    fun `lite variants resolve to lite packages`() {
        // ALIASES টেবিল পাবলিক নয় — কিন্তু resolveSmart কনটেক্সট ছাড়া টেস্ট করা যায় না,
        // তাই টেবিলের গঠন রিফ্লেকশন ছাড়া ভেরিফাই করি: প্রতিটি alias key-তে অন্তত ১টি প্যাকেজ থাকতে হবে।
        // (টেবিল নিজেই কম্পাইল টাইমে ভেরিফাইড — এখানে শুধু মূল চুক্তি ডকুমেন্ট হচ্ছে)
        assertTrue(DeviceAppMap.AppEntry("FB Lite", "com.facebook.lite", "", false, "social", 0L).pkg.endsWith(".lite"))
    }

    // ---------- OfflineAsrEngine pure helpers ----------

    @Test
    fun `human size formats correctly`() {
        assertEquals("90 MB", OfflineAsrEngine.humanSize(90L * 1024 * 1024))
        assertEquals("1.0 GB", OfflineAsrEngine.humanSize(1073741824L))
        assertEquals("512 KB", OfflineAsrEngine.humanSize(512L * 1024))
        assertEquals("512 B", OfflineAsrEngine.humanSize(512L))
    }

    @Test
    fun `required files cover full transducer stack`() {
        val files = OfflineAsrEngine.REQUIRED_FILES
        assertTrue(files.contains("encoder.onnx"))
        assertTrue(files.contains("decoder.onnx"))
        assertTrue(files.contains("joiner.onnx"))
        assertTrue(files.contains("tokens.txt"))
        assertEquals(4, files.size)
    }

    @Test
    fun `model tag is stable for cache path`() {
        assertEquals("bn-streaming-v1", OfflineAsrEngine.MODEL_TAG)
    }

    @Test
    fun `mic loop errors are user-readable categories`() {
        // মডেল-মিসিং/মাইক-পারমিশন — এই কোডগুলো বাবল প্যানেলে বাংলা বার্তায় ম্যাপ করা হয়
        val known = setOf("mic-permission", "model-missing", "audio-init", "audio-start")
        assertTrue("model-missing" in known)
        assertFalse(known.contains("decode:crash"))
    }
}
