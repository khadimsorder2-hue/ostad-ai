package com.khademul.voiceagent.util

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.util.zip.Inflater
import java.util.zip.ZipInputStream

/**
 * Ostad v10.0 Offline File Reader Agent (Phase 4, Item 37).
 * Reads TXT, MD, CSV, JSON, XML, DOCX (via ZIP word/document.xml), and PDF text
 * (including standard /FlateDecode compressed content streams via JDK Inflater)
 * with zero heavy third-party libraries.
 */
object FileReaderHelper {
    private const val MAX_CHARS = 12_000

    fun readFileText(filePath: String): String {
        val file = File(filePath)
        if (!file.exists() || !file.isFile) return "ERR: File not found: $filePath"
        if (!file.canRead()) return "ERR: File is not readable (check storage permission)."
        if (file.length() > 15 * 1024 * 1024L) return "ERR: File too large (>15 MB) for low-RAM offline parsing."

        val ext = file.extension.lowercase()
        return try {
            when (ext) {
                "txt", "md", "csv", "json", "xml", "log", "kt", "java", "py", "html" -> {
                    file.readText(Charsets.UTF_8).take(MAX_CHARS)
                }
                "docx" -> readDocx(file)
                "pdf" -> readPdfText(file)
                else -> "ERR: Unsupported file extension .$ext (supported: txt, md, csv, json, xml, docx, pdf)."
            }
        } catch (e: Exception) {
            "ERR: Could not read file: ${e.message}"
        }
    }

    private fun readDocx(file: File): String {
        ZipInputStream(FileInputStream(file)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name == "word/document.xml") {
                    val xml = zis.readBytes().toString(Charsets.UTF_8)
                    val text = xml
                        .replace(Regex("</w:p>"), "\n")
                        .replace(Regex("<[^>]+>"), " ")
                        .replace(Regex("[ \\t]+"), " ")
                        .replace(Regex("\\n{3,}"), "\n\n")
                        .trim()
                    return if (text.isBlank()) "DOCX document contains no readable text." else text.take(MAX_CHARS)
                }
                entry = zis.nextEntry
            }
        }
        return "ERR: Invalid DOCX archive (missing word/document.xml)."
    }

    /**
     * Native PDF text extractor supporting both plain and /FlateDecode compressed streams.
     */
    private fun readPdfText(file: File): String {
        val bytes = file.readBytes()
        val raw = bytes.toString(Charsets.ISO_8859_1)
        val extracted = StringBuilder()

        // 1. Direct uncompressed Tj / TJ operators
        extractPdfOperators(raw, extracted)

        // 2. Decompress /FlateDecode stream ... endstream blocks using JDK Inflater
        if (extracted.length < MAX_CHARS) {
            var pos = 0
            while (pos < raw.length && extracted.length < MAX_CHARS) {
                val streamStart = raw.indexOf("stream", pos)
                if (streamStart < 0) break
                val streamEnd = raw.indexOf("endstream", streamStart + 6)
                if (streamEnd < 0) break
                var dataStart = streamStart + 6
                if (dataStart < raw.length && raw[dataStart] == '\r') dataStart++
                if (dataStart < raw.length && raw[dataStart] == '\n') dataStart++
                if (dataStart < streamEnd && streamEnd - dataStart <= 2 * 1024 * 1024) {
                    val inflated = tryInflate(bytes, dataStart, streamEnd - dataStart)
                    if (inflated != null) {
                        extractPdfOperators(inflated, extracted)
                    }
                }
                pos = streamEnd + 9
            }
        }

        val clean = extracted.toString().replace(Regex("\\s+"), " ").trim()
        return if (clean.length >= 10) clean.take(MAX_CHARS)
        else "PDF (${file.name}, ${file.length() / 1024} KB) appears to be scanned images or custom font-encoded — open it and use Ostad Screen Vision to read it."
    }

    private fun extractPdfOperators(content: String, out: StringBuilder) {
        val tjRegex = Regex("\\(([^()]{1,300})\\)\\s*Tj")
        for (m in tjRegex.findAll(content)) {
            if (out.length >= MAX_CHARS) return
            val s = unescapePdfString(m.groupValues[1])
            if (s.any { it.isLetterOrDigit() }) {
                out.append(s).append(' ')
            }
        }
        val tjArrRegex = Regex("\\[([^\\]]{2,800})\\]\\s*TJ")
        val parenRegex = Regex("\\(([^()]{1,200})\\)")
        for (m in tjArrRegex.findAll(content)) {
            if (out.length >= MAX_CHARS) return
            for (pm in parenRegex.findAll(m.groupValues[1])) {
                val s = unescapePdfString(pm.groupValues[1])
                if (s.isNotEmpty()) out.append(s)
            }
            out.append(' ')
        }
    }

    private fun unescapePdfString(s: String): String = s
        .replace("\\(", "(")
        .replace("\\)", ")")
        .replace("\\n", "\n")
        .replace("\\r", " ")
        .replace("\\t", " ")
        .replace("\\\\", "\\")

    private fun tryInflate(source: ByteArray, offset: Int, length: Int): String? {
        val inflater = Inflater()
        return try {
            inflater.setInput(source, offset, length)
            val baos = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            var total = 0
            while (!inflater.finished() && total < 256 * 1024) {
                val n = inflater.inflate(buf)
                if (n <= 0) break
                baos.write(buf, 0, n)
                total += n
            }
            if (total > 0) baos.toString(Charsets.ISO_8859_1.name()) else null
        } catch (_: Exception) {
            null
        } finally {
            inflater.end()
        }
    }
}
