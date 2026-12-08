package com.hb.infinitedictionary

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Needs the EmbeddingGemma model and dictionary.vec on the device; skipped otherwise. */
@RunWith(AndroidJUnit4::class)
class SemanticSearchTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun findsWordsByMeaningWithNoWordsInCommon() {
        val search = SemanticSearch.get(context)
        assumeTrue("EmbeddingGemma or dictionary.vec not installed", search != null)
        val dictionary = Dictionary.get(context)!!
        val start = System.nanoTime()
        val ids = search!!.search("someone who refuses to change their mind", 30).map { it.first }
        val millis = (System.nanoTime() - start) / 1_000_000
        val words = dictionary.summariesOf(ids).map { it.word.lowercase() }
        println("semantic search took $millis ms: ${words.take(12)}")
        assertTrue("got $words", words.any { it in setOf("obstinate", "stubborn", "headstrong", "pigheaded", "mulish", "bullheaded", "intransigent", "obdurate") })
    }
}
