package com.hb.infinitedictionary

import android.content.Context
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import java.io.File
import org.json.JSONArray

data class SourceText(val source: String, val definition: String)

/** One meaning. [plain] is Gemma's checked plain-English version, or null when none passed the checks. */
data class Meaning(
    val partOfSpeech: String,
    val plain: String?,
    val definition: String,
    val labels: String?,
    val example: String?,
    val synonyms: List<String>,
    val sources: List<SourceText>,
    val etymologyId: Long?,
)

/** [uncertain] means the link from this step to the next is reconstructed by scholars. */
data class EtymologyStep(val form: String, val note: String, val uncertain: Boolean)
data class Etymology(val id: Long, val text: String?, val steps: List<EtymologyStep>, val source: String = "wiktionary")
data class Entry(
    val word: String,
    val ipa: String?,
    val meanings: List<Meaning>,
    val etymologies: List<Etymology>,
    val phrases: List<String> = emptyList(),
    val examples: List<UsageExample> = emptyList(),
    val usageNotes: List<String> = emptyList(),
)
data class UsageExample(val sentence: String, val figurative: Boolean)
data class WordSummary(val word: String, val partsOfSpeech: List<String>, val gloss: String)
data class SearchResults(
    val words: List<WordSummary> = emptyList(),
    val meanings: List<WordSummary> = emptyList(),
    val close: List<WordSummary> = emptyList(),
    val articles: List<ArticleSummary> = emptyList(),
)

/** The part of speech with the most meanings comes first; meanings keep the dictionary's order. */
fun Entry.byPartOfSpeech(): List<Pair<String, List<Meaning>>> =
    meanings.groupBy { it.partOfSpeech }.toList().sortedByDescending { it.second.size }

/** Homographs can have several origins: show them in the order their meanings appear. */
fun Entry.orderedEtymologies(): List<Etymology> {
    val byId = etymologies.associateBy { it.id }
    return meanings.mapNotNull { it.etymologyId }.distinct().mapNotNull { byId[it] }
}

/** The dictionary built on the laptop by tools/build_full_dictionary.py. Read-only. Call from a background thread. */
class Dictionary private constructor(private val db: SQLiteDatabase) : Lexicon {

    override fun entry(word: String): Entry? = lookup(word)

    override fun phrase(text: String): String? =
        db.rawQuery("SELECT word FROM word WHERE norm = ? AND word LIKE '% %' ORDER BY priority DESC LIMIT 1",
                    arrayOf(normalize(text))).use { if (it.moveToFirst()) it.getString(0) else null }


    val wordCount: Long by lazy { db.rawQuery("SELECT count(*) FROM word", null).use { it.moveToFirst(); it.getLong(0) } }

    fun search(query: String): SearchResults {
        val key = normalize(query.replace("\u0000", ""))
        if (key.isEmpty()) return SearchResults()
        return SearchResults(findWords(key, query.trim()), findMeanings(key))
    }

    private fun findWords(key: String, typed: String): List<WordSummary> {
        val found = linkedMapOf<Long, String>()
        fun collect(sql: String, vararg args: String) {
            db.rawQuery(sql, args).use {
                while (it.moveToNext() && found.size < WORD_LIMIT) found.putIfAbsent(it.getLong(0), it.getString(1))
            }
        }
        collect("SELECT id, word FROM word WHERE norm = ? ORDER BY word <> ?, priority DESC", key, typed)
        collect("SELECT w.id, w.word FROM form f JOIN word w ON w.id = f.word_id WHERE f.norm = ? ORDER BY w.priority DESC", key)
        collect(
            "SELECT id, word FROM word WHERE norm > ? AND norm < ? ORDER BY priority DESC, norm LIMIT $WORD_LIMIT",
            key,
            key + "􏿿", // the highest code point, so the range is every word with this prefix
        )
        return found.map { (id, word) -> summarize(id, word) }
    }

    private fun summarize(wordId: Long, word: String): WordSummary {
        val parts = db.rawQuery(
            "SELECT pos FROM meaning WHERE word_id = ? GROUP BY pos ORDER BY count(*) DESC", arrayOf(wordId.toString()),
        ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        val gloss = db.rawQuery(
            "SELECT coalesce(plain, definition) FROM meaning WHERE word_id = ? AND pos = ? ORDER BY position LIMIT 1",
            arrayOf(wordId.toString(), parts.firstOrNull().orEmpty()),
        ).use { if (it.moveToFirst()) it.getString(0) else "" }
        return WordSummary(word, parts, gloss)
    }

    private fun findMeanings(key: String): List<WordSummary> {
        val match = meaningQuery(key) ?: return emptyList()
        val sql = """
            SELECT w.word, m.pos, coalesce(m.plain, m.definition) FROM meaning m JOIN word w ON w.id = m.word_id
            WHERE m.id IN (SELECT docid FROM meaning_fts WHERE meaning_fts MATCH ?)
            ORDER BY w.priority DESC, m.position LIMIT $MEANING_LIMIT
        """.trimIndent()
        return db.rawQuery(sql, arrayOf(match)).use { c ->
            buildList { while (c.moveToNext()) add(WordSummary(c.getString(0), listOf(c.getString(1)), c.getString(2))) }
        }
    }

    /** One line per meaning, in the order given: its word, part of speech, and plain (or dictionary) wording. */
    fun summariesOf(meaningIds: List<Long>): List<WordSummary> {
        if (meaningIds.isEmpty()) return emptyList()
        val marks = meaningIds.joinToString(",") { "?" }
        val rows = db.rawQuery(
            """SELECT m.id, w.word, m.pos, coalesce(m.plain, m.definition) FROM meaning m JOIN word w ON w.id = m.word_id
               WHERE m.id IN ($marks)""",
            meaningIds.map { it.toString() }.toTypedArray(),
        ).use { c -> buildMap { while (c.moveToNext()) put(c.getLong(0), WordSummary(c.getString(1), listOf(c.getString(2)), c.getString(3))) } }
        return meaningIds.mapNotNull { rows[it] }
    }

    /** The whole entry for exactly this spelling. */
    fun lookup(word: String): Entry? {
        val (wordId, ipa) = db.rawQuery("SELECT id, ipa FROM word WHERE word = ?", arrayOf(word)).use {
            if (!it.moveToFirst()) return null
            it.getLong(0) to it.getString(1)
        }
        val meanings = db.rawQuery(
            """SELECT id, pos, plain, definition, labels, example, synonyms, etymology_id FROM meaning
               WHERE word_id = ? ORDER BY position, id""",
            arrayOf(wordId.toString()),
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        Meaning(
                            partOfSpeech = c.getString(1),
                            plain = c.getString(2),
                            definition = c.getString(3),
                            labels = c.getString(4),
                            example = c.getString(5),
                            synonyms = c.getString(6)?.let(::stringList).orEmpty(),
                            sources = sourcesOf(c.getLong(0)),
                            etymologyId = if (c.isNull(7)) null else c.getLong(7),
                        ),
                    )
                }
            }
        }
        val etymologies = meanings.mapNotNull { it.etymologyId }.distinct().mapNotNull(::etymology)
        val phrases = db.rawQuery(
            """SELECT p.word FROM phrase x JOIN word p ON p.id = x.phrase_id WHERE x.word_id = ?
               ORDER BY EXISTS (SELECT 1 FROM meaning m WHERE m.word_id = p.id
                                AND (m.labels LIKE '%idiomatic%' OR m.pos IN ('phrase', 'proverb'))) DESC,
                        p.priority DESC, p.norm
               LIMIT $PHRASE_LIMIT""",
            arrayOf(wordId.toString()),
        ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        val examples = db.rawQuery(
            "SELECT sentence, figurative FROM phrase_example WHERE word_id = ? ORDER BY figurative DESC, length(sentence)",
            arrayOf(wordId.toString()),
        ).use { c -> buildList { while (c.moveToNext()) add(UsageExample(c.getString(0), c.getInt(1) == 1)) } }
        val usageNotes = db.rawQuery("SELECT text FROM usage_note WHERE word_id = ?", arrayOf(wordId.toString()))
            .use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }
        return Entry(word, ipa, meanings, etymologies, phrases, examples, usageNotes)
    }

    /**
     * The entry a tapped word leads to: among the exact spelling, other capitalizations and base forms
     * (ran -> run, geese -> goose), the most common one, so a rare homograph does not hide the word meant.
     */
    override fun resolve(token: String): String? {
        val key = normalize(token)
        if (key.isEmpty()) return null
        val sql = """
            SELECT word FROM (
                SELECT word, priority, word = ? AS exact FROM word WHERE norm = ?
                UNION ALL
                SELECT w.word, w.priority, 0 FROM form f JOIN word w ON w.id = f.word_id WHERE f.norm = ?
            ) ORDER BY priority DESC, exact DESC LIMIT 1
        """.trimIndent()
        return db.rawQuery(sql, arrayOf(token, key, key)).use { if (it.moveToFirst()) it.getString(0) else null }
    }

    private fun sourcesOf(meaningId: Long): List<SourceText> =
        db.rawQuery("SELECT source, definition FROM meaning_source WHERE meaning_id = ?", arrayOf(meaningId.toString())).use { c ->
            buildList { while (c.moveToNext()) add(SourceText(c.getString(0), c.getString(1))) }
        }

    private fun etymology(id: Long): Etymology? =
        db.rawQuery("SELECT text, steps, source FROM etymology WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (!c.moveToFirst()) return null
            val steps = c.getString(1)?.let { json ->
                val array = JSONArray(json)
                List(array.length()) {
                    val step = array.getJSONObject(it)
                    EtymologyStep(step.getString("form"), step.getString("note"), step.optBoolean("uncertain"))
                }
            }.orEmpty()
            Etymology(id, c.getString(0), steps, c.getString(2))
        }

    private fun stringList(json: String): List<String> {
        val array = JSONArray(json)
        return List(array.length()) { array.getString(it) }
    }

    companion object {
        const val FILE_NAME = "dictionary.db"
        private const val SCHEMA_VERSION = "1"
        private const val WORD_LIMIT = 30
        private const val MEANING_LIMIT = 25
        private const val PHRASE_LIMIT = 60

        /** Copied over USB during development; part of the OS image later. Private to this app. */
        fun file(context: Context) = File(context.getExternalFilesDir(null), FILE_NAME)

        @Volatile private var instance: Dictionary? = null

        /**
         * Null when the dictionary file has not been installed on this device yet. Throws [DamagedDictionary] when
         * it is incomplete or damaged, e.g. opened while still being copied; it is then left in place, and opening
         * again after the copy finishes works.
         */
        fun get(context: Context): Dictionary? =
            instance ?: synchronized(this) { instance ?: open(context.applicationContext)?.also { instance = it } }

        private fun open(context: Context): Dictionary? {
            val file = file(context)
            if (!file.exists()) return null
            // Android's default error handler deletes a database it finds damaged: never let it delete the dictionary.
            val db = try {
                SQLiteDatabase.openDatabase(
                    file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
                    DatabaseErrorHandler { },
                )
            } catch (e: SQLiteException) {
                throw DamagedDictionary(e)
            }
            val version = try {
                db.rawQuery("SELECT value FROM meta WHERE key = 'schema_version'", null).use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            } catch (e: SQLiteException) {
                db.close()
                throw DamagedDictionary(e)
            }
            check(version == SCHEMA_VERSION) { db.close(); "dictionary file has schema $version, this app reads $SCHEMA_VERSION" }
            return Dictionary(db)
        }
    }
}

/** The dictionary file is there but cannot be read: incomplete (still copying) or damaged. */
class DamagedDictionary(cause: Throwable) : Exception("dictionary.db cannot be read", cause)
