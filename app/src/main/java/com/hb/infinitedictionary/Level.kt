package com.hb.infinitedictionary

import android.content.Context

/**
 * How much of each entry to show. College shows everything; the other levels keep the common meanings of each
 * part of speech, leave out old, rare and regional senses, and (for Kids) slang and offensive ones too. Nothing is
 * removed from the dictionary: the entry offers "Show all meanings".
 */
enum class Level(val maxPerPart: Int, private val hiddenLabels: Set<String>) {
    KIDS(3, OLD_OR_RARE + setOf("historical", "dated", "slang", "vulgar", "offensive", "derogatory", "pejorative",
                                "ethnic-slur", "slur", "euphemistic", "Internet", "nonstandard")),
    HIGH_SCHOOL(6, OLD_OR_RARE),
    COLLEGE(Int.MAX_VALUE, emptySet());

    val label get() = when (this) {
        KIDS -> R.string.level_kids
        HIGH_SCHOOL -> R.string.level_high_school
        COLLEGE -> R.string.level_college
    }
    val about get() = when (this) {
        KIDS -> R.string.level_kids_about
        HIGH_SCHOOL -> R.string.level_high_school_about
        COLLEGE -> R.string.level_college_about
    }

    /** Kids read the plain definitions only, with a one-line origin. */
    val simple get() = this == KIDS

    fun hides(meaning: Meaning) = meaning.labels?.split(',')?.any { it.trim() in hiddenLabels } == true

    /** The entry as this level shows it. */
    fun view(entry: Entry): Entry {
        if (this == COLLEGE) return entry
        var kept = entry.meanings.filterNot(::hides)
        // A word whose every sense is old or rare (e.g. "fain") would otherwise open empty.
        if (kept.isEmpty()) kept = entry.meanings
        val chosen = kept.groupBy { it.partOfSpeech }.values.flatMap(::choose).toSet()
        return entry.copy(
            meanings = entry.meanings.filter { it in chosen },
            etymologies = if (simple) entry.etymologies.map(::oneLine) else entry.etymologies,
            phrases = entry.phrases.take(if (simple) 8 else 20),
            examples = entry.examples.take(if (simple) 2 else 4),
            usageNotes = if (simple) emptyList() else entry.usageNotes,
        )
    }

    /**
     * The meanings to keep for one part of speech. Senses WordNet also lists are the common ones, so they come
     * first (Kids also prefer those with a plain definition); a meaning that mostly repeats one already chosen is
     * skipped, so "run" doesn't show three ways of saying "move fast". Shown in the dictionary's order.
     */
    private fun choose(meanings: List<Meaning>): List<Meaning> {
        val ranked = meanings.sortedWith(compareBy({ simple && it.plain == null }, { it.sources.none { s -> s.source == "wordnet" } }))
        val chosen = mutableListOf<Meaning>()
        val seen = mutableListOf<Set<String>>()
        for (meaning in ranked) {
            if (chosen.size == maxPerPart) break
            val words = contentWords(meaning.plain ?: meaning.definition)
            if (seen.any { overlaps(it, words) }) continue
            chosen += meaning
            seen += words
        }
        if (chosen.isEmpty()) chosen += ranked.take(maxPerPart)
        return meanings.filter { it in chosen }
    }

    companion object {
        private const val PREFS = "settings"
        private const val KEY = "level"

        fun load(context: Context): Level =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
                ?.let { name -> entries.firstOrNull { it.name == name } } ?: COLLEGE

        fun save(context: Context, level: Level) =
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, level.name).apply()
    }
}

private val OLD_OR_RARE = setOf("obsolete", "archaic", "rare", "uncommon", "dialectal")

private fun contentWords(text: String): Set<String> =
    text.lowercase().split(Regex("[^a-z]+")).filter { it.length >= 4 && it !in FUNCTION_WORDS }.toSet()

/** Two meanings say much the same thing when most of the shorter one's content words are in the other. */
private fun overlaps(a: Set<String>, b: Set<String>): Boolean {
    val smaller = minOf(a.size, b.size)
    return smaller > 0 && a.intersect(b).size * 2 >= smaller
}

/** The first sentence of the origin, without the chain of ancestors. */
private fun oneLine(etymology: Etymology): Etymology {
    val text = etymology.text?.let { Regex("^.+?[.;](?=\\s|$)").find(it)?.value ?: it }
    return etymology.copy(text = text, steps = if (text == null) etymology.steps.take(2) else emptyList())
}
