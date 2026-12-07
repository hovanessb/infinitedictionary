package com.hb.infinitedictionary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrailTest {
    @Test fun followingWordsBuildsATrailAndBackWalksItInReverse() {
        val trail = Trail().start("obstinate").follow("tenaciously").follow("tenacious")
        assertEquals(listOf("obstinate", "tenaciously", "tenacious"), trail.words)
        assertEquals("tenaciously", trail.back().current)
        assertEquals("obstinate", trail.back().back().current)
        assertNull(trail.back().back().back().current)
    }

    @Test fun jumpingToACrumbDropsEverythingAfterIt() {
        val trail = Trail().start("a").follow("b").follow("c").follow("d")
        assertEquals(listOf("a", "b"), trail.jumpTo(1).words)
    }

    @Test fun followingTheCurrentWordAgainDoesNothing() {
        assertEquals(listOf("a"), Trail().start("a").follow("a").words)
    }

    @Test fun startingAFreshSearchReplacesTheTrail() {
        assertEquals(listOf("x"), Trail().start("a").follow("b").start("x").words)
    }
}
