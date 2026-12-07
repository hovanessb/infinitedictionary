package com.hb.infinitedictionary

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Runs against the real dictionary file, pushed to the device before the tests. */
@RunWith(AndroidJUnit4::class)
class DictionaryTest {
    private val dictionary =
        checkNotNull(Dictionary.get(InstrumentationRegistry.getInstrumentation().targetContext)) { "push dictionary.db first" }

    private fun words(query: String) = dictionary.search(query).words.map { it.word }

    @Test fun exactWordComesFirst() = assertEquals("light", words("light").first())

    @Test fun functionWordsArePresent() {
        for (word in listOf("the", "of", "because")) assertEquals(word, words(word).first())
    }

    @Test fun irregularFormFindsBaseWord() = assertTrue("goose" in words("geese").take(3))

    @Test fun entryHasPronunciationPartsOfSpeechAndEtymology() {
        val entry = checkNotNull(dictionary.lookup("because"))
        assertNotNull(entry.ipa)
        assertTrue(entry.byPartOfSpeech().size >= 2)
        assertTrue(entry.etymologies.any { it.text?.startsWith("From Middle English") == true })
    }

    @Test fun mergedMeaningsKeepEveryDictionarysWording() {
        val sources = dictionary.lookup("obstinate")!!.meanings.flatMap { it.sources }.map { it.source }.toSet()
        assertEquals(setOf("wiktionary", "wordnet"), sources)
    }

    @Test fun searchesInsideDefinitions() = assertTrue(dictionary.search("unwilling to yield").meanings.isNotEmpty())

    @Test fun excludedSubjectIsAbsent() {
        // Searching may still find unrelated words that share letters (thetan -> thetanullwert, a maths term),
        // but nothing returned may mention the subject. The full term list is checked on the laptop at build time.
        val subject = Regex("scientolog|dianetic|\\bthetans?\\b|\\bL\\.? ?Ron Hubbard", RegexOption.IGNORE_CASE)
        for (query in listOf("scientology", "dianetics", "thetan", "hubbard", "auditing")) {
            val found = dictionary.search(query).let { it.words + it.meanings }
            val hits = found.filter { subject.containsMatchIn(it.word + " " + it.gloss) }
            assertEquals(query, emptyList<WordSummary>(), hits)
        }
        assertEquals(null, dictionary.lookup("Scientology"))
    }

    @Test fun tappedWordsLeadToTheirEntry() {
        assertEquals("run", dictionary.resolve("ran"))
        assertEquals("goose", dictionary.resolve("geese"))
        assertEquals("light", dictionary.resolve("Light"))
        assertEquals(null, dictionary.resolve("qqqzzz"))
    }

    @Test fun entriesListTheirIdioms() {
        assertTrue("kick the bucket" in dictionary.lookup("bucket")!!.phrases)
        assertTrue("break the ice" in dictionary.lookup("ice")!!.phrases)
    }

    @Test fun idiomsHaveRealExamples() {
        val examples = dictionary.lookup("break the ice")!!.examples
        assertTrue(examples.any { it.figurative })
        assertTrue(examples.all { it.sentence.contains("ice", ignoreCase = true) })
    }

    @Test fun hostileInputIsHarmless() {
        for (query in listOf("'", "\"", "*", "%", "a OR", "NEAR", "-x", "(abc", "'; DROP TABLE word; --", "\u0000")) {
            dictionary.search(query)
        }
        assertEquals("light", words("light").first())
    }
}
