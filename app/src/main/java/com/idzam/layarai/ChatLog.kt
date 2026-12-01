package com.idzam.layarai

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.concurrent.Executors

/**
 * Log percakapan permanen (SQLite bawaan Android, tanpa pustaka tambahan).
 * Tetap ada walau aplikasi atau layanan dimulai ulang, dan bisa dibaca di menu Riwayat.
 */
class ChatLog private constructor(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "vulpi_log.db", null, 1) {
    class Entry(val id: Long, val ts: Long, val role: String, val text: String)

    private val io = Executors.newSingleThreadExecutor()

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE log (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, role TEXT NOT NULL, text TEXT NOT NULL)")
        db.execSQL("CREATE INDEX idx_log_ts ON log(ts)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    companion object {
        const val USER = "user"
        const val AI = "ai"
        const val NOTE = "note"
        private const val MAX_ROWS = 5000L

        @Volatile
        private var inst: ChatLog? = null

        fun get(c: Context): ChatLog =
            inst ?: synchronized(this) {
                inst ?: ChatLog(c).also { inst = it }
            }
    }

    /** Simpan pesan (di thread latar, aman dipanggil dari thread mana pun). */
    fun add(role: String, text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val now = System.currentTimeMillis()
        io.execute {
            try {
                val cv = ContentValues()
                cv.put("ts", now)
                cv.put("role", role)
                cv.put("text", t.take(4000))
                val db = writableDatabase
                val id = db.insert("log", null, cv)
                if (id > 0 && id % 200L == 0L) {
                    db.execSQL("DELETE FROM log WHERE id <= ?", arrayOf<Any>(id - MAX_ROWS))
                }
            } catch (_: Exception) {
            }
        }
    }

    /** Pesan terbaru (urut dari lama ke baru). Kalau [query] diisi, hanya yang memuat kata itu. */
    fun recent(limit: Int, query: String?): List<Entry> {
        val out = ArrayList<Entry>()
        try {
            val db = readableDatabase
            val q = query?.trim().orEmpty()
            val c = if (q.isEmpty()) {
                db.rawQuery("SELECT id, ts, role, text FROM log ORDER BY id DESC LIMIT ?", arrayOf(limit.toString()))
            } else {
                val esc = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
                db.rawQuery(
                    "SELECT id, ts, role, text FROM log WHERE text LIKE ? ESCAPE '\\' ORDER BY id DESC LIMIT ?",
                    arrayOf("%$esc%", limit.toString())
                )
            }
            c.use {
                while (it.moveToNext()) out.add(Entry(it.getLong(0), it.getLong(1), it.getString(2), it.getString(3)))
            }
        } catch (_: Exception) {
        }
        out.reverse()
        return out
    }

    fun count(): Int {
        return try {
            readableDatabase.rawQuery("SELECT COUNT(*) FROM log", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
        } catch (_: Exception) {
            0
        }
    }

    fun clear() {
        io.execute {
            try {
                writableDatabase.execSQL("DELETE FROM log")
            } catch (_: Exception) {
            }
        }
    }
}
