package com.hb.infinitedictionary

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingLogTest {
    private var day = LocalDate.of(2026, 12, 8)
    private val log = ReadingLog(InMemoryCounts()) { day }

    @Test fun lookupsCountAutomatically() {
        log.wordLookedUp("ice"); log.wordLookedUp("ice")
        assertEquals(2, log.today().words)
    }

    @Test fun definitionsAndDerivationsCountOnlyWhenMarked() {
        log.mark(Mark.DEFINITION, "obstinate#adjective#0", true)
        log.mark(Mark.DERIVATION, "obstinate", true)
        assertEquals(DayCounts(day, words = 0, definitions = 1, derivations = 1), log.today())
    }

    @Test fun markingTwiceCountsOnceAndUnmarkingUndoes() {
        log.mark(Mark.DEFINITION, "a#noun#0", true)
        log.mark(Mark.DEFINITION, "a#noun#0", true)
        assertEquals(1, log.today().definitions)
        assertTrue(log.isMarked(Mark.DEFINITION, "a#noun#0"))
        log.mark(Mark.DEFINITION, "a#noun#0", false)
        assertEquals(0, log.today().definitions)
        assertFalse(log.isMarked(Mark.DEFINITION, "a#noun#0"))
    }

    @Test fun marksBelongToTheDayTheyWereMade() {
        log.mark(Mark.DEFINITION, "a#noun#0", true)
        day = day.plusDays(1)
        assertFalse(log.isMarked(Mark.DEFINITION, "a#noun#0"))
        log.mark(Mark.DEFINITION, "a#noun#0", true)
        assertEquals(listOf(1, 1), log.history().map { it.definitions })
    }

    @Test fun resetClearsEverything() {
        log.wordLookedUp("a"); log.mark(Mark.DERIVATION, "x", true)
        day = day.plusDays(1); log.wordLookedUp("b")
        log.reset()
        assertEquals(emptyList<DayCounts>(), log.history())
        assertEquals(DayCounts(day), log.today())
    }

    @Test fun eachCountListsItsWordsNewestFirst() {
        log.wordLookedUp("ice"); log.wordLookedUp("lucid"); log.wordLookedUp("ice")
        log.mark(Mark.DEFINITION, "lucid#adjective#1a2b", true)
        log.mark(Mark.DEFINITION, "lucid#adjective#3c4d", true)
        log.mark(Mark.DERIVATION, "ice", true)
        assertEquals(listOf("ice", "lucid"), log.words(day, null))
        assertEquals(listOf("lucid"), log.words(day, Mark.DEFINITION))
        assertEquals(listOf("ice"), log.words(day, Mark.DERIVATION))
        assertEquals(3, log.today().words)
        assertEquals(emptyList<String>(), log.words(day.minusDays(1), null))
    }
}
