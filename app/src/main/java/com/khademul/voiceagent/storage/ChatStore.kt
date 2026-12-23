package com.khademul.voiceagent.storage

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Persistent AI Chat history (ChatGPT-style) — fully on-device SQLite.
 * Powers the AI Chat Studio: multi-turn memory survives app restarts.
 */
class ChatStore(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
    companion object {
        private const val DB_NAME = "ostad_sky_v8_chat.db"
        private const val DB_VERSION = 1
        private const val T_CHAT = "chat_messages"
        const val ROLE_USER = "user"
        const val ROLE_AI = "ai"
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE $T_CHAT (id INTEGER PRIMARY KEY AUTOINCREMENT, role TEXT NOT NULL, text TEXT NOT NULL, mode TEXT NOT NULL, timestamp INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("CREATE TABLE IF NOT EXISTS $T_CHAT (id INTEGER PRIMARY KEY AUTOINCREMENT, role TEXT NOT NULL, text TEXT NOT NULL, mode TEXT NOT NULL, timestamp INTEGER NOT NULL)")
    }

    fun addMessage(role: String, text: String, mode: String) {
        writableDatabase.insert(T_CHAT, null, ContentValues().apply {
            put("role", role); put("text", text.take(4000)); put("mode", mode)
            put("timestamp", System.currentTimeMillis())
        })
        // Keep memory small on 32-bit devices: newest 400 messages only
        writableDatabase.execSQL("DELETE FROM $T_CHAT WHERE id NOT IN (SELECT id FROM $T_CHAT ORDER BY id DESC LIMIT 400)")
    }

    fun getRecentMessages(mode: String, limit: Int = 80): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        readableDatabase.rawQuery(
            "SELECT role, text FROM $T_CHAT WHERE mode=? ORDER BY id DESC LIMIT ?",
            arrayOf(mode, limit.toString())
        ).use {
            while (it.moveToNext()) out.add(it.getString(0) to it.getString(1))
        }
        return out.reversed()
    }

    /** Compact multi-turn context for the AI prompt (oldest → newest). */
    fun getContextForPrompt(mode: String, turns: Int = 8): List<String> {
        val out = mutableListOf<String>()
        val msgs = getRecentMessages(mode, turns * 2)
        for ((role, text) in msgs) out.add("${if (role == ROLE_USER) "U" else "A"}: ${text.take(400)}")
        return out
    }

    fun clearAll(mode: String? = null) {
        if (mode == null) writableDatabase.delete(T_CHAT, null, null)
        else writableDatabase.delete(T_CHAT, "mode=?", arrayOf(mode))
    }

    fun messageCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM $T_CHAT", null).use {
            return if (it.moveToFirst()) it.getInt(0) else 0
        }
    }
}
