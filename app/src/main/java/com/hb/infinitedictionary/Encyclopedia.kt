package com.hb.infinitedictionary

import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.InflaterInputStream

data class ArticleSummary(val id: Long, val title: String, val lead: String)
data class Article(val id: Long, val title: String, val html: String)

/**
 * The encyclopedia built on the laptop by tools/build_encyclopedia.py from a Wikipedia ZIM file, with the excluded
 * subject removed there. Optional: without encyclopedia.db the app simply has no encyclopedia. Read-only; call from
 * a background thread.
 */
class Encyclopedia private constructor(private val db: SQLiteDatabase) {

    /** Source edition and date, for the attribution line. */
    val source: String by lazy {
        listOf("source_title", "source_date").mapNotNull { key ->
            db.rawQuery("SELECT value FROM meta WHERE key = ?", arrayOf(key)).use { if (it.moveToFirst()) it.getString(0) else null }
        }.joinToString(", ")
    }

    /** The article whose title (or a redirect to it) is this word, if any. */
    fun forWord(word: String): ArticleSummary? =
        db.rawQuery(
            "SELECT a.id, a.title, a.lead FROM lookup l JOIN article a ON a.id = l.article_id WHERE l.key = ? LIMIT 1",
            arrayOf(key(word)),
        ).use { if (it.moveToFirst()) ArticleSummary(it.getLong(0), it.getString(1), it.getString(2)) else null }

    /** Articles about a subject: an exact title first, then titles containing every word, then the rest. */
    fun search(query: String, limit: Int = 8): List<ArticleSummary> {
        val words = Regex("[\\p{L}\\p{N}]+").findAll(query.lowercase()).map { it.value }.toList()
        if (words.isEmpty()) return emptyList()
        val match = words.mapIndexed { i, w -> if (i == words.lastIndex && w.length >= 3) "$w*" else w }.joinToString(" ")
        val found = db.rawQuery(
            "SELECT a.id, a.title, a.lead FROM article_fts f JOIN article a ON a.id = f.docid " +
                "WHERE article_fts MATCH ? LIMIT 200",
            arrayOf(match),
        ).use { c -> buildList { while (c.moveToNext()) add(ArticleSummary(c.getLong(0), c.getString(1), c.getString(2))) } }
        val exact = forWord(query)
        val typed = key(query)
        return (listOfNotNull(exact) + found.sortedWith(
            compareByDescending<ArticleSummary> { key(it.title) == typed }
                .thenByDescending { t -> words.all { key(t.title).contains(it) } }
                .thenBy { it.title.length },
        )).distinctBy { it.id }.take(limit)
    }

    fun article(id: Long): Article? {
        val title = db.rawQuery("SELECT title FROM article WHERE id = ?", arrayOf(id.toString()))
            .use { if (it.moveToFirst()) it.getString(0) else null } ?: return null
        val html = InflaterInputStream(blob("article", "html", "id", id.toString())!!.inputStream()).readBytes().decodeToString()
        return Article(id, title, html)
    }

    fun idOf(path: String): Long? =
        db.rawQuery("SELECT id FROM article WHERE path = ?", arrayOf(path)).use { if (it.moveToFirst()) it.getLong(0) else null }

    /** An image: MIME type and bytes. */
    fun media(path: String): Pair<String, ByteArray>? {
        val mime = db.rawQuery("SELECT mime FROM media WHERE path = ?", arrayOf(path))
            .use { if (it.moveToFirst()) it.getString(0) else null } ?: return null
        return blob("media", "data", "path", path)?.let { mime to it }
    }

    /** Reads a blob in pieces: one row of a query result may hold at most about 2 MB on Android. */
    private fun blob(table: String, column: String, keyColumn: String, key: String): ByteArray? {
        val size = db.rawQuery("SELECT length($column) FROM $table WHERE $keyColumn = ?", arrayOf(key))
            .use { if (it.moveToFirst()) it.getLong(0) else null } ?: return null
        val out = ByteArrayOutputStream(size.toInt())
        var offset = 1L
        while (offset <= size) {
            db.rawQuery("SELECT substr($column, ?, ?) FROM $table WHERE $keyColumn = ?",
                        arrayOf(offset.toString(), PIECE.toString(), key)).use { if (it.moveToFirst()) out.write(it.getBlob(0)) }
            offset += PIECE
        }
        return out.toByteArray()
    }

    companion object {
        const val FILE_NAME = "encyclopedia.db"
        private const val PIECE = 1_000_000

        fun key(text: String) = text.replace('_', ' ').trim().replace(Regex("\\s+"), " ").lowercase()

        fun file(context: Context) = File(context.getExternalFilesDir(null), FILE_NAME)

        @Volatile private var instance: Encyclopedia? = null

        /** Null when encyclopedia.db is not installed, or cannot be read (e.g. still being copied). */
        fun get(context: Context): Encyclopedia? =
            instance ?: synchronized(this) { instance ?: open(context.applicationContext)?.also { instance = it } }

        private fun open(context: Context): Encyclopedia? {
            val file = file(context)
            if (!file.exists()) return null
            return runCatching {
                // Never let Android delete a file it finds damaged (as its default error handler would).
                val db = SQLiteDatabase.openDatabase(
                    file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
                    DatabaseErrorHandler { },
                )
                db.rawQuery("SELECT count(*) FROM article", null).use { it.moveToFirst() }
                Encyclopedia(db)
            }.onFailure { Log.w("Encyclopedia", "cannot read ${file.name}", it) }.getOrNull()
        }
    }
}
