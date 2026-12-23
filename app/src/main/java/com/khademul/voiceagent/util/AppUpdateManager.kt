package com.khademul.voiceagent.util

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.khademul.voiceagent.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * In-App Update engine (GitHub Release backed).
 *
 * Flow: আপডেট ইনফো দেখাও → ডাউনলোডের *আগেই* "অজানা অ্যাপ ইনস্টল" পারমিশন নাও →
 * প্রগ্রেস সহ ডাউনলোড → Install Now → সিস্টেম ইনস্টলার।
 *
 * Release body-তে একটি machine-readable লাইন থাকতে হয়:
 *   __OSTAD_META__ {"versionCode":21,"versionName":"10.1"}
 * APK assets: Ostad-v10.1-vc21-universal.apk / Ostad-v10.1-vc21-armeabi-v7a.apk /
 *             Ostad-v10.1-vc21-arm64-v8a.apk
 */
object AppUpdateManager {

    const val UPDATE_REPO_OWNER = "khadimsorder2-hue"
    const val UPDATE_REPO_NAME = "ostad-ai"
    const val META_PREFIX = "__OSTAD_META__"

    data class UpdateInfo(
        val versionCode: Int,
        val versionName: String,
        val changelog: String,
        val downloadUrl: String,
        val fileSizeBytes: Long,
        val releasePageUrl: String,
        val publishedAt: String
    ) {
        fun sizeMbText(): String = String.format("%.1f MB", fileSizeBytes / (1024.0 * 1024.0))
    }

    data class DownloadProgress(
        val percent: Int,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val speedBytesPerSec: Long
    ) {
        fun downloadedMbText(): String = String.format("%.1f", downloadedBytes / (1024.0 * 1024.0))
        fun totalMbText(): String = String.format("%.1f", totalBytes / (1024.0 * 1024.0))
        fun speedText(): String = String.format("%.2f MB/s", speedBytesPerSec / (1024.0 * 1024.0))
    }

    fun currentVersionCode(): Int = BuildConfig.VERSION_CODE
    fun currentVersionName(): String = BuildConfig.VERSION_NAME

    fun latestReleaseApiUrl(): String =
        "https://api.github.com/repos/$UPDATE_REPO_OWNER/$UPDATE_REPO_NAME/releases/latest"

    // ---------- Update check (network, call from background thread) ----------

    /** @return newer UpdateInfo if available; null when up-to-date, no release, or any error. */
    fun checkForUpdate(): UpdateInfo? {
        return try {
            val conn = openConnection(latestReleaseApiUrl(), 12000)
            if (conn.responseCode != 200) { conn.disconnectSafe(); return null }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnectSafe()
            parseLatestRelease(body)
        } catch (_: Exception) {
            null
        }
    }

    /** Pure parser (unit-testable). Returns null if the release is not newer than this build. */
    fun parseLatestRelease(jsonText: String): UpdateInfo? {
        return try {
            val root = JSONObject(jsonText)
            val meta = extractMeta(root.optString("body", ""))
            val tag = root.optString("tag_name", "").trim()
            val vc: Int = meta?.optInt("versionCode", -1) ?: parseVersionCodeFromTag(tag)
            val vn: String = meta?.optString("versionName", "").takeUnless { it.isNullOrBlank() }
                ?: tag.removePrefix("v").removePrefix("V")
            if (vc <= 0) return null
            if (vc <= BuildConfig.VERSION_CODE) return null

            val assets = root.optJSONArray("assets") ?: JSONArray()
            val picked = pickApkAsset(assets, Build.SUPPORTED_ABIS) ?: return null
            UpdateInfo(
                versionCode = vc,
                versionName = vn,
                changelog = stripMeta(root.optString("body", "")).trim().ifBlank { "নতুন উন্নতি ও বাগ ফিক্স।" },
                downloadUrl = picked.getString("browser_download_url"),
                fileSizeBytes = picked.optLong("size", 0L),
                releasePageUrl = root.optString("html_url", ""),
                publishedAt = root.optString("published_at", "")
            )
        } catch (_: Exception) {
            null
        }
    }

    /** Pure: pull `__OSTAD_META__ {json}` line from the release body (unit-testable).
     *  The line may be wrapped in an HTML comment (`<!-- __OSTAD_META__ ... -->`) so it
     *  stays invisible on the rendered GitHub release page. */
    fun extractMeta(body: String): JSONObject? {
        body.lineSequence().forEach { line ->
            val candidate = metaCandidate(line) ?: return@forEach
            return try { JSONObject(candidate.removePrefix(META_PREFIX).trim()) } catch (_: Exception) { null }
        }
        return null
    }

    /** Pure: body without the meta line (unit-testable). */
    fun stripMeta(body: String): String =
        body.lineSequence().filterNot { metaCandidate(it) != null }.joinToString("\n")

    private fun metaCandidate(line: String): String? {
        val t = line.trim()
        val raw = if (t.startsWith("<!--") && t.contains("-->")) {
            t.removePrefix("<!--").substringBefore("-->").trim()
        } else t
        return if (raw.startsWith(META_PREFIX)) raw else null
    }

    /** Pure: "v21" / "vc21" / "v10.1-vc21" → versionCode if present (unit-testable). */
    fun parseVersionCodeFromTag(tag: String): Int {
        val m = Regex("(?:^|[^0-9])(?:vc|VC)(\\d+)(?:$|[^0-9])").find(tag)
            ?: Regex("(?:^|[^0-9])v(\\d+)(?:$|[^0-9])").find(tag)
        return m?.groupValues?.get(1)?.toIntOrNull() ?: -1
    }

    /** Pure: choose the APK asset for this device ABI in priority order, universal fallback (unit-testable). */
    fun pickApkAsset(assets: JSONArray, supportedAbis: Array<String>): JSONObject? {
        var universal: JSONObject? = null
        var first: JSONObject? = null
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name", "")
            if (!name.endsWith(".apk", true)) continue
            if (first == null) first = a
            if (universal == null && name.contains("universal", true)) universal = a
        }
        for (abi in supportedAbis) {
            for (i in 0 until assets.length()) {
                val a = assets.optJSONObject(i) ?: continue
                val name = a.optString("name", "")
                if (name.endsWith(".apk", true) && name.contains(abi, true)) return a
            }
        }
        return universal ?: first
    }

    // ---------- Install permission (requested BEFORE download) ----------

    fun canRequestInstalls(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return try {
            context.packageManager.canRequestPackageInstalls()
        } catch (_: Exception) {
            false
        }
    }

    /** Opens the system page that grants "Install unknown apps" for this app. */
    fun requestInstallPermission(activity: Activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        try {
            activity.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${activity.packageName}")
                )
            )
        } catch (_: Exception) {
            try {
                activity.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${activity.packageName}")
                    )
                )
            } catch (_: Exception) { }
        }
    }

    // ---------- Download (background thread) ----------

    fun downloadDir(context: Context): File {
        val d = File(context.filesDir, "updates")
        if (!d.exists()) d.mkdirs()
        return d
    }

    fun targetApkFile(context: Context): File = File(downloadDir(context), "Ostad-latest.apk")

    fun hasDownloadedApk(context: Context): Boolean {
        val f = targetApkFile(context)
        return f.exists() && f.length() > 1_000_000L
    }

    /**
     * Blocking download with progress callbacks (call from a background Thread).
     * @param cancel set to true from another thread to abort.
     */
    fun downloadApk(
        downloadUrl: String,
        destFile: File,
        cancel: AtomicBoolean = AtomicBoolean(false),
        onProgress: (DownloadProgress) -> Unit
    ): Boolean {
        return try {
            destFile.parentFile?.mkdirs()
            val tmp = File(destFile.absolutePath + ".part")
            if (tmp.exists()) tmp.delete()
            val conn = openConnection(downloadUrl, 20000)
            if (conn.responseCode !in 200..299) { conn.disconnectSafe(); return false }
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: -1L
            val buf = ByteArray(64 * 1024)
            var downloaded = 0L
            val startedAt = System.currentTimeMillis()
            var lastCb = 0L
            val fos = FileOutputStream(tmp)
            val ins = conn.inputStream
            var ok = true
            while (true) {
                if (cancel.get()) { ok = false; break }
                val n = ins.read(buf)
                if (n == -1) break
                if (n > 0) {
                    fos.write(buf, 0, n)
                    downloaded += n
                    val now = System.currentTimeMillis()
                    if (now - lastCb >= 300 || n <= 0) {
                        lastCb = now
                        val elapsed = ((now - startedAt).coerceAtLeast(1)) / 1000.0
                        val pct = if (total > 0) (downloaded * 100 / total).toInt().coerceIn(0, 100) else 0
                        onProgress(
                            DownloadProgress(pct, downloaded, if (total > 0) total else downloaded, (downloaded / elapsed).toLong())
                        )
                    }
                }
            }
            fos.flush(); fos.close()
            ins.close()
            conn.disconnectSafe()
            if (ok && !cancel.get() && tmp.length() > 1_000_000L) {
                if (destFile.exists()) destFile.delete()
                tmp.renameTo(destFile)
                onProgress(DownloadProgress(100, destFile.length(), destFile.length(), 0))
                true
            } else {
                tmp.delete()
                false
            }
        } catch (_: Exception) {
            try { File(destFile.absolutePath + ".part").delete() } catch (_: Exception) {}
            false
        }
    }

    // ---------- Install ----------

    /** Prompts the system installer for the downloaded APK. Returns false on failure. */
    fun promptInstall(activity: Activity, apkFile: File): Boolean {
        return try {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apkFile)
            val i = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            activity.startActivity(i)
            true
        } catch (_: Exception) {
            false
        }
    }

    // ---------- helpers ----------

    private fun openConnection(url: String, timeoutMs: Int): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = timeoutMs
        c.readTimeout = timeoutMs
        c.instanceFollowRedirects = true
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "Ostad-InAppUpdate/${BuildConfig.VERSION_NAME}")
        return c
    }

    private fun HttpURLConnection.disconnectSafe() {
        try { this.disconnect() } catch (_: Exception) {}
    }
}
