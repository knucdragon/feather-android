package com.featherx.browser

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** 방문 기록 — 기기 안 SQLite (최근 90일만 보관) */
class HistoryDb(ctx: Context) : SQLiteOpenHelper(ctx, "history.db", null, 1) {
    data class Entry(val url: String, val title: String, val time: Long, val visits: Int, val typed: Int)

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE h(url TEXT PRIMARY KEY, title TEXT NOT NULL DEFAULT '', last INTEGER NOT NULL, visits INTEGER NOT NULL DEFAULT 1, typed INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE INDEX h_last ON h(last)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    override fun onConfigure(db: SQLiteDatabase) {
        db.enableWriteAheadLogging()
    }

    fun visit(url: String, title: String, typed: Boolean) {
        if (!recordable(url)) return
        val now = System.currentTimeMillis() / 1000
        val db = writableDatabase
        val t = title.take(300)
        // 안드로이드 10의 SQLite(3.22)는 UPSERT가 없어 고치고 → 없으면 넣기
        val up = db.compileStatement("UPDATE h SET last=?, visits=visits+1, typed=typed+?, title=CASE WHEN ?<>'' THEN ? ELSE title END WHERE url=?")
        up.bindLong(1, now); up.bindLong(2, if (typed) 1 else 0); up.bindString(3, t); up.bindString(4, t); up.bindString(5, url)
        if (up.executeUpdateDelete() == 0) {
            db.insert("h", null, ContentValues().apply {
                put("url", url); put("title", t); put("last", now); put("visits", 1); put("typed", if (typed) 1 else 0)
            })
        }
        up.close()
    }

    fun setTitle(url: String, title: String) {
        if (title.isBlank() || !recordable(url)) return
        writableDatabase.update("h", ContentValues().apply { put("title", title.take(300)) }, "url=?", arrayOf(url))
    }

    fun query(q: String, limit: Int): List<Entry> {
        val like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        val sql = if (q.isEmpty()) "SELECT url,title,last,visits,typed FROM h ORDER BY last DESC LIMIT ?"
        else "SELECT url,title,last,visits,typed FROM h WHERE url LIKE ? ESCAPE '\\' OR title LIKE ? ESCAPE '\\' ORDER BY last DESC LIMIT ?"
        val args = if (q.isEmpty()) arrayOf(limit.toString()) else arrayOf(like, like, limit.toString())
        return read(sql, args)
    }

    /** 주소창 추천: 자주·직접 친 곳 먼저 */
    fun suggest(q: String, limit: Int): List<Entry> {
        if (q.isBlank()) return emptyList()
        val esc = q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return read(
            "SELECT url,title,last,visits,typed FROM h WHERE url LIKE ? ESCAPE '\\' OR url LIKE ? ESCAPE '\\' OR title LIKE ? ESCAPE '\\' " +
                "ORDER BY (url LIKE ? ESCAPE '\\' OR url LIKE ? ESCAPE '\\') DESC, visits+typed*3 DESC, last DESC LIMIT ?",
            arrayOf("https://$esc%", "https://www.$esc%", "%$esc%", "https://$esc%", "https://www.$esc%", limit.toString()),
        )
    }

    fun top(limit: Int): List<Entry> = read("SELECT url,title,last,visits,typed FROM h ORDER BY visits+typed*3 DESC LIMIT ?", arrayOf(limit.toString()))

    fun remove(url: String) {
        writableDatabase.delete("h", "url=?", arrayOf(url))
    }

    fun clear() {
        writableDatabase.delete("h", null, null)
    }

    fun prune() {
        val cut = System.currentTimeMillis() / 1000 - 90L * 86400
        writableDatabase.delete("h", "last<?", arrayOf(cut.toString()))
    }

    private fun read(sql: String, args: Array<String>): List<Entry> {
        val out = ArrayList<Entry>()
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) out.add(Entry(c.getString(0), c.getString(1) ?: "", c.getLong(2), c.getInt(3), c.getInt(4)))
        }
        return out
    }

    companion object {
        fun recordable(url: String) = Urls.isHttp(url) && !Urls.isInternal(url) && url.length <= 2048
    }
}
