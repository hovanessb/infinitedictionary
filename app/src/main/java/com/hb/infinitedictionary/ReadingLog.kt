package com.hb.infinitedictionary

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.time.LocalDate

data class DayCounts(val day: LocalDate, val words: Int = 0, val definitions: Int = 0, val derivations: Int = 0)

interface CountStore {
    fun add(day: LocalDate, words: Int, definitions: Int, derivations: Int)
    fun get(day: LocalDate): DayCounts
    fun all(): List<DayCounts>
}

/** Daily counts of words looked up, definitions read and derivations (etymologies) read. Kept on the device only. */
class ReadingLog(private val store: CountStore, private val clock: () -> LocalDate = LocalDate::now) {
    fun wordLookedUp() = store.add(clock(), 1, 0, 0)
    fun definitionsRead(count: Int) { if (count > 0) store.add(clock(), 0, count, 0) }
    fun derivationsRead(count: Int) { if (count > 0) store.add(clock(), 0, 0, count) }
    fun today(): DayCounts = store.get(clock())
    /** Newest day first. */
    fun history(): List<DayCounts> = store.all().sortedByDescending { it.day }

    companion object {
        @Volatile private var instance: ReadingLog? = null
        fun get(context: Context): ReadingLog = instance ?: synchronized(this) {
            instance ?: ReadingLog(SqliteCounts(context.applicationContext)).also { instance = it }
        }
    }
}

class InMemoryCounts : CountStore {
    private val days = mutableMapOf<LocalDate, DayCounts>()
    override fun add(day: LocalDate, words: Int, definitions: Int, derivations: Int) {
        val now = get(day)
        days[day] = now.copy(words = now.words + words, definitions = now.definitions + definitions,
                             derivations = now.derivations + derivations)
    }
    override fun get(day: LocalDate) = days[day] ?: DayCounts(day)
    override fun all() = days.values.toList()
}

/** Stored in the app's no-backup folder, so it never leaves the device. */
private class SqliteCounts(context: Context) : CountStore,
    SQLiteOpenHelper(context, File(context.noBackupFilesDir, "reading-log.db").path, null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE day(day TEXT PRIMARY KEY, words INTEGER NOT NULL, definitions INTEGER NOT NULL, derivations INTEGER NOT NULL)")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit

    override fun add(day: LocalDate, words: Int, definitions: Int, derivations: Int) {
        writableDatabase.apply {
            insertWithOnConflict("day", null, ContentValues().apply {
                put("day", day.toString()); put("words", 0); put("definitions", 0); put("derivations", 0)
            }, SQLiteDatabase.CONFLICT_IGNORE)
            execSQL("UPDATE day SET words = words + ?, definitions = definitions + ?, derivations = derivations + ? WHERE day = ?",
                    arrayOf<Any>(words, definitions, derivations, day.toString()))
        }
    }

    override fun get(day: LocalDate) =
        readableDatabase.rawQuery("SELECT words, definitions, derivations FROM day WHERE day = ?", arrayOf(day.toString())).use {
            if (it.moveToFirst()) DayCounts(day, it.getInt(0), it.getInt(1), it.getInt(2)) else DayCounts(day)
        }

    override fun all() = readableDatabase.rawQuery("SELECT day, words, definitions, derivations FROM day", null).use { c ->
        buildList { while (c.moveToNext()) add(DayCounts(LocalDate.parse(c.getString(0)), c.getInt(1), c.getInt(2), c.getInt(3))) }
    }
}
