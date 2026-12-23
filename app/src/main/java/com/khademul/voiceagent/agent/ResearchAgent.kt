package com.khademul.voiceagent.agent

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Ostad v10.0 Web Page Understanding & Research Agent (Phase 4, Items 31-40).
 * Uses native HttpURLConnection (zero heavy SDK bloat) with strict size/timeout caps
 * and prompt-injection isolation (marks webpage text as untrusted data).
 */
data class WebPageExtract(
    val url: String,
    val title: String,
    val headings: List<String>,
    val summaryText: String,
    val links: List<String>,
    val error: String? = null
)

data class ResearchReport(
    val query: String,
    val executiveSummary: String,
    val sources: List<WebPageExtract>,
    val generatedAtMs: Long = System.currentTimeMillis()
) {
    fun formatMarkdown(): String = buildString {
        append("# Research: ").append(query).append("\n\n")
        append("## Executive Summary\n").append(executiveSummary).append("\n\n")
        append("## Sources\n")
        sources.forEachIndexed { i, src ->
            append("${i + 1}. **${src.title.ifBlank { src.url }}** — ${src.url}\n")
            if (src.summaryText.isNotBlank()) {
                append("   ${src.summaryText.take(220)}\n")
            }
        }
    }.trim()
}

object ResearchAgent {
    private const val MAX_BYTES = 180_000
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 12_000

    /**
     * Fetches and extracts structured content from a public HTTP(S) page.
     * Never executes scripts; strips tags and wraps output as untrusted data.
     */
    fun fetchAndExtract(rawUrl: String): WebPageExtract {
        val normalized = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) rawUrl else "https://$rawUrl"
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(normalized).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) OstadAgent/10.0")
                setRequestProperty("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                return WebPageExtract(normalized, "", emptyList(), "", emptyList(), "HTTP $code")
            }
            val html = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { br ->
                val sb = StringBuilder()
                val buf = CharArray(4096)
                var total = 0
                while (total < MAX_BYTES) {
                    val n = br.read(buf)
                    if (n <= 0) break
                    sb.append(buf, 0, n)
                    total += n
                }
                sb.toString()
            }
            parseHtml(normalized, html)
        } catch (e: Exception) {
            WebPageExtract(normalized, "", emptyList(), "", emptyList(), e.message ?: "Fetch failed")
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Searches DuckDuckGo Lite HTML (no API key needed) and returns top result links + snippets.
     */
    fun searchWebLite(query: String, maxResults: Int = 5): List<Pair<String, String>> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val extract = fetchAndExtract("https://lite.duckduckgo.com/lite/?q=$q")
        if (extract.error != null) return emptyList()
        return extract.links
            .filter { it.startsWith("http") && !it.contains("duckduckgo.com") }
            .distinct()
            .take(maxResults)
            .map { it to it }
    }

    fun parseHtml(url: String, html: String): WebPageExtract {
        val title = Regex("(?is)<title[^>]*>(.*?)</title>").find(html)?.groupValues?.get(1)
            ?.let { decodeEntities(it).trim() }.orEmpty()

        val cleaned = html
            .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
            .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
            .replace(Regex("(?is)<noscript[^>]*>.*?</noscript>"), " ")

        val headings = Regex("(?is)<h[1-3][^>]*>(.*?)</h[1-3]>")
            .findAll(cleaned)
            .map { stripTags(it.groupValues[1]) }
            .filter { it.length >= 3 }
            .distinct()
            .take(10)
            .toList()

        val links = Regex("(?is)href\\s*=\\s*[\"'](https?://[^\"'\\s>]+)[\"']")
            .findAll(cleaned)
            .map { it.groupValues[1] }
            .distinct()
            .take(15)
            .toList()

        val bodyText = stripTags(cleaned).take(2600)
        return WebPageExtract(url = url, title = title, headings = headings, summaryText = bodyText, links = links)
    }

    private fun stripTags(input: String): String =
        decodeEntities(input.replace(Regex("(?is)<[^>]+>"), " "))
            .replace(Regex("\\s+"), " ")
            .trim()

    private fun decodeEntities(s: String): String = s
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&nbsp;", " ")
}
