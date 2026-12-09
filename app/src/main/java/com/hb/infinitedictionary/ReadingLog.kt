package com.hb.infinitedictionary

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.time.LocalDate

data class DayCounts(val day: LocalDate, val words: Int = 0, val definitions: Int = 0, val derivations: Int = 0)

/** What the reader marks by hand: a definition they cleared, or a derivation (etymology) they read. */
enum class Mark { DEFINITION, DERIVATION }

interface CountStore {
    fun addLookup(day: LocalDate)
    fun setMark(day: LocalDate, kind: Mark, key: String, on: Boolean)
    fun isMarked(day: LocalDate, kind: Mark, key: String): Boolean
    fun counts(day: LocalDate): DayCounts
    fun all(): List<DayCounts>
    fun clear()
}

/**
 * The reader's daily record. Words looked up count automatically; definitions cleared and derivations read
 * count only when the reader marks them, once per item per day. Kept on the device only.
 */
class ReadingLog(private val store: CountStore, private val clock: () -> LocalDate = LocalDate::now) {
    fun wordLookedUp() = store.addLookup(clock())
    fun mark(kind: Mark, key: String, on: Boolean) = store.setMark(clock(), kind, key, on)
    fun isMarked(kind: Mark, key: String) = store.isMarked(clock(), kind, key)
    fun today(): DayCounts = store.counts(clock())
    /** Newest day first. */
    fun history(): List<DayCounts> = store.all().sortedByDescending { it.day }
    fun reset() = store.clear()

    companion object {
        @Volatile private var instance: ReadingLog? = null
        fun get(context: Context): ReadingLog = instance ?: synchronized(this) {
            instance ?: ReadingLog(SqliteCounts(context.applicationContext)).also { instance = it }
        }

        /** A stable key for one meaning of a word. */
        fun definitionKey(word: String, meaning: Meaning, index: Int) = "$word#${meaning.partOfSpeech}#$index"
    }
}

class InMemoryCounts : CountStore {
    private val lookups = mutableMapOf<LocalDate, Int>()
    private val marks = mutableSetOf<Triple<LocalDate, Mark, String>>()

    override fun addLookup(day: LocalDate) { lookups[day] = (lookups[day] ?: 0) + 1 }
    override fun setMark(day: LocalDate, kind: Mark, key: String, on: Boolean) {
        if (on) marks += Triple(day, kind, key) else marks -= Triple(day, kind, key)
    }
    override fun isMarked(day: LocalDate, kind: Mark, key: String) = Triple(day, kind, key) in marks
    override fun counts(day: LocalDate) = DayCounts(
        day, lookups[day] ?: 0,
        marks.count { it.first == day && it.second == Mark.DEFINITION },
        marks.count { it.first == day && it.second == Mark.DERIVATION },
    )
    override fun all() = (lookups.keys + marks.map { it.first }).distinct().map(::counts)
    override fun clear() { lookups.clear(); marks.clear() }
}

/** Stored in the app's no-backup folder, so it never leaves the device. */
private class SqliteCounts(context: Context) : CountStore,
    SQLiteOpenHelper(context, File(context.noBackupFilesDir, "reading-log.db").path, null, 2) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE lookup(day TEXT PRIMARY KEY, words INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE mark(day TEXT NOT NULL, kind TEXT NOT NULL, key TEXT NOT NULL, PRIMARY KEY(day, kind, key))")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        // Version 1 counted definitions and derivations automatically; only its lookups carry over.
        onCreate(db)
        db.execSQL("INSERT INTO lookup SELECT day, words FROM day WHERE words > 0")
        db.execSQL("DROP TABLE day")
    }

    override fun addLookup(day: LocalDate) {
        // Two statements rather than an upsert, which SQLite only gained in 3.24 (Android 11).
        writableDatabase.apply {
            insertWithOnConflict("lookup", null, ContentValues().apply { put("day", day.toString()); put("words", 0) },
                                 SQLiteDatabase.CONFLICT_IGNORE)
            execSQL("UPDATE lookup SET words = words + 1 WHERE day = ?", arrayOf(day.toString()))
        }
    }

    override fun setMark(day: LocalDate, kind: Mark, key: String, on: Boolean) {
        if (on) {
            writableDatabase.insertWithOnConflict("mark", null, ContentValues().apply {
                put("day", day.toString()); put("kind", kind.name); put("key", key)
            }, SQLiteDatabase.CONFLICT_IGNORE)
        } else {
            writableDatabase.delete("mark", "day = ? AND kind = ? AND key = ?", arrayOf(day.toString(), kind.name, key))
        }
    }

    override fun isMarked(day: LocalDate, kind: Mark, key: String) =
        readableDatabase.rawQuery("SELECT 1 FROM mark WHERE day = ? AND kind = ? AND key = ?",
                                  arrayOf(day.toString(), kind.name, key)).use { it.moveToFirst() }

    override fun counts(day: LocalDate): DayCounts {
        val d = day.toString()
        val words = readableDatabase.rawQuery("SELECT words FROM lookup WHERE day = ?", arrayOf(d)).use {
            if (it.moveToFirst()) it.getInt(0) else 0
        }
        fun marks(kind: Mark) = readableDatabase.rawQuery(
            "SELECT count(*) FROM mark WHERE day = ? AND kind = ?", arrayOf(d, kind.name),
        ).use { it.moveToFirst(); it.getInt(0) }
        return DayCounts(day, words, marks(Mark.DEFINITION), marks(Mark.DERIVATION))
    }

    override fun all() = readableDatabase.rawQuery("SELECT day FROM lookup UNION SELECT day FROM mark", null).use { c ->
        buildList { while (c.moveToNext()) add(counts(LocalDate.parse(c.getString(0)))) }
    }

    override fun clear() {
        writableDatabase.apply { delete("lookup", null, null); delete("mark", null, null) }
    }
}
