package com.khademul.voiceagent.agent

/**
 * Ostad v10.0 Automatic Preference Learning & Memory Extraction Engine (Items 42-46).
 * Extracts durable user profile facts and preferences from natural Bengali, Banglish,
 * and English speech without storing sensitive credentials or OTPs.
 */
object MemoryLearningEngine {
    data class ExtractedFact(
        val key: String,
        val value: String,
        val category: String,
        val importance: Int = 3
    )

    private val SENSITIVE_BLOCK = Regex("(?i)(password|পাসওয়ার্ড|pin|পিন|otp|ওটিপি|cvv|card\\s*number|secret\\s*key|api\\s*key)")

    private val RULES: List<Triple<Regex, String, String>> = listOf(
        Triple(Regex("(?i)(?:আমার নাম|amar nam|my name is)\\s+([^।.!?,\\n]{2,40})"), "user_name", "profile"),
        Triple(Regex("(?i)(?:আমি|ami)\\s+([^।.!?,\\n]{2,40})\\s+(?:থাকি|thaki|এ থাকি)"), "home_location", "profile"),
        Triple(Regex("(?i)(?:i live in|i am from)\\s+([^।.!?,\\n]{2,40})"), "home_location", "profile"),
        Triple(Regex("(?i)(?:আমার প্রিয়|amar priyo|my favorite)\\s+([^।.!?,\\n]{2,50})"), "user_favorite", "preference"),
        Triple(Regex("(?i)(?:আমি|i)\\s+(?:পছন্দ করি|prefer|like)\\s+([^।.!?,\\n]{2,60})"), "user_preference", "preference"),
        Triple(Regex("(?i)(?:মনে রাখো|মনে রেখো|mone rakho|remember that|remember)\\s+([^।.!?,\\n]{3,120})"), "remembered_fact", "memory")
    )

    fun extractFacts(utterance: String): List<ExtractedFact> {
        val text = utterance.trim()
        if (text.length < 5 || SENSITIVE_BLOCK.containsMatchIn(text)) return emptyList()
        val facts = mutableListOf<ExtractedFact>()
        for ((regex, keyPrefix, category) in RULES) {
            val m = regex.find(text) ?: continue
            val value = m.groupValues.getOrNull(1)?.trim().orEmpty()
            if (value.length in 2..120) {
                val finalKey = if (keyPrefix == "remembered_fact") {
                    "note_${value.lowercase().replace(Regex("[^a-z0-9\\u0980-\\u09FF]+"), "_").take(28)}"
                } else keyPrefix
                facts.add(ExtractedFact(finalKey, value, category, if (category == "profile") 5 else 4))
            }
        }
        return facts
    }
}
