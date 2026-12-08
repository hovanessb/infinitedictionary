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
        log.wordLookedUp(); log.wordLookedUp()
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
        log.wordLookedUp(); log.mark(Mark.DERIVATION, "x", true)
        day = day.plusDays(1); log.wordLookedUp()
        log.reset()
        assertEquals(emptyList<DayCounts>(), log.history())
        assertEquals(DayCounts(day), log.today())
    }
}
