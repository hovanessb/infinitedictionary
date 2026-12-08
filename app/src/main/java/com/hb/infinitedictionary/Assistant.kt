package com.hb.infinitedictionary

import java.util.Base64

/** What the assistant can look up. The dictionary implements it; tests use a small stand-in. */
interface Lexicon {
    fun entry(word: String): Entry?
    /** The entry a single word leads to, through spelling, capitalization or inflection. */
    fun resolve(token: String): String?
    /** A multi-word entry spelled exactly like this, such as "break the ice". */
    fun phrase(text: String): String?
}

/** Words too common to look up when analysing a sentence. Mirrors tools/plain_definitions.py. */
val FUNCTION_WORDS = """a an the of in on at to for from by with as and or nor but not no is are was were be been am
it its it's they them their there this that these those you your yours he she his her him we our us i me my
can can't cannot will won't would should could may might must shall do does did has have had one ones some any
all every each more most less than then when what who whom whose which where why how up down out off over own
way so too very just only also""".split(Regex("\\s+")).toSet()

private val TOKEN = Regex("\\p{L}[\\p{L}'’-]*")

/**
 * The text Gemma is given, built only from dictionary entries, so its answers rest on them.
 * Kept under [MAX_CHARS] because the on-device model has a context of about 4,000 tokens.
 */
object Grounding {
    const val MAX_CHARS = 6000

    val SYSTEM = """
        You are the assistant inside an offline English dictionary. Answer in plain, simple English, in at most
        120 words. Use only the dictionary entries you are given. If they do not answer the question, say so.
        Never invent the origin or history of a word: only repeat what an entry's etymology says.
        Lines marked "plain" are simplified wordings; lines marked "dictionary" are the source text.
        When you rely on an entry, name its headword.
        Do not discuss the subject this dictionary excludes; say the owner's own dictionary covers it.
    """.trimIndent()

    fun aboutWord(entry: Entry, question: String, others: List<Entry>): String =
        fit(listOf(entry) + others, "Question: $question")

    fun explainSentence(sentence: String, entries: List<Entry>): String =
        fit(entries, "Explain this sentence in plain English, and say which meaning each looked-up word has in it: \"$sentence\"")

    fun findWord(description: String, candidates: List<WordSummary>): String {
        val tail = "Which of these words best fit \"$description\"? Give up to five, best first, " +
            "each with one short line on how it differs from the others. Only choose from the list."
        val budget = MAX_CHARS - tail.length - 50
        val list = buildString {
            for (c in candidates) {
                val line = "- ${c.word} (${c.partsOfSpeech.joinToString()}): ${c.gloss}\n"
                if (length + line.length > budget) break
                append(line)
            }
        }
        return "Candidate words from the dictionary:\n$list\n$tail"
    }

    private fun fit(entries: List<Entry>, tail: String): String {
        val distinct = entries.distinctBy { it.word }
        val budget = (MAX_CHARS - tail.length - 60) / distinct.size.coerceAtLeast(1)
        val body = distinct.joinToString("\n") { describe(it, budget) }
        return "Dictionary entries:\n$body\n$tail".take(MAX_CHARS - tail.length - 1).let {
            if (it.endsWith(tail)) it else it.substringBeforeLast('\n') + "\n" + tail
        }
    }

    /** One entry, condensed, never longer than [budget] characters. */
    fun describe(entry: Entry, budget: Int): String = buildString {
        append("## ${entry.word}")
        entry.ipa?.let { append(" $it") }
        append('\n')
        for ((pos, meanings) in entry.byPartOfSpeech()) {
            if (length > budget) break
            append("$pos:\n")
            meanings.forEachIndexed { i, m ->
                val line = buildString {
                    append("${i + 1}. ")
                    m.labels?.let { append("($it) ") }
                    m.plain?.let { append("plain: $it; ") }
                    append("dictionary: ${m.definition}")
                    m.example?.let { append(" Example: $it") }
                    append('\n')
                }
                if (length + line.length > budget) return@forEachIndexed
                append(line)
            }
        }
        entry.orderedEtymologies().firstNotNullOfOrNull { it.text }?.let {
            val line = "Etymology: ${it.take(400)}\n"
            if (length + line.length <= budget) append(line)
        }
    }.take(budget)
}

/** The words of a sentence that have entries, longest idioms first, in reading order. */
object SentenceAnalysis {
    private const val LONGEST_PHRASE = 5

    fun of(sentence: String, lexicon: Lexicon): List<Entry> {
        val tokens = TOKEN.findAll(sentence).map { it.value.lowercase() }.toList()
        val found = linkedMapOf<String, Entry>()
        var i = 0
        while (i < tokens.size) {
            val phrase = (minOf(LONGEST_PHRASE, tokens.size - i) downTo 2).firstNotNullOfOrNull { n ->
                lexicon.phrase(tokens.subList(i, i + n).joinToString(" "))?.let { it to n }
            }
            if (phrase != null) {
                lexicon.entry(phrase.first)?.let { found.putIfAbsent(it.word, it) }
                i += phrase.second
                continue
            }
            val token = tokens[i]
            if (token !in FUNCTION_WORDS && token.length >= 3) {
                lexicon.resolve(token)?.let(lexicon::entry)?.let { found.putIfAbsent(it.word, it) }
            }
            i++
        }
        return found.values.toList()
    }

    /** Other dictionary words named in a question, for comparisons ("obstinate or stubborn?"). */
    fun mentioned(question: String, except: String, lexicon: Lexicon, limit: Int = 2): List<Entry> =
        TOKEN.findAll(question).map { it.value.lowercase() }
            .filter { it !in FUNCTION_WORDS && it.length >= 3 && it != except.lowercase() }
            .mapNotNull { lexicon.resolve(it) }.filter { it != except }.distinct()
            .mapNotNull(lexicon::entry).take(limit).toList()
}

/** Declines the excluded subject in questions and answers. The term list is added to the app at build time. */
class ReplyGuard(patterns: List<String>) {
    private val subject = patterns.joinToString("|") { "(?:$it)" }.toRegex(RegexOption.IGNORE_CASE)

    fun blocks(text: String) = subject.containsMatchIn(text)

    companion object {
        const val ASSET = "excluded_terms.b64"

        fun decode(base64: String) = ReplyGuard(
            String(Base64.getDecoder().decode(base64.trim())).lines().map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") },
        )
    }
}
