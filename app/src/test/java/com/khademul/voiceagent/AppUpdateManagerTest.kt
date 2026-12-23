package com.khademul.voiceagent

import com.khademul.voiceagent.util.AppUpdateManager
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** In-App Update engine pure-logic tests (meta parsing, asset pick, version tags). */
class AppUpdateManagerTest {

    private fun releaseBody(): String = """
        # ওস্তাদ v10.1 রিলিজ নোট

        - নতুন: ইন-অ্যাপ আপডেট সেন্টার
        - বাগ ফিক্স

        __OSTAD_META__ {"versionCode":21,"versionName":"10.1"}
    """.trimIndent()

    @Test
    fun extractMeta_parsesJson() {
        val meta = AppUpdateManager.extractMeta(releaseBody())
        assertNotNull(meta)
        assertEquals(21, meta!!.getInt("versionCode"))
        assertEquals("10.1", meta.getString("versionName"))
    }

    @Test
    fun extractMeta_missing_returnsNull() {
        assertNull(AppUpdateManager.extractMeta("regular body without meta"))
    }

    @Test
    fun extractMeta_supportsHtmlCommentWrap() {
        val body = "# রিলিজ নোট\n\n- ফিচার\n\n<!-- __OSTAD_META__ {\"versionCode\":22,\"versionName\":\"10.2\"} -->\n"
        val meta = AppUpdateManager.extractMeta(body)
        assertNotNull(meta)
        assertEquals(22, meta!!.getInt("versionCode"))
        assertEquals("10.2", meta.getString("versionName"))
        val clean = AppUpdateManager.stripMeta(body)
        assertFalse(clean.contains("__OSTAD_META__"))
        assertFalse(clean.contains("versionCode"))
        assertTrue(clean.contains("ফিচার"))
    }

    @Test
    fun stripMeta_removesMetaLine() {
        val clean = AppUpdateManager.stripMeta(releaseBody())
        assertFalse(clean.contains("__OSTAD_META__"))
        assertTrue(clean.contains("ইন-অ্যাপ আপডেট সেন্টার"))
    }

    @Test
    fun versionCodeFromTag_variants() {
        assertEquals(21, AppUpdateManager.parseVersionCodeFromTag("vc21"))
        assertEquals(21, AppUpdateManager.parseVersionCodeFromTag("v21"))
        assertEquals(21, AppUpdateManager.parseVersionCodeFromTag("v10.1-vc21"))
        assertEquals(-1, AppUpdateManager.parseVersionCodeFromTag("release-1.2.3"))
    }

    @Test
    fun pickApkAsset_prefersMatchingAbi() {
        val arr = JSONArray()
        arr.put(JSONObject().put("name", "Ostad-v10.1-vc21-universal.apk").put("size", 1L))
        arr.put(JSONObject().put("name", "Ostad-v10.1-vc21-armeabi-v7a.apk").put("size", 1L))
        arr.put(JSONObject().put("name", "Ostad-v10.1-vc21-arm64-v8a.apk").put("size", 1L))
        val picked = AppUpdateManager.pickApkAsset(arr, arrayOf("arm64-v8a", "armeabi-v7a"))
        assertEquals("Ostad-v10.1-vc21-arm64-v8a.apk", picked!!.getString("name"))

        val picked32 = AppUpdateManager.pickApkAsset(arr, arrayOf("armeabi-v7a"))
        assertEquals("Ostad-v10.1-vc21-armeabi-v7a.apk", picked32!!.getString("name"))
    }

    @Test
    fun pickApkAsset_fallsBackToUniversal() {
        val arr = JSONArray()
        arr.put(JSONObject().put("name", "Ostad-v10.1-vc21-universal.apk").put("size", 1L))
        arr.put(JSONObject().put("name", "notes.txt").put("size", 1L))
        val picked = AppUpdateManager.pickApkAsset(arr, arrayOf("armeabi-v7a"))
        assertEquals("Ostad-v10.1-vc21-universal.apk", picked!!.getString("name"))
    }
}
