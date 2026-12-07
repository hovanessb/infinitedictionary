package com.hb.infinitedictionary

import org.junit.Assert.assertEquals
import org.junit.Test

class EntryTest {
    private fun meaning(pos: String, text: String) =
        Meaning(pos, plain = null, definition = text, labels = null, example = null, synonyms = emptyList(),
                sources = emptyList(), etymologyId = null)

    @Test fun partOfSpeechWithMostMeaningsComesFirstAndOrderIsKeptWithin() {
        val entry = Entry("x", null, listOf(meaning("verb", "1"), meaning("noun", "2"), meaning("noun", "3")), emptyList())

        val groups = entry.byPartOfSpeech()

        assertEquals(listOf("noun", "verb"), groups.map { it.first })
        assertEquals(listOf("2", "3"), groups.first().second.map { it.definition })
    }

    @Test fun etymologiesFollowTheOrderTheyAreFirstUsed() {
        val first = meaning("noun", "a").copy(etymologyId = 7)
        val second = meaning("verb", "b").copy(etymologyId = 3)
        val entry = Entry("x", null, listOf(first, second), listOf(Etymology(3, "b", emptyList()), Etymology(7, "a", emptyList())))

        assertEquals(listOf(7L, 3L), entry.orderedEtymologies().map { it.id })
    }
}
