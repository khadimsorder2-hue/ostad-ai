package com.khademul.voiceagent.storage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Environment
import com.khademul.voiceagent.model.TaskMemoryItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/**
 * Ostad v10.0 Persistent Memory System (Phase 5, Items 41-50 & Phase 7, Items 69-70).
 * Thread-safe singleton (also keeping constructor compatibility) storing:
 * - Task history & habits
 * - Personal notes & structured long-term memory with conflict resolution
 * - Voice command history
 * - Research memory
 * - Resumable task checkpoints
 * - Execution analytics
 * - Persistent reminders
 * - Expenses & offline queue
 */
class LocalMemoryDb(context: Context) : SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {
    data class MemoryRecord(
        val id: Long,
        val key: String,
        val value: String,
        val category: String,
        val importance: Int,
        val source: String,
        val updatedAt: Long
    )

    data class VoiceHistoryItem(
        val id: Long,
        val spoken: String,
        val intent: String,
        val result: String,
        val error: String,
        val timestamp: Long
    )

    data class ResearchNoteRecord(val id: Long, val title: String, val summary: String, val sourcesJson: String, val tags: String, val timestamp: Long)
data class ToolAnalyticsRow(val toolName: String, val totalCalls: Int, val successCalls: Int, val avgLatencyMs: Long)
data class TodoRecord(val id: Long, val title: String, val done: Boolean, val createdAt: Long)
data class RoutineRecord(val id: Long, val name: String, val stepsCommand: String, val enabled: Boolean)
data class ReminderRecord(
        val id: Long,
        val text: String,
        val triggerAtMs: Long,
        val repeatIntervalMs: Long,
        val active: Boolean
    )

    companion object {
        private const val DB_NAME = "ostad_sky_v8_memory.db"
        private const val DB_VERSION = 3
        private const val T_TASKS = "task_history"
        private const val T_NOTES = "personal_notes"
        private const val T_QUEUE = "offline_queue"
        private const val T_EXPENSES = "expenses"
        private const val T_HABITS = "habit_stats"
        private const val T_LONG_TERM = "long_term_memory"
        private const val T_VOICE_HISTORY = "voice_history"
        private const val T_RESEARCH = "research_notes"
        private const val T_CHECKPOINTS = "task_checkpoints"
        private const val T_ANALYTICS = "execution_analytics"
        private const val T_REMINDERS = "reminders"
        private const val T_TODOS = "todos"
        private const val T_ROUTINES = "routines"

        @Volatile
        private var instance: LocalMemoryDb? = null

        fun getInstance(context: Context): LocalMemoryDb =
            instance ?: synchronized(this) {
                instance ?: LocalMemoryDb(context.applicationContext).also { instance = it }
            }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE $T_TASKS (id INTEGER PRIMARY KEY AUTOINCREMENT, command TEXT NOT NULL, status TEXT NOT NULL, summary TEXT NOT NULL, steps INTEGER NOT NULL, timestamp INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE $T_NOTES (id INTEGER PRIMARY KEY AUTOINCREMENT, note TEXT NOT NULL, timestamp INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE $T_QUEUE (id INTEGER PRIMARY KEY AUTOINCREMENT, command TEXT NOT NULL, timestamp INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE $T_EXPENSES (id INTEGER PRIMARY KEY AUTOINCREMENT, amount REAL NOT NULL, category TEXT NOT NULL, note TEXT NOT NULL, timestamp INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE $T_HABITS (id INTEGER PRIMARY KEY AUTOINCREMENT, bucket TEXT NOT NULL, command TEXT NOT NULL, count INTEGER NOT NULL DEFAULT 1)")
        createV3Tables(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("CREATE TABLE IF NOT EXISTS $T_EXPENSES (id INTEGER PRIMARY KEY AUTOINCREMENT, amount REAL NOT NULL, category TEXT NOT NULL, note TEXT NOT NULL, timestamp INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS $T_HABITS (id INTEGER PRIMARY KEY AUTOINCREMENT, bucket TEXT NOT NULL, command TEXT NOT NULL, count INTEGER NOT NULL DEFAULT 1)")
        createV3Tables(db)
    }

    private fun createV3Tables(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS $T_LONG_TERM (id INTEGER PRIMARY KEY AUTOINCREMENT, mem_key TEXT NOT NULL UNIQUE, mem_value TEXT NOT NULL, category TEXT NOT NULL DEFAULT 'general', importance INTEGER NOT NULL DEFAULT 3, source TEXT NOT NULL DEFAULT 'user', created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS $T_VOICE_HISTORY (id INTEGER PRIMARY KEY AUTOINCREMENT, spoken TEXT NOT NULL, intent TEXT NOT NULL, result TEXT NOT NULL, error TEXT NOT NULL DEFAULT '', timestamp INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS $T_RESEARCH (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, summary TEXT NOT NULL, sources_json TEXT NOT NULL, tags TEXT NOT NULL DEFAULT '', timestamp INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS $T_CHECKPOINTS (id TEXT PRIMARY KEY, command TEXT NOT NULL, plan_json TEXT NOT NULL, status TEXT NOT NULL, risk_level TEXT NOT NULL, updated_at INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS $T_ANALYTICS (id INTEGER PRIMARY KEY AUTOINCREMENT, tool_name TEXT NOT NULL, status TEXT NOT NULL, latency_ms INTEGER NOT NULL, retries INTEGER NOT NULL DEFAULT 0, timestamp INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS $T_TODOS (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT, done INTEGER DEFAULT 0, created_at INTEGER)")
        db.execSQL("CREATE TABLE IF NOT EXISTS $T_ROUTINES (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT UNIQUE, steps_command TEXT, enabled INTEGER DEFAULT 1)")
        db.execSQL("CREATE TABLE IF NOT EXISTS $T_REMINDERS (id INTEGER PRIMARY KEY AUTOINCREMENT, text TEXT NOT NULL, trigger_at INTEGER NOT NULL, repeat_interval_ms INTEGER NOT NULL DEFAULT 0, active INTEGER NOT NULL DEFAULT 1)")
    }

    fun addTask(command: String, status: String, summary: String, steps: Int) {
        val v = ContentValues().apply {
            put("command", command.take(300)); put("status", status)
            put("summary", summary.take(800)); put("steps", steps); put("timestamp", System.currentTimeMillis())
        }
        writableDatabase.insert(T_TASKS, null, v)
        writableDatabase.execSQL("DELETE FROM $T_TASKS WHERE id NOT IN (SELECT id FROM $T_TASKS ORDER BY id DESC LIMIT 180)")
        recordHabit(command.take(80))
    }

    private fun currentBucket(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when (h) {
            in 5..11 -> "morning"
            in 12..16 -> "afternoon"
            in 17..20 -> "evening"
            else -> "night"
        }
    }

    private fun recordHabit(cmd: String) {
        val c = cmd.trim()
        if (c.length < 2) return
        val b = currentBucket()
        readableDatabase.rawQuery("SELECT id, count FROM $T_HABITS WHERE bucket=? AND command=?", arrayOf(b, c)).use {
            if (it.moveToFirst()) {
                val id = it.getLong(0); val cnt = it.getInt(1) + 1
                writableDatabase.execSQL("UPDATE $T_HABITS SET count=? WHERE id=?", arrayOf(cnt, id))
            } else {
                writableDatabase.insert(T_HABITS, null, ContentValues().apply { put("bucket", b); put("command", c); put("count", 1) })
            }
        }
    }

    fun getTopHabitForNow(): String? {
        readableDatabase.rawQuery("SELECT command FROM $T_HABITS WHERE bucket=? ORDER BY count DESC LIMIT 1", arrayOf(currentBucket())).use {
            if (it.moveToFirst()) return it.getString(0)
        }
        return null
    }

    fun savePersonalNote(note: String) {
        writableDatabase.insert(T_NOTES, null, ContentValues().apply { put("note", note.take(400)); put("timestamp", System.currentTimeMillis()) })
        writableDatabase.execSQL("DELETE FROM $T_NOTES WHERE id NOT IN (SELECT id FROM $T_NOTES ORDER BY id DESC LIMIT 100)")
    }

    fun deletePersonalNote(id: Long): Boolean = writableDatabase.delete(T_NOTES, "id=?", arrayOf(id.toString())) > 0

    fun getPersonalNotesWithIds(limit: Int = 50): List<Pair<Long, String>> {
        val list = mutableListOf<Pair<Long, String>>()
        readableDatabase.rawQuery("SELECT id, note FROM $T_NOTES ORDER BY id DESC LIMIT ?", arrayOf(limit.toString())).use {
            while (it.moveToNext()) list.add(it.getLong(0) to it.getString(1))
        }
        return list
    }

    fun getPersonalNotesSummary(limit: Int = 15): String {
        val list = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT note FROM $T_NOTES ORDER BY id DESC LIMIT ?", arrayOf(limit.toString())).use {
            while (it.moveToNext()) list.add(it.getString(0))
        }
        return if (list.isEmpty()) "No notes saved." else list.joinToString("\n")
    }

    // ─── v10.0 Structured Long-Term Memory with Conflict Resolution (Items 42, 45, 50) ───

    fun upsertLongTermMemory(key: String, value: String, category: String = "general", importance: Int = 3, source: String = "user") {
        val now = System.currentTimeMillis()
        val normKey = key.trim().lowercase().take(80)
        if (normKey.isEmpty() || value.isBlank()) return
        val existing = readableDatabase.rawQuery("SELECT id FROM $T_LONG_TERM WHERE mem_key=?", arrayOf(normKey)).use {
            if (it.moveToFirst()) it.getLong(0) else -1L
        }
        if (existing > 0) {
            writableDatabase.update(T_LONG_TERM, ContentValues().apply {
                put("mem_value", value.take(500)); put("category", category); put("importance", importance.coerceIn(1, 5))
                put("source", source); put("updated_at", now)
            }, "id=?", arrayOf(existing.toString()))
        } else {
            writableDatabase.insert(T_LONG_TERM, null, ContentValues().apply {
                put("mem_key", normKey); put("mem_value", value.take(500)); put("category", category)
                put("importance", importance.coerceIn(1, 5)); put("source", source); put("created_at", now); put("updated_at", now)
            })
        }
    }

    fun retrieveRelevantMemory(query: String, limit: Int = 6): List<MemoryRecord> {
        val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.length >= 3 }.take(4)
        val out = mutableListOf<MemoryRecord>()
        if (tokens.isEmpty()) return out
        val where = tokens.joinToString(" OR ") { "(mem_key LIKE ? OR mem_value LIKE ? OR category LIKE ?)" }
        val args = tokens.flatMap { t -> listOf("%$t%", "%$t%", "%$t%") }.toTypedArray()
        readableDatabase.rawQuery(
            "SELECT id, mem_key, mem_value, category, importance, source, updated_at FROM $T_LONG_TERM WHERE $where ORDER BY importance DESC, updated_at DESC LIMIT $limit",
            args
        ).use {
            while (it.moveToNext()) {
                out.add(MemoryRecord(it.getLong(0), it.getString(1), it.getString(2), it.getString(3), it.getInt(4), it.getString(5), it.getLong(6)))
            }
        }
        return out
    }

    fun deleteLongTermMemory(id: Long): Boolean = writableDatabase.delete(T_LONG_TERM, "id=?", arrayOf(id.toString())) > 0

    // ─── v10.0 Voice Command History (Item 20) ───

    fun addVoiceHistory(spoken: String, intent: String, result: String, error: String = "") {
        writableDatabase.insert(T_VOICE_HISTORY, null, ContentValues().apply {
            put("spoken", spoken.take(300)); put("intent", intent.take(120))
            put("result", result.take(500)); put("error", error.take(200)); put("timestamp", System.currentTimeMillis())
        })
        writableDatabase.execSQL("DELETE FROM $T_VOICE_HISTORY WHERE id NOT IN (SELECT id FROM $T_VOICE_HISTORY ORDER BY id DESC LIMIT 120)")
    }

    fun getVoiceHistory(limit: Int = 30): List<VoiceHistoryItem> {
        val out = mutableListOf<VoiceHistoryItem>()
        readableDatabase.rawQuery("SELECT id, spoken, intent, result, error, timestamp FROM $T_VOICE_HISTORY ORDER BY id DESC LIMIT ?", arrayOf(limit.toString())).use {
            while (it.moveToNext()) {
                out.add(VoiceHistoryItem(it.getLong(0), it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getLong(5)))
            }
        }
        return out
    }

    // ─── v10.0 Research Memory (Item 39) ───

    fun saveResearchNote(title: String, summary: String, sourceUrls: List<String>, tags: String = "") {
        val arr = JSONArray()
        sourceUrls.forEach { arr.put(it) }
        writableDatabase.insert(T_RESEARCH, null, ContentValues().apply {
            put("title", title.take(160)); put("summary", summary.take(2000))
            put("sources_json", arr.toString()); put("tags", tags.take(120)); put("timestamp", System.currentTimeMillis())
        })
    }

    fun getResearchNotes(limit: Int = 20): List<ResearchNoteRecord> {
        val list = mutableListOf<ResearchNoteRecord>()
        readableDatabase.rawQuery(
            "SELECT id, title, summary, sources_json, tags, timestamp FROM $T_RESEARCH ORDER BY id DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use {
            while (it.moveToNext()) {
                list.add(ResearchNoteRecord(it.getLong(0), it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getLong(5)))
            }
        }
        return list
    }

    // ─── v10.0 Task Checkpoints (Item 69) ───

    fun saveCheckpoint(id: String, command: String, planJson: String, status: String, riskLevel: String) {
        writableDatabase.insertWithOnConflict(T_CHECKPOINTS, null, ContentValues().apply {
            put("id", id); put("command", command.take(300)); put("plan_json", planJson)
            put("status", status); put("risk_level", riskLevel); put("updated_at", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getLatestPendingCheckpoint(): Pair<String, String>? {
        readableDatabase.rawQuery(
            "SELECT id, plan_json FROM $T_CHECKPOINTS WHERE status IN ('PAUSED', 'NETWORK_INTERRUPTED') ORDER BY updated_at DESC LIMIT 1",
            null
        ).use {
            if (it.moveToFirst()) return it.getString(0) to it.getString(1)
        }
        return null
    }

    fun clearCheckpoint(id: String) {
        writableDatabase.delete(T_CHECKPOINTS, "id=?", arrayOf(id))
    }

    // ─── v10.0 Execution Analytics (Item 70) ───

    fun recordToolAnalytics(toolName: String, status: String, latencyMs: Long, retries: Int = 0) {
        writableDatabase.insert(T_ANALYTICS, null, ContentValues().apply {
            put("tool_name", toolName.take(64)); put("status", status.take(32))
            put("latency_ms", latencyMs); put("retries", retries); put("timestamp", System.currentTimeMillis())
        })
        writableDatabase.execSQL("DELETE FROM $T_ANALYTICS WHERE id NOT IN (SELECT id FROM $T_ANALYTICS ORDER BY id DESC LIMIT 300)")
    }

    fun getAnalyticsSummary(): String {
        var total = 0
        var ok = 0
        var avgMs = 0L
        readableDatabase.rawQuery("SELECT COUNT(*), SUM(CASE WHEN status IN ('EXECUTED','VERIFIED') THEN 1 ELSE 0 END), AVG(latency_ms) FROM $T_ANALYTICS", null).use {
            if (it.moveToFirst()) {
                total = it.getInt(0); ok = it.getInt(1); avgMs = it.getLong(2)
            }
        }
        if (total == 0) return "এখনো কোনো টুল অ্যানালিটিক্স নেই।"
        val rate = (ok * 100) / total.coerceAtLeast(1)
        return "টুল কল: $total টি • সফলতার হার: $rate% • গড় সময়: ${avgMs}ms"
    }

    // ─── v10.0 Persistent Reminders (Item 58) ───

    fun saveReminder(text: String, triggerAtMs: Long, repeatIntervalMs: Long = 0L): Long =
        writableDatabase.insert(T_REMINDERS, null, ContentValues().apply {
            put("text", text.take(250)); put("trigger_at", triggerAtMs)
            put("repeat_interval_ms", repeatIntervalMs); put("active", 1)
        })

    fun getActiveReminders(): List<ReminderRecord> {
        val out = mutableListOf<ReminderRecord>()
        readableDatabase.rawQuery("SELECT id, text, trigger_at, repeat_interval_ms, active FROM $T_REMINDERS WHERE active=1 ORDER BY trigger_at ASC", null).use {
            while (it.moveToNext()) {
                out.add(ReminderRecord(it.getLong(0), it.getString(1), it.getLong(2), it.getLong(3), it.getInt(4) == 1))
            }
        }
        return out
    }

    fun markReminderFired(id: Long) {
        writableDatabase.execSQL("UPDATE $T_REMINDERS SET active=0 WHERE id=? AND repeat_interval_ms=0", arrayOf(id))
    }

    // ─── Expenses, Queue, Search, Backup ───

    fun addExpense(amount: Double, category: String, note: String) {
        writableDatabase.insert(T_EXPENSES, null, ContentValues().apply {
            put("amount", amount); put("category", category); put("note", note.take(200)); put("timestamp", System.currentTimeMillis())
        })
    }

    fun getExpenseSummary(): String {
        var total = 0.0
        var count = 0
        val recent = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT amount, category, note FROM $T_EXPENSES ORDER BY id DESC LIMIT 50", null).use {
            while (it.moveToNext()) {
                val amt = it.getDouble(0)
                total += amt
                count++
                if (recent.size < 4) recent.add("৳${amt.toLong()} (${it.getString(1)}) ${it.getString(2)}")
            }
        }
        return if (count == 0) "কোনো খরচ সেভ করা নেই।"
        else "মোট খরচ: ৳${total.toLong()} ($count টি এন্ট্রি)\n• " + recent.joinToString("\n• ")
    }

    fun enqueueOfflineCommand(command: String) {
        writableDatabase.insert(T_QUEUE, null, ContentValues().apply { put("command", command.take(300)); put("timestamp", System.currentTimeMillis()) })
    }

    fun popQueuedCommands(): List<String> {
        val list = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT command FROM $T_QUEUE ORDER BY id ASC LIMIT 20", null).use {
            while (it.moveToNext()) list.add(it.getString(0))
        }
        writableDatabase.delete(T_QUEUE, null, null)
        return list
    }

    fun getQueuedCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM $T_QUEUE", null).use {
            return if (it.moveToFirst()) it.getInt(0) else 0
        }
    }

    fun getRecentTasks(limit: Int = 20): List<TaskMemoryItem> {
        val out = mutableListOf<TaskMemoryItem>()
        readableDatabase.rawQuery("SELECT id, command, status, summary, steps, timestamp FROM $T_TASKS ORDER BY id DESC LIMIT ?", arrayOf(limit.toString())).use {
            while (it.moveToNext()) {
                out.add(TaskMemoryItem(it.getLong(0), it.getString(1), it.getString(2), it.getString(3), it.getInt(4), it.getLong(5)))
            }
        }
        return out
    }

    fun getLastReplayableTask(): String? {
        readableDatabase.rawQuery("SELECT command FROM $T_TASKS WHERE status LIKE 'DONE%' ORDER BY id DESC LIMIT 1", null).use {
            if (it.moveToFirst()) return it.getString(0)
        }
        return null
    }

    fun searchAll(query: String): String {
        val q = "%${query.trim()}%"
        val lines = mutableListOf<String>()
        readableDatabase.rawQuery("SELECT command, status FROM $T_TASKS WHERE command LIKE ? OR summary LIKE ? ORDER BY id DESC LIMIT 6", arrayOf(q, q)).use {
            while (it.moveToNext()) lines.add("• [Task] ${it.getString(0)} (${it.getString(1)})")
        }
        readableDatabase.rawQuery("SELECT note FROM $T_NOTES WHERE note LIKE ? ORDER BY id DESC LIMIT 5", arrayOf(q)).use {
            while (it.moveToNext()) lines.add("• [Note] ${it.getString(0)}")
        }
        readableDatabase.rawQuery("SELECT mem_key, mem_value FROM $T_LONG_TERM WHERE mem_key LIKE ? OR mem_value LIKE ? ORDER BY updated_at DESC LIMIT 5", arrayOf(q, q)).use {
            while (it.moveToNext()) lines.add("• [Memory] ${it.getString(0)}: ${it.getString(1)}")
        }
        readableDatabase.rawQuery("SELECT title FROM $T_RESEARCH WHERE title LIKE ? OR summary LIKE ? ORDER BY id DESC LIMIT 4", arrayOf(q, q)).use {
            while (it.moveToNext()) lines.add("• [Research] ${it.getString(0)}")
        }
        readableDatabase.rawQuery("SELECT amount, category, note FROM $T_EXPENSES WHERE note LIKE ? OR category LIKE ? ORDER BY id DESC LIMIT 5", arrayOf(q, q)).use {
            while (it.moveToNext()) lines.add("• [Expense] ৳${it.getDouble(0).toLong()} (${it.getString(1)}) ${it.getString(2)}")
        }
        return if (lines.isEmpty()) "‘$query’ নিয়ে কিছু পাওয়া যায়নি।" else lines.joinToString("\n")
    }

    fun findRelatedContext(command: String): String? {
        val lt = retrieveRelevantMemory(command, 1).firstOrNull()
        if (lt != null) return "মনে আছে (${lt.key}): ${lt.value}"
        val key = command.trim().split(Regex("\\s+")).firstOrNull { it.length >= 4 } ?: return null
        val q = "%$key%"
        readableDatabase.rawQuery("SELECT note FROM $T_NOTES WHERE note LIKE ? ORDER BY id DESC LIMIT 1", arrayOf(q)).use {
            if (it.moveToFirst()) return "মনে আছে: ${it.getString(0)}"
        }
        return null
    }

    fun exportBackupJson(context: Context): String {
        return try {
            val rootObj = JSONObject()
            val tasksArr = JSONArray()
            readableDatabase.rawQuery("SELECT command, status, summary, steps, timestamp FROM $T_TASKS ORDER BY id DESC LIMIT 100", null).use {
                while (it.moveToNext()) {
                    tasksArr.put(JSONObject().apply {
                        put("command", it.getString(0)); put("status", it.getString(1))
                        put("summary", it.getString(2)); put("steps", it.getInt(3)); put("timestamp", it.getLong(4))
                    })
                }
            }
            val notesArr = JSONArray()
            readableDatabase.rawQuery("SELECT note, timestamp FROM $T_NOTES ORDER BY id DESC LIMIT 80", null).use {
                while (it.moveToNext()) {
                    notesArr.put(JSONObject().apply { put("note", it.getString(0)); put("timestamp", it.getLong(1)) })
                }
            }
            val expArr = JSONArray()
            readableDatabase.rawQuery("SELECT amount, category, note, timestamp FROM $T_EXPENSES ORDER BY id DESC LIMIT 100", null).use {
                while (it.moveToNext()) {
                    expArr.put(JSONObject().apply {
                        put("amount", it.getDouble(0)); put("category", it.getString(1))
                        put("note", it.getString(2)); put("timestamp", it.getLong(3))
                    })
                }
            }
            val ltArr = JSONArray()
            readableDatabase.rawQuery("SELECT mem_key, mem_value, category, importance, source FROM $T_LONG_TERM ORDER BY updated_at DESC LIMIT 120", null).use {
                while (it.moveToNext()) {
                    ltArr.put(JSONObject().apply {
                        put("key", it.getString(0)); put("value", it.getString(1))
                        put("category", it.getString(2)); put("importance", it.getInt(3)); put("source", it.getString(4))
                    })
                }
            }
            val resArr = JSONArray()
            readableDatabase.rawQuery("SELECT title, summary, sources_json, tags FROM $T_RESEARCH ORDER BY id DESC LIMIT 40", null).use {
                while (it.moveToNext()) {
                    resArr.put(JSONObject().apply {
                        put("title", it.getString(0)); put("summary", it.getString(1))
                        put("sources", it.getString(2)); put("tags", it.getString(3))
                    })
                }
            }
            val remArr = JSONArray()
            readableDatabase.rawQuery("SELECT text, trigger_at, repeat_interval_ms FROM $T_REMINDERS WHERE active=1", null).use {
                while (it.moveToNext()) {
                    remArr.put(JSONObject().apply { put("text", it.getString(0)); put("trigger_at", it.getLong(1)); put("repeat", it.getLong(2)) })
                }
            }
            val todoArr = JSONArray()
            readableDatabase.rawQuery("SELECT title, done FROM $T_TODOS ORDER BY id DESC LIMIT 80", null).use {
                while (it.moveToNext()) {
                    todoArr.put(JSONObject().apply { put("title", it.getString(0)); put("done", it.getInt(1) == 1) })
                }
            }
            val routArr = JSONArray()
            readableDatabase.rawQuery("SELECT name, steps_command FROM $T_ROUTINES ORDER BY id DESC LIMIT 40", null).use {
                while (it.moveToNext()) {
                    routArr.put(JSONObject().apply { put("name", it.getString(0)); put("steps", it.getString(1)) })
                }
            }
            rootObj.put("tasks", tasksArr).put("notes", notesArr).put("expenses", expArr)
                .put("long_term_memory", ltArr).put("research_notes", resArr)
                .put("reminders", remArr).put("todos", todoArr).put("routines", routArr)
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
            val f = File(dir, "ostad_backup.json")
            f.writeText(rootObj.toString(2), Charsets.UTF_8)
            "ব্যাকআপ সেভ হয়েছে: ${f.name} (${f.length()} bytes)"
        } catch (e: Exception) {
            "ব্যাকআপ ব্যর্থ: ${e.message}"
        }
    }

    fun restoreBackupJson(context: Context): String {
        return try {
            val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
            val f = File(dir, "ostad_backup.json")
            if (!f.exists()) return "ostad_backup.json পাওয়া যায়নি!"
            val obj = JSONObject(f.readText(Charsets.UTF_8))
            var count = 0
            obj.optJSONArray("notes")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    savePersonalNote(o.optString("note"))
                    count++
                }
            }
            obj.optJSONArray("expenses")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    addExpense(o.optDouble("amount"), o.optString("category", "অন্যান্য"), o.optString("note"))
                    count++
                }
            }
            obj.optJSONArray("long_term_memory")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    upsertLongTermMemory(o.optString("key"), o.optString("value"), o.optString("category", "general"), o.optInt("importance", 3), o.optString("source", "backup"))
                    count++
                }
            }
            obj.optJSONArray("todos")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    if (!o.optBoolean("done", false)) { addTodo(o.optString("title")); count++ }
                }
            }
            obj.optJSONArray("routines")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    saveRoutine(o.optString("name"), o.optString("steps"))
                    count++
                }
            }
            obj.optJSONArray("research_notes")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val srcJson = o.optString("sources", "[]")
                    val srcList = mutableListOf<String>()
                    try {
                        val ja = JSONArray(srcJson)
                        for (j in 0 until ja.length()) srcList.add(ja.optString(j))
                    } catch (_: Exception) {}
                    saveResearchNote(o.optString("title"), o.optString("summary"), srcList, o.optString("tags"))
                    count++
                }
            }
            obj.optJSONArray("reminders")?.let { arr ->
                val now = System.currentTimeMillis()
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val triggerAt = o.optLong("trigger_at", 0L)
                    if (triggerAt > now) {
                        saveReminder(o.optString("text"), triggerAt, o.optLong("repeat", 0L))
                        count++
                    }
                }
            }
            "রিস্টোর সম্পন্ন! মোট $count টি আইটেম (নোট/খরচ/মেমরি/রিসার্চ/রিমাইন্ডার/To-Do/রুটিন) ফিরে এসেছে।"
        } catch (e: Exception) {
            "রিস্টোর ব্যর্থ: ${e.message}"
        }
    }

    fun clearAll() {
        writableDatabase.delete(T_TASKS, null, null)
        writableDatabase.delete(T_NOTES, null, null)
        writableDatabase.delete(T_QUEUE, null, null)
        writableDatabase.delete(T_EXPENSES, null, null)
        writableDatabase.delete(T_HABITS, null, null)
        writableDatabase.delete(T_LONG_TERM, null, null)
        writableDatabase.delete(T_VOICE_HISTORY, null, null)
        writableDatabase.delete(T_RESEARCH, null, null)
        writableDatabase.delete(T_CHECKPOINTS, null, null)
        writableDatabase.delete(T_ANALYTICS, null, null)
        writableDatabase.delete(T_REMINDERS, null, null)
        writableDatabase.delete(T_TODOS, null, null)
        writableDatabase.delete(T_ROUTINES, null, null)
    }

    // ─── v10.0 Studio UI CRUD Helpers ───

    fun searchVoiceHistory(query: String = "", limit: Int = 50): List<VoiceHistoryItem> {
        val out = mutableListOf<VoiceHistoryItem>()
        val sql = if (query.isBlank()) {
            "SELECT id, spoken, intent, result, error, timestamp FROM $T_VOICE_HISTORY ORDER BY id DESC LIMIT ?"
        } else {
            "SELECT id, spoken, intent, result, error, timestamp FROM $T_VOICE_HISTORY WHERE spoken LIKE ? OR intent LIKE ? OR result LIKE ? ORDER BY id DESC LIMIT ?"
        }
        val args = if (query.isBlank()) arrayOf(limit.toString()) else {
            val q = "%${query.trim()}%"
            arrayOf(q, q, q, limit.toString())
        }
        readableDatabase.rawQuery(sql, args).use {
            while (it.moveToNext()) {
                out.add(VoiceHistoryItem(it.getLong(0), it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getLong(5)))
            }
        }
        return out
    }

    fun deleteVoiceHistory(id: Long) {
        writableDatabase.delete(T_VOICE_HISTORY, "id=?", arrayOf(id.toString()))
    }

    fun clearVoiceHistory() {
        writableDatabase.delete(T_VOICE_HISTORY, null, null)
    }

    fun getAllLongTermMemories(query: String = "", limit: Int = 60): List<MemoryRecord> {
        val out = mutableListOf<MemoryRecord>()
        val sql = if (query.isBlank()) {
            "SELECT id, mem_key, mem_value, category, importance, source, updated_at FROM $T_LONG_TERM ORDER BY updated_at DESC LIMIT ?"
        } else {
            "SELECT id, mem_key, mem_value, category, importance, source, updated_at FROM $T_LONG_TERM WHERE mem_key LIKE ? OR mem_value LIKE ? OR category LIKE ? ORDER BY updated_at DESC LIMIT ?"
        }
        val args = if (query.isBlank()) arrayOf(limit.toString()) else {
            val q = "%${query.trim()}%"
            arrayOf(q, q, q, limit.toString())
        }
        readableDatabase.rawQuery(sql, args).use {
            while (it.moveToNext()) {
                out.add(MemoryRecord(it.getLong(0), it.getString(1), it.getString(2), it.getString(3), it.getInt(4), it.getString(5), it.getLong(6)))
            }
        }
        return out
    }

    fun getResearchNotes(query: String = "", limit: Int = 30): List<ResearchNoteRecord> {
        val out = mutableListOf<ResearchNoteRecord>()
        val sql = if (query.isBlank()) {
            "SELECT id, title, summary, sources_json, tags, timestamp FROM $T_RESEARCH ORDER BY id DESC LIMIT ?"
        } else {
            "SELECT id, title, summary, sources_json, tags, timestamp FROM $T_RESEARCH WHERE title LIKE ? OR summary LIKE ? OR tags LIKE ? ORDER BY id DESC LIMIT ?"
        }
        val args = if (query.isBlank()) arrayOf(limit.toString()) else {
            val q = "%${query.trim()}%"
            arrayOf(q, q, q, limit.toString())
        }
        readableDatabase.rawQuery(sql, args).use {
            while (it.moveToNext()) {
                out.add(ResearchNoteRecord(it.getLong(0), it.getString(1), it.getString(2), it.getString(3), it.getString(4), it.getLong(5)))
            }
        }
        return out
    }

    fun deleteResearchNote(id: Long) {
        writableDatabase.delete(T_RESEARCH, "id=?", arrayOf(id.toString()))
    }

    fun getToolAnalyticsRows(limit: Int = 25): List<ToolAnalyticsRow> {
        val out = mutableListOf<ToolAnalyticsRow>()
        readableDatabase.rawQuery(
            "SELECT tool_name, COUNT(*), SUM(CASE WHEN status IN ('EXECUTED','VERIFIED') THEN 1 ELSE 0 END), AVG(latency_ms) FROM $T_ANALYTICS GROUP BY tool_name ORDER BY COUNT(*) DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use {
            while (it.moveToNext()) {
                out.add(ToolAnalyticsRow(it.getString(0), it.getInt(1), it.getInt(2), it.getLong(3)))
            }
        }
        return out
    }

    fun deleteReminder(id: Long) {
        writableDatabase.delete(T_REMINDERS, "id=?", arrayOf(id.toString()))
    }

    // ─── v10.0 Productivity To-Do & Custom Routines (Items 57, 61-65) ───

    fun addTodo(title: String): Long = writableDatabase.insert(T_TODOS, null, ContentValues().apply {
        put("title", title.trim().take(200)); put("done", 0); put("created_at", System.currentTimeMillis())
    })

    fun getTodos(includeCompleted: Boolean = false): List<TodoRecord> {
        val out = mutableListOf<TodoRecord>()
        val sql = if (includeCompleted) "SELECT id, title, done, created_at FROM $T_TODOS ORDER BY done ASC, id DESC LIMIT 50"
        else "SELECT id, title, done, created_at FROM $T_TODOS WHERE done=0 ORDER BY id DESC LIMIT 50"
        readableDatabase.rawQuery(sql, null).use {
            while (it.moveToNext()) out.add(TodoRecord(it.getLong(0), it.getString(1), it.getInt(2) == 1, it.getLong(3)))
        }
        return out
    }

    fun completeTodo(id: Long): Boolean {
        val cv = ContentValues().apply { put("done", 1) }
        return writableDatabase.update(T_TODOS, cv, "id=?", arrayOf(id.toString())) > 0
    }

    fun saveRoutine(name: String, stepsCommand: String) {
        writableDatabase.insertWithOnConflict(T_ROUTINES, null, ContentValues().apply {
            put("name", name.trim().take(80)); put("steps_command", stepsCommand.trim().take(500)); put("enabled", 1)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getRoutines(): List<RoutineRecord> {
        val out = mutableListOf<RoutineRecord>()
        readableDatabase.rawQuery("SELECT id, name, steps_command, enabled FROM $T_ROUTINES ORDER BY id DESC LIMIT 30", null).use {
            while (it.moveToNext()) out.add(RoutineRecord(it.getLong(0), it.getString(1), it.getString(2), it.getInt(3) == 1))
        }
        return out
    }

    fun deleteTodo(id: Long) { writableDatabase.delete(T_TODOS, "id=?", arrayOf(id.toString())) }
    fun deleteRoutine(id: Long) { writableDatabase.delete(T_ROUTINES, "id=?", arrayOf(id.toString())) }
}
