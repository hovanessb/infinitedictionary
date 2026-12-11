package com.hb.infinitedictionary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LevelTest {
    private fun m(text: String, pos: String = "verb", labels: String? = null, plain: Boolean = true, wordnet: Boolean = false) =
        Meaning(pos, if (plain) text else null, text, labels, null, emptyList(),
                listOf(SourceText(if (wordnet) "wordnet" else "wiktionary", text)), 1)

    private fun entry(vararg meanings: Meaning) = Entry(
        "run", null, meanings.toList(),
        listOf(Etymology(1, "From Old English rinnan, to flow. Compare Dutch rennen.", listOf(EtymologyStep("rinnan", "", false)))),
        phrases = (1..30).map { "run $it" }, usageNotes = listOf("note"),
    )

    @Test fun collegeShowsEverything() {
        val e = entry(m("one", labels = "obsolete"), m("two"))
        assertSame(e, Level.COLLEGE.view(e))
    }

    @Test fun oldAndRareSensesAreHiddenBelowCollege() {
        val e = entry(m("to flee from danger"), m("to curdle milk", labels = "obsolete, transitive"), m("to steal cattle", labels = "slang"))
        assertEquals(listOf("to flee from danger", "to steal cattle"), Level.HIGH_SCHOOL.view(e).meanings.map { it.definition })
        assertEquals(listOf("to flee from danger"), Level.KIDS.view(e).meanings.map { it.definition })
    }

    @Test fun kidsGetAtMostThreePerPartOfSpeechPreferringCommonOnes() {
        val e = entry(
            m("to manage a business"), m("to operate a machine"), m("to compete in an election"),
            m("to flow as a liquid", wordnet = true), m("a running pace", pos = "noun"), m("a trip in a vehicle", pos = "noun"),
        )
        val kids = Level.KIDS.view(e).meanings
        assertEquals(3, kids.count { it.partOfSpeech == "verb" })
        assertTrue(kids.any { it.definition == "to flow as a liquid" })
        assertEquals(2, kids.count { it.partOfSpeech == "noun" })
        // shown in the dictionary's order
        assertEquals(listOf("to manage a business", "to operate a machine", "to flow as a liquid"),
                     kids.filter { it.partOfSpeech == "verb" }.map { it.definition })
    }

    @Test fun nearDuplicateMeaningsAreSkipped() {
        val e = entry(m("to move fast on your feet"), m("to move very fast"), m("to manage a business"))
        assertEquals(listOf("to move fast on your feet", "to manage a business"), Level.KIDS.view(e).meanings.map { it.definition })
    }

    @Test fun aWordWithOnlyOldSensesStillShowsSomething() {
        val e = entry(m("gladly", pos = "adverb", labels = "archaic"))
        assertEquals(1, Level.KIDS.view(e).meanings.size)
    }

    @Test fun kidsGetAOneLineOriginAndFewerExtras() {
        val kids = Level.KIDS.view(entry(m("to flee")))
        assertEquals("From Old English rinnan, to flow.", kids.etymologies.single().text)
        assertTrue(kids.etymologies.single().steps.isEmpty())
        assertEquals(8, kids.phrases.size)
        assertTrue(kids.usageNotes.isEmpty())
        assertEquals(20, Level.HIGH_SCHOOL.view(entry(m("to flee"))).phrases.size)
        assertNull(Level.entries.firstOrNull { it.maxPerPart < 1 })
    }
}
