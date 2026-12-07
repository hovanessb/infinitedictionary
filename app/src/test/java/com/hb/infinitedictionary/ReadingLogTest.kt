package com.hb.infinitedictionary

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingLogTest {
    private val today = LocalDate.of(2026, 12, 7)
    private val log = ReadingLog(InMemoryCounts()) { today }

    @Test fun countsAddUpPerDay() {
        log.wordLookedUp()
        log.wordLookedUp()
        log.definitionsRead(3)
        log.derivationsRead(1)
        assertEquals(DayCounts(today, words = 2, definitions = 3, derivations = 1), log.today())
    }

    @Test fun eachDayIsKeptSeparatelyNewestFirst() {
        var day = today
        val log = ReadingLog(InMemoryCounts()) { day }
        log.wordLookedUp()
        day = today.plusDays(1)
        log.wordLookedUp(); log.wordLookedUp()
        assertEquals(listOf(2, 1), log.history().map { it.words })
    }

    @Test fun zeroAndNegativeAmountsAreIgnored() {
        log.definitionsRead(0)
        log.definitionsRead(-4)
        assertEquals(0, log.today().definitions)
    }
}
