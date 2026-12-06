package org.servobrowser.browser.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.servobrowser.api.BookmarkEntry
import org.servobrowser.api.HistoryEntry

class BrowserDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE bookmarks (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT NOT NULL UNIQUE,
                title TEXT NOT NULL,
                created_at_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                url TEXT NOT NULL,
                title TEXT NOT NULL,
                visited_at_ms INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_history_visited ON history(visited_at_ms DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Initial schema version 1.
    }

    fun getBookmarks(): List<BookmarkEntry> {
        val out = mutableListOf<BookmarkEntry>()
        readableDatabase.query(
            "bookmarks",
            arrayOf("id", "url", "title", "created_at_ms"),
            null,
            null,
            null,
            null,
            "created_at_ms DESC",
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    BookmarkEntry(
                        id = c.getLong(0),
                        url = c.getString(1),
                        title = c.getString(2),
                        createdAtMs = c.getLong(3),
                    ),
                )
            }
        }
        return out
    }

    fun isBookmarked(url: String): Boolean {
        if (url.isBlank()) return false
        readableDatabase.query(
            "bookmarks",
            arrayOf("id"),
            "url = ?",
            arrayOf(url),
            null,
            null,
            null,
            "1",
        ).use { c ->
            return c.moveToFirst()
        }
    }

    fun toggleBookmark(url: String, title: String): Boolean {
        if (url.isBlank() || url == "about:blank") return false
        return if (isBookmarked(url)) {
            writableDatabase.delete("bookmarks", "url = ?", arrayOf(url))
            false
        } else {
            val values = ContentValues().apply {
                put("url", url)
                put("title", title.ifBlank { url })
                put("created_at_ms", System.currentTimeMillis())
            }
            writableDatabase.insertWithOnConflict(
                "bookmarks",
                null,
                values,
                SQLiteDatabase.CONFLICT_REPLACE,
            )
            true
        }
    }

    fun deleteBookmark(url: String) {
        writableDatabase.delete("bookmarks", "url = ?", arrayOf(url))
    }

    fun recordVisit(url: String, title: String) {
        if (url.isBlank() || url == "about:blank") return
        val values = ContentValues().apply {
            put("url", url)
            put("title", title.ifBlank { url })
            put("visited_at_ms", System.currentTimeMillis())
        }
        writableDatabase.insert("history", null, values)
    }

    fun getHistory(limit: Int = 200): List<HistoryEntry> {
        val out = mutableListOf<HistoryEntry>()
        readableDatabase.query(
            "history",
            arrayOf("id", "url", "title", "visited_at_ms"),
            null,
            null,
            null,
            null,
            "visited_at_ms DESC",
            limit.toString(),
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    HistoryEntry(
                        id = c.getLong(0),
                        url = c.getString(1),
                        title = c.getString(2),
                        visitedAtMs = c.getLong(3),
                    ),
                )
            }
        }
        return out
    }

    fun clearHistory() {
        writableDatabase.delete("history", null, null)
    }

    companion object {
        private const val DB_NAME = "servo_browser_local.db"
        private const val DB_VERSION = 1
    }
}
