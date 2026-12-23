package com.khademul.voiceagent.voice

/**
 * Ostad v10.0 Natural Speech Text Normalizer for Bengali, Banglish, and English TTS.
 * Cleans Markdown, URLs, emojis, and technical symbols before synthesis so TTS sounds
 * warm and human instead of reading "asterisk", "https colon slash slash", or raw emoji names.
 */
object SpeechTextNormalizer {

    private val URL_RE = Regex("https?://\\S+")
    private val MD_LINK_RE = Regex("\\[([^\\]]+)]\\([^)]+\\)")
    private val MD_SYNTAX_RE = Regex("[*_`~#>|]+")
    private val BULLET_RE = Regex("(?m)^\\s*[•\\-▪▸✦❖✓☑️⬜⏰🔔🎙🔊🌐🔬🔁💡]+\\s*")
    private val TAKA_RE = Regex("৳\\s*(\\d+(?:\\.\\d+)?)")
    private val PERCENT_RE = Regex("(\\d+(?:\\.\\d+)?)\\s*%")
    private val EMOJI_RE = Regex("[\\uD83C-\\uDBFF\\uDC00-\\uDFFF\\u2600-\\u27BF]+")

    fun normalizeForSpeech(raw: String, preferBangla: Boolean = true): String {
        if (raw.isBlank()) return ""
        var s = raw
        // Keep link label, drop raw URL
        s = MD_LINK_RE.replace(s, "$1")
        s = URL_RE.replace(s, if (preferBangla) "লিঙ্ক" else "link")
        // Expand currency & percentages naturally
        s = TAKA_RE.replace(s) { m ->
            val amt = m.groupValues[1]
            if (preferBangla) "$amt টাকা" else "$amt taka"
        }
        s = PERCENT_RE.replace(s) { m ->
            val num = m.groupValues[1]
            if (preferBangla) "$num শতাংশ" else "$num percent"
        }
        // Clean bullets, markdown, and emojis
        s = BULLET_RE.replace(s, "")
        s = MD_SYNTAX_RE.replace(s, " ")
        s = EMOJI_RE.replace(s, " ")
        s = s.replace("&", if (preferBangla) " এবং " else " and ")
        s = s.replace("→", if (preferBangla) " থেকে " else " to ")
        s = s.replace(Regex("\\s+"), " ").trim()
        return s
    }
}
