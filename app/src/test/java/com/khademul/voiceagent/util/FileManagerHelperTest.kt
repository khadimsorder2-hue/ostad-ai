package com.khademul.voiceagent.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FileManagerHelperTest {

    @Test
    fun validatesHttpsUrlsAndSanitizesFileNames() {
        assertTrue(FileManagerHelper.isSafeDownloadUrl("https://example.com/poster.jpg"))
        assertFalse(FileManagerHelper.isSafeDownloadUrl("http://insecure.com/a.jpg"))
        assertFalse(FileManagerHelper.isSafeDownloadUrl("https://127.0.0.1/secret"))

        assertEquals("poster_2026.jpg", FileManagerHelper.sanitizeFileName("https://cdn.example.com/img/poster_2026.jpg?token=123"))
    }

    @Test
    fun createsSearchesCopiesAndSafelyDeletesFiles() {
        val dir = File(System.getProperty("java.io.tmpdir"), "ostad_fm_test_${System.currentTimeMillis()}")
        try {
            assertTrue(FileManagerHelper.createFolder(dir.absolutePath).contains("created"))
            val f1 = File(dir, "movie_notes.txt").apply { writeText("Inception") }
            val found = FileManagerHelper.searchFiles(dir, "movie")
            assertEquals(1, found.size)
            assertEquals("movie_notes.txt", found[0].name)

            val f2 = File(dir, "movie_notes_copy.txt")
            assertTrue(FileManagerHelper.copyFile(f1.absolutePath, f2.absolutePath).startsWith("Copied"))
            assertTrue(f2.exists())

            // Non-empty directory deletion must be refused
            assertTrue(FileManagerHelper.deleteFileSafe(dir.absolutePath).startsWith("ERR:"))

            // Individual files delete cleanly
            assertTrue(FileManagerHelper.deleteFileSafe(f1.absolutePath).startsWith("Deleted"))
            assertTrue(FileManagerHelper.deleteFileSafe(f2.absolutePath).startsWith("Deleted"))
            assertTrue(FileManagerHelper.deleteFileSafe(dir.absolutePath).startsWith("Deleted"))
        } finally {
            dir.deleteRecursively()
        }
    }
}
