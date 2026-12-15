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

    /** Descriptions sharing no words with the answers, and words any good answer list should include. */
    private val cases = mapOf(
        "refusing to change your mind" to setOf("obstinate", "stubborn", "headstrong", "pigheaded", "mulish", "bullheaded", "intransigent", "obdurate", "inflexible", "unyielding"),
        "someone who refuses to change their mind" to setOf("diehard", "die-hard", "hardliner", "mule", "bitter-ender", "standpatter", "obstinate", "stubborn"),
        "a feeling of great happiness" to setOf("joy", "elation", "bliss", "euphoria", "delight", "ecstasy", "rapture", "happiness"),
        "fear of small enclosed spaces" to setOf("claustrophobia", "claustrophobic"),
        "a person who loves books" to setOf("bibliophile", "bookworm", "booklover", "bibliomaniac"),
        "unable to fall asleep" to setOf("insomnia", "insomniac", "sleepless", "wakeful"),
        "happening once every year" to setOf("annual", "yearly", "annually"),
    )

    @Test fun findsWordsByMeaningWithNoWordsInCommon() {
        val search = SemanticSearch.get(context)
        assumeTrue("EmbeddingGemma or dictionary.vec not installed", search != null)
        val dictionary = Dictionary.get(context)!!
        val misses = cases.filter { (query, expected) ->
            val start = System.nanoTime()
            val words = dictionary.summariesOf(search!!.search(query, 30).map { it.first }).map { it.word.lowercase() }
            println("semantic search took ${(System.nanoTime() - start) / 1_000_000} ms for \"$query\": ${words.take(8)}")
            words.none { it in expected }
        }.keys
        assertTrue("no expected word in the top 30 for: $misses", misses.isEmpty())
    }
}
