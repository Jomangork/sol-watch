package local.solwatch.app.watch

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * The phone's store, in the app's private SQLite database (other apps cannot read it). Never holds the API key.
 * Tables: `alerts` (history, one row per alert key) and `state` (one JSON text per watcher).
 */
class SqliteStore(context: Context, name: String = "solwatch.db") :
    SQLiteOpenHelper(context.applicationContext, name, null, 2), Store {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE alerts (id INTEGER PRIMARY KEY AUTOINCREMENT, key TEXT NOT NULL UNIQUE, kind TEXT NOT NULL, " +
                "priority TEXT NOT NULL, title TEXT NOT NULL, text TEXT NOT NULL, game_day REAL, real_ms INTEGER NOT NULL, " +
                "source TEXT NOT NULL, topic TEXT NOT NULL, saved_ms INTEGER NOT NULL, who TEXT NOT NULL DEFAULT '')",
        )
        db.execSQL("CREATE INDEX alerts_time ON alerts(real_ms DESC, id DESC)")
        db.execSQL("CREATE TABLE state (name TEXT PRIMARY KEY, json TEXT NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Never drop the user's history. Version 2 (d40) adds the badge's who to each alert; old rows keep an empty one.
        if (oldVersion < 2) db.execSQL("ALTER TABLE alerts ADD COLUMN who TEXT NOT NULL DEFAULT ''")
    }

    override fun saveAlert(alert: Alert, savedAtMs: Long): Boolean {
        val v = ContentValues().apply {
            put("key", alert.key)
            put("kind", alert.kind)
            put("priority", alert.priority.name)
            put("title", alert.title)
            put("text", alert.text)
            if (alert.gameDay.isNaN()) putNull("game_day") else put("game_day", alert.gameDay)
            put("real_ms", alert.realMs)
            put("source", alert.source)
            put("topic", alert.topic)
            put("who", alert.who)
            put("saved_ms", savedAtMs)
        }
        return writableDatabase.insertWithOnConflict("alerts", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    override fun recentAlerts(limit: Int): List<StoredAlert> = search(HistoryFilter(), limit)

    override fun alertByKey(key: String): StoredAlert? {
        readableDatabase.rawQuery(
            "SELECT id, key, kind, priority, title, text, game_day, real_ms, source, topic, saved_ms, who FROM alerts WHERE key = ? LIMIT 1",
            arrayOf(key),
        ).use { c -> return if (c.moveToFirst()) alertFromRow(c) else null }
    }

    override fun countAlerts(): Int = readableDatabase.rawQuery("SELECT COUNT(*) FROM alerts", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    private fun alertFromRow(c: android.database.Cursor): StoredAlert {
        val priority = runCatching { Priority.valueOf(c.getString(3)) }.getOrDefault(Priority.NORMAL)
        return StoredAlert(
            c.getLong(0),
            Alert(
                kind = c.getString(2), priority = priority, title = c.getString(4), text = c.getString(5),
                gameDay = if (c.isNull(6)) Double.NaN else c.getDouble(6), realMs = c.getLong(7),
                key = c.getString(1), source = c.getString(8), topic = c.getString(9), who = c.getString(11) ?: "",
            ),
            c.getLong(10),
        )
    }

    override fun alertsSinceExceptChat(sinceMs: Long, limit: Int): List<StoredAlert> {
        val out = ArrayList<StoredAlert>()
        readableDatabase.rawQuery(
            "SELECT id, key, kind, priority, title, text, game_day, real_ms, source, topic, saved_ms, who FROM alerts " +
                "WHERE real_ms >= ? AND LOWER(topic) != 'chat' ORDER BY real_ms DESC, id DESC LIMIT ?",
            arrayOf(sinceMs.toString(), limit.toString()),
        ).use { c -> while (c.moveToNext()) out += alertFromRow(c) }
        return out
    }

    override fun countAlertsSince(sinceMs: Long, exceptKind: String?): Int =
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM alerts WHERE real_ms >= ?" + (if (exceptKind != null) " AND kind != ?" else ""),
            if (exceptKind != null) arrayOf(sinceMs.toString(), exceptKind) else arrayOf(sinceMs.toString()),
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    override fun <T> inTransaction(block: () -> T): T {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val r = block()
            db.setTransactionSuccessful()
            return r
        } finally {
            db.endTransaction()
        }
    }

    override fun pruneOlderThan(cutoffMs: Long): Int = writableDatabase.delete("alerts", "saved_ms < ?", arrayOf(cutoffMs.toString()))

    /** The filter runs in SQL (LIKE is case-insensitive for letters; % and _ typed by the user are matched literally). */
    override fun search(filter: HistoryFilter, limit: Int): List<StoredAlert> {
        val where = ArrayList<String>()
        val args = ArrayList<String>()
        filter.topic?.let { where += "topic = ? COLLATE NOCASE"; args += it }
        filter.kind?.let { where += "kind = ?"; args += it }
        if (filter.urgentOnly) where += "priority = 'URGENT'"
        val q = filter.query.trim()
        if (q.isNotEmpty()) {
            val like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            where += "(title LIKE ? ESCAPE '\\' OR text LIKE ? ESCAPE '\\' OR kind LIKE ? ESCAPE '\\')"
            args += like; args += like; args += like
        }
        args += limit.toString()
        val out = ArrayList<StoredAlert>()
        readableDatabase.rawQuery(
            "SELECT id, key, kind, priority, title, text, game_day, real_ms, source, topic, saved_ms, who FROM alerts" +
                (if (where.isEmpty()) "" else " WHERE " + where.joinToString(" AND ")) + " ORDER BY real_ms DESC, id DESC LIMIT ?",
            args.toTypedArray(),
        ).use { c ->
            while (c.moveToNext()) out += alertFromRow(c)
        }
        return out
    }

    override fun prune(keep: Int): Int = writableDatabase.delete(
        "alerts",
        "id NOT IN (SELECT id FROM alerts ORDER BY real_ms DESC, id DESC LIMIT ?)",
        arrayOf(keep.toString()),
    )

    override fun loadState(name: String): String? =
        readableDatabase.rawQuery("SELECT json FROM state WHERE name = ?", arrayOf(name)).use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    override fun saveState(name: String, json: String) {
        val v = ContentValues().apply {
            put("name", name)
            put("json", json)
        }
        writableDatabase.insertWithOnConflict("state", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }
}
