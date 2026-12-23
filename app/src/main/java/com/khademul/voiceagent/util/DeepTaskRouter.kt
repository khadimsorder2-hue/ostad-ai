package com.khademul.voiceagent.util

import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.khademul.voiceagent.service.AgentAccessibilityService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Ostad v10.0 In-App Deep Task Router.
 * Adds clean Job cancellation via stop() so AgentOrchestrator.stop() cancels running deep tasks.
 */
object DeepTaskRouter {
    data class DeepTask(val appSpoken: String, val query: String, val play: Boolean)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var activeJob: Job? = null

    private val OPEN_VERBS = listOf("open kore", "open korey", "open করে", "খুলে", "খোলে", "khule",
        "kholo", "khulo", "খোলো", "খুলো", "খুলে দাও", "khule dao", "open koro", "open dao",
        "launch kore", "launch", "চালু করে", "open kori")
    private val IN_APP_HINTS = listOf("search bar", "searchbar", "সার্চ বার", "সার্চবার", "s bar",
        "oi apps", "oi app", "oi apps er", "apps er", "app er", "অ্যাপস এর", "অ্যাপ এর", "অ্যাপটার",
        "er moddhe", "মধ্যে", "moddhei", "ভিতরে", "ভিতর", "giye", "গিয়ে", "গিয়ে", "type kore",
        "লিখে", "likhe", "তারপর", "tarpor", "eta diye", "ওইটা দিয়ে")
    private val TASK_VERBS = listOf("play koro", "play kor", "play kore", "play", "প্লে কর", "প্লে",
        "chalao", "চালাও", "chalu", "search koro", "search কর", "search kore", "search", "সার্চ",
        "khojo", "খোঁজ", "খোজ", "find", "dekhao", "দেখাও", "listen")

    private val FILLERS = listOf(
        "open kore", "open korey", "open koro", "open kori", "open করে", "খুলে দাও", "খুলে", "খোলে", "khule",
        "launch kore", "launch", "oi apps er search bar e giye", "oi apps er", "oi app er", "oi apps", "oi app",
        "app er search bar e", "apps er search bar e", "app er search bar", "apps er search bar",
        "search bar e giye", "search bar e", "search bar diye", "search bar", "searchbar", "সার্চ বার",
        "apps er", "app er", "অ্যাপস এর", "অ্যাপ এর", "অ্যাপটার", "app e giye", "apps e", "app er moddhe",
        "er moddhe", "moddhei", "moddhe", "মধ্যে", "ভিতরে", "ভিতর", "giye", "গিয়ে", "গিয়ে", "diye", "দিয়ে",
        "type kore", "likhe", "লিখে", "tarpor", "eta diye", "theke", "থেকে",
        "play koro", "play kor", "play kore", "play dao", "play", "প্লে কর", "প্লে করো", "প্লে দাও", "প্লে",
        "chalao", "চালাও", "chalu koro", "chalu", "search koro", "search kore", "search dao", "search",
        "সার্চ করো", "সার্চ", "khojo", "খোঁজো", "খোঁজ", "খোজ", "dekhao", "দেখাও", "koro", "kore", "kor",
        "করে দাও", "করে দিও", "করো", "করুন", "করে", "dao", "দাও", "de", "দে", "ektu", "একটু", "please"
    )
    private val DEIXIS = listOf(" oi ", " eta ", " ei ", " tah ", " ta ", " ওই ", " এই ", " ই ", " এটা ", " ওটা ")

    fun containsAny(c: String, words: List<String>): Boolean = words.any { c.contains(it) }

    fun match(context: android.content.Context, command: String): DeepTask? {
        val c = " " + command.trim().lowercase() + " "
        if (!containsAny(c, OPEN_VERBS)) return null
        val hasHint = containsAny(c, IN_APP_HINTS)
        val hasTask = containsAny(c, TASK_VERBS)
        if (!hasHint && !hasTask) return null
        val appSpoken = findAppNamePrefix(context, c) ?: return null
        val query = extractQuery(c, appSpoken)
        if (query.isBlank() || query.length < 3) return null
        val play = containsAny(c, listOf("play", "প্লে", "chalao", "চালাও", "chalu", "listen"))
        return DeepTask(appSpoken, query, play)
    }

    private fun findAppNamePrefix(context: android.content.Context, c: String): String? {
        val words = c.trim().split(Regex("\\s+"))
        val stop = setOf("open", "kore", "korey", "koro", "launch", "play", "search", "khojo", "the",
            "from", "e", "app", "apps", "er", "oi", "দিয়ে", "করে", "এ", "খুলে")
        for (n in intArrayOf(3, 2)) {
            if (words.size >= n) {
                val cand = words.take(n).joinToString(" ")
                if (AppLauncher.resolvePackage(context, cand) != null) return cand
            }
        }
        if (words.isNotEmpty()) {
            val w = words[0]
            if (w.length >= 3 && w !in stop && AppLauncher.resolvePackage(context, w) != null) return w
        }
        return null
    }

    private fun extractQuery(c: String, appSpoken: String): String {
        var q = c.trim()
        q = q.replace(Regex("(?i)\\b" + Regex.escape(appSpoken) + "\\b"), " ")
        for (f in FILLERS.sortedByDescending { it.length }) q = q.replace(f, " ", ignoreCase = true)
        for (d in DEIXIS) q = q.replace(d, " ", ignoreCase = true)
        return q.replace(Regex("\\s+"), " ").trim(' ', '.', ',', '?', '!', '।')
    }

    fun stop() {
        activeJob?.cancel()
        activeJob = null
    }

    fun run(context: android.content.Context, task: DeepTask, onMessage: (String, Boolean) -> Unit) {
        val appContext = context.applicationContext
        stop()
        onMessage("⚡ ${task.appSpoken} খুলে \"${task.query}\" লিখছি…", false)
        activeJob = scope.launch {
            val pkg = AppLauncher.resolvePackage(appContext, task.appSpoken)
            if (pkg == null) { onMessage("\"${task.appSpoken}\" নামের কোনো অ্যাপ পাইনি।", true); return@launch }
            AppLauncher.launchApp(appContext, task.appSpoken)
            delay(2800)
            if (!isActive) return@launch
            val svc = AgentAccessibilityService.instance
            if (svc == null) { onMessage("Accessibility সার্ভিস বন্ধ — Agent ট্যাব থেকে চালু করুন।", true); return@launch }

            var typed = false
            for (attempt in 1..6) {
                if (!isActive) return@launch
                val root = svc.rootInActiveWindow
                val edit = if (root != null) findEditable(root) else null
                if (edit == null) { delay(1300); continue }
                try {
                    edit.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    delay(400)
                    val bundle = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, task.query) }
                    typed = edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle)
                    if (!typed) typed = svc.typeIntoFocused(task.query)
                } catch (_: Exception) {}
                if (typed) break else delay(1300)
            }
            if (!isActive) return@launch
            if (!typed) { onMessage("${task.appSpoken}-এ কোনো সার্চ বার/টেক্সট বক্স পাইনি — স্ক্রিনটা হয়তো লোড হয়নি।", true); return@launch }

            delay(800)
            try { svc.pressEnterOrSearch() } catch (_: Exception) {}
            delay(2400)

            if (task.play && isActive) {
                for (attempt in 1..3) {
                    if (!isActive) return@launch
                    val hit = svc.rootInActiveWindow?.let { findClickableMatching(it, task.query) }
                    if (hit != null && hit.performAction(AccessibilityNodeInfo.ACTION_CLICK)) break
                    delay(1200)
                }
            }
            if (isActive) {
                onMessage("✅ ${task.appSpoken}-এ \"${task.query}\" ${if (task.play) "প্লে করে দিয়েছি" else "সার্চ করে দিয়েছি"} (স্ক্রিন অটোমেশন)।", true)
            }
        }
    }

    private fun findEditable(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        if (root.isEditable && !root.isPassword) return root
        for (i in 0 until root.childCount) {
            root.getChild(i)?.let { findEditable(it)?.let { hit -> return hit } }
        }
        return null
    }

    private fun findClickableMatching(root: AccessibilityNodeInfo?, query: String): AccessibilityNodeInfo? {
        if (root == null) return null
        val tokens = query.lowercase().split(Regex("\\s+")).filter { it.length > 2 }
        if (tokens.isEmpty()) return null
        val text = ((root.text?.toString().orEmpty() + " " + root.contentDescription?.toString().orEmpty())).lowercase()
        if (root.isClickable && tokens.any { text.contains(it) }) return root
        for (i in 0 until root.childCount) {
            root.getChild(i)?.let { findClickableMatching(it, query)?.let { hit -> return hit } }
        }
        return null
    }
}
