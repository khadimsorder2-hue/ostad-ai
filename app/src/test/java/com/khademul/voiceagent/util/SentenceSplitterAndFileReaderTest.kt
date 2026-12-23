package com.khademul.voiceagent.util

import com.khademul.voiceagent.voice.VoicePlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater

class SentenceSplitterAndFileReaderTest {

    @Test
    fun splitsBanglaAndEnglishTextIntoStreamingSentences() {
        val sample = "ওস্তাদ এখন কাজ শুরু করেছে। দ্বিতীয় ধাপ যাচাই করা হচ্ছে! Is everything ready? Yes, done."
        val chunks = VoicePlayer.splitIntoSentences(sample, maxChunkChars = 45)
        assertTrue(chunks.size >= 3)
        assertTrue(chunks.first().contains("ওস্তাদ"))
        assertTrue(chunks.last().contains("done."))
    }

    @Test
    fun readsPlainTextAndCompressedFlateDecodePdf() {
        val tmpTxt = File.createTempFile("ostad_test_", ".txt")
        tmpTxt.writeText("Ostad v10 offline file test", Charsets.UTF_8)
        try {
            assertEquals("Ostad v10 offline file test", FileReaderHelper.readFileText(tmpTxt.absolutePath))
        } finally {
            tmpTxt.delete()
        }

        // Build a minimal valid FlateDecode PDF stream in temp file
        val pdfContent = "BT /F1 12 Tf (Hello Ostad PDF Reader) Tj ET".toByteArray(Charsets.ISO_8859_1)
        val deflater = Deflater()
        deflater.setInput(pdfContent)
        deflater.finish()
        val comp = ByteArrayOutputStream()
        val buf = ByteArray(256)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            comp.write(buf, 0, n)
        }
        deflater.end()

        val tmpPdf = File.createTempFile("ostad_test_", ".pdf")
        try {
            val header = "%PDF-1.4\n1 0 obj\n<< /Filter /FlateDecode >>\nstream\n".toByteArray(Charsets.ISO_8859_1)
            val footer = "\nendstream\nendobj\n%%EOF".toByteArray(Charsets.ISO_8859_1)
            tmpPdf.writeBytes(header + comp.toByteArray() + footer)
            val extracted = FileReaderHelper.readFileText(tmpPdf.absolutePath)
            assertTrue("Expected extracted PDF text, got: $extracted", extracted.contains("Hello Ostad PDF Reader"))
        } finally {
            tmpPdf.delete()
        }
    }
}
