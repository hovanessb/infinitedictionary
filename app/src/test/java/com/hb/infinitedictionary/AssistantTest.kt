package com.hb.infinitedictionary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantTest {
    private fun meaning(pos: String, plain: String?, definition: String) =
        Meaning(pos, plain, definition, null, null, emptyList(), emptyList(), etymologyId = 1)

    private val obstinate = Entry(
        "obstinate", "/ˈɒb.stɪ.nət/",
        listOf(meaning("adjective", "refusing to change your mind", "Stubbornly adhering to an opinion."),
               meaning("verb", null, "persist stubbornly")),
        listOf(Etymology(1, "From Latin obstinātus.", emptyList())),
    )

    /** A small stand-in for the dictionary. */
    private val lexicon = object : Lexicon {
        val entries = mapOf("obstinate" to obstinate, "ice" to Entry("ice", null, listOf(meaning("noun", "frozen water", "Water frozen into a solid.")), emptyList()),
                            "break the ice" to Entry("break the ice", null, listOf(meaning("verb", "to make people relax", "To start a conversation.")), emptyList()),
                            "meeting" to Entry("meeting", null, listOf(meaning("noun", "a gathering", "A gathering of people.")), emptyList()))
        override fun entry(word: String) = entries[word]
        override fun resolve(token: String) = token.lowercase().takeIf { it in entries }
        override fun phrase(text: String) = text.lowercase().takeIf { " " in it && it in entries }
    }

    @Test fun aboutWordGivesGemmaTheEntryAndMarksPlainVersions() {
        val prompt = Grounding.aboutWord(obstinate, "Is it formal?", others = emptyList())
        assertTrue(prompt.contains("obstinate"))
        assertTrue(prompt.contains("refusing to change your mind"))
        assertTrue(prompt.contains("Stubbornly adhering to an opinion."))
        assertTrue(prompt.contains("From Latin obstinātus."))
        assertTrue(prompt.endsWith("Question: Is it formal?"))
    }

    @Test fun groundingAlwaysFitsTheModelsWindow() {
        val huge = obstinate.copy(meanings = List(400) { meaning("noun", "plain $it", "a long definition ".repeat(20)) })
        assertTrue(Grounding.aboutWord(huge, "?", listOf(huge, huge)).length <= Grounding.MAX_CHARS)
    }

    @Test fun sentenceAnalysisFindsIdiomsBeforeSingleWords() {
        val analysis = SentenceAnalysis.of("They had to break the ice at the meeting.", lexicon)
        assertEquals(listOf("break the ice", "meeting"), analysis.map { it.word })
    }

    @Test fun sentenceAnalysisSkipsWordsWithoutAnEntry() {
        assertEquals(listOf("obstinate"), SentenceAnalysis.of("Zorbly obstinate.", lexicon).map { it.word })
    }

    @Test fun guardDeclinesTheExcludedSubjectInQuestionsAndReplies() {
        val guard = ReplyGuard(listOf("scientolog", "\\bthetans?\\b"))
        assertTrue(guard.blocks("What does Scientology say?"))
        assertTrue(guard.blocks("A thetan is…"))
        assertFalse(guard.blocks("Theta is a Greek letter."))
    }

    @Test fun guardReadsTheEncodedTermList() {
        val encoded = java.util.Base64.getEncoder().encodeToString("# comment\nscientolog\n\n".toByteArray())
        assertTrue(ReplyGuard.decode(encoded).blocks("scientologist"))
    }
}
