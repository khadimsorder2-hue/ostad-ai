package com.khademul.voiceagent.util

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import java.io.File

/**
 * Ostad v10.0 File Manager & Download Agent (Items 38, 53-55).
 * Handles safe HTTPS file/poster downloads via DownloadManager, file search,
 * folder creation, copy/move/rename, storage summary, and confirmed deletion.
 */
object FileManagerHelper {

    fun sanitizeFileName(raw: String, fallback: String = "ostad_download.bin"): String {
        val clean = raw.substringAfterLast('/').substringBefore('?').substringBefore('#')
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_')
        return if (clean.length in 3..120) clean else fallback
    }

    fun isSafeDownloadUrl(url: String): Boolean {
        val u = url.trim().lowercase()
        return u.startsWith("https://") && !u.contains("localhost") && !u.contains("127.0.0.1")
    }

    fun downloadFile(context: Context, url: String, preferredName: String = ""): String {
        val cleanUrl = url.trim()
        if (!isSafeDownloadUrl(cleanUrl)) {
            return "ERR: Only valid HTTPS URLs are permitted for download."
        }
        val fileName = if (preferredName.isNotBlank()) sanitizeFileName(preferredName) else sanitizeFileName(cleanUrl)
        return try {
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val req = DownloadManager.Request(Uri.parse(cleanUrl))
                .setTitle(fileName)
                .setDescription("Ostad v10.0 Download")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "Ostad/$fileName")
            val id = dm.enqueue(req)
            "ডাউনলোড শুরু হয়েছে: Downloads/Ostad/$fileName (ID #$id)"
        } catch (e: Exception) {
            "ERR: Download failed: ${e.message}"
        }
    }

    fun searchFiles(rootDir: File, query: String, maxResults: Int = 20): List<File> {
        if (!rootDir.exists() || !rootDir.isDirectory) return emptyList()
        val q = query.trim().lowercase()
        val results = mutableListOf<File>()
        fun walk(dir: File, depth: Int) {
            if (depth > 3 || results.size >= maxResults) return
            val children = dir.listFiles() ?: return
            for (f in children) {
                if (results.size >= maxResults) return
                if (f.name.startsWith(".")) continue
                if (q.isEmpty() || f.name.lowercase().contains(q)) {
                    results.add(f)
                }
                if (f.isDirectory) walk(f, depth + 1)
            }
        }
        walk(rootDir, 0)
        return results
    }

    fun createFolder(path: String): String {
        val dir = File(path.trim())
        return if (dir.exists()) "Folder already exists: ${dir.name}"
        else if (dir.mkdirs()) "Folder created: ${dir.absolutePath}"
        else "ERR: Could not create folder: ${dir.absolutePath}"
    }

    fun copyFile(srcPath: String, dstPath: String): String {
        val src = File(srcPath.trim())
        val dst = File(dstPath.trim())
        if (!src.exists() || !src.isFile) return "ERR: Source file not found."
        return try {
            dst.parentFile?.mkdirs()
            src.copyTo(dst, overwrite = false)
            "Copied ${src.name} to ${dst.absolutePath}"
        } catch (e: Exception) {
            "ERR: Copy failed: ${e.message}"
        }
    }

    fun deleteFileSafe(path: String): String {
        val f = File(path.trim())
        if (!f.exists()) return "ERR: File not found: $path"
        if (f.isDirectory && (f.listFiles()?.isNotEmpty() == true)) {
            return "ERR: Refusing to delete non-empty directory for safety."
        }
        return if (f.delete()) "Deleted: ${f.name}" else "ERR: Could not delete ${f.name}"
    }

    fun getStorageSummary(): String {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val availMb = (stat.availableBlocksLong * stat.blockSizeLong) / (1024L * 1024L)
            val totalMb = (stat.blockCountLong * stat.blockSizeLong) / (1024L * 1024L)
            val usedPct = if (totalMb > 0) ((totalMb - availMb) * 100 / totalMb) else 0
            "স্টোরেজ: ফ্রি ${availMb} MB / মোট ${totalMb} MB (${usedPct}% ব্যবহৃত)"
        } catch (e: Exception) {
            "ERR: Storage check failed: ${e.message}"
        }
    }
}
