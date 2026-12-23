package com.khademul.voiceagent.service

/** Instant offline screen commands. Returns null when the phrase is not one (agent handles it). */
object VoiceControl {
    private fun re(p: String) = Regex("(?i)^(?:$p)[।.!]?$")
    private const val DO = "(?:\\s*(?:koro|kor|dao|করো|কর|দাও))?"
    private val down = re("(?:scroll down|niche(?: jao| namo| scroll)?|নিচে(?: যাও| নামো| স্ক্রল)?)$DO")
    private val up = re("(?:scroll up|upore(?: jao| utho| scroll)?|উপরে(?: যাও| ওঠো| স্ক্রল)?)$DO")
    private val back = re("(?:go back|back|pichone(?: jao)?|পিছনে(?: যাও)?|ব্যাক)$DO")
    private val home = re("(?:go home|home|হোম)(?: screen| e jao| যাও)?")
    private val left = re("(?:swipe left|bame swipe|বামে সোয়াইপ)$DO")
    private val right = re("(?:swipe right|dane swipe|ডানে সোয়াইপ)$DO")
    private val click = re("(?:click|tap|press)\\s+(.+)|(.+?)\\s*(?:e |te |-এ |এ )?(?:click|tap|chapo|ক্লিক|ট্যাপ|চাপো|চাপ দাও)$DO")
    private val type = re("(?:type|likho|লেখো|লিখো)\\s+(.+)")

    fun handle(command: String): String? {
        val s = AgentAccessibilityService.instance ?: return null
        val c = command.trim()
        fun done(ok: Boolean, msg: String) = if (ok) msg else "কাজটি করা যায়নি।"
        if (down.matches(c)) return done(s.scroll(true), "নিচে")
        if (up.matches(c)) return done(s.scroll(false), "উপরে")
        if (back.matches(c)) return done(s.pressBack(), "পিছনে")
        if (home.matches(c)) return done(s.pressHome(), "হোম")
        if (left.matches(c)) return done(s.swipeSide(true), "বামে")
        if (right.matches(c)) return done(s.swipeSide(false), "ডানে")
        type.find(c)?.let { return done(s.typeIntoFocused(it.groupValues[1]), "লিখেছি") }
        val m = click.find(c) ?: return null
        val name = m.groupValues[1].ifBlank { m.groupValues[2] }.trim()
        if (name.isEmpty()) return null
        val refs = s.readCompactScreen().second
        val hit = refs.firstOrNull { it.displayLabel().equals(name, true) }
            ?: refs.singleOrNull { it.displayLabel().contains(name, true) }
            ?: return null
        return done(s.clickNode(hit), "$name চেপেছি")
    }
}
