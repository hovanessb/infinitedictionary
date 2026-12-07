package com.hb.infinitedictionary

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SearchTextTest {
    @Test fun normalizesCaseAccentsAndSpaces() =
        assertEquals("cafe au lait", normalize("  Café   AU lait "))

    @Test fun meaningQueryDropsFtsSyntax() =
        assertEquals("stubborn or near mule", meaningQuery("\"stubborn\" OR NEAR/2 -mule*".replace("/2", "")))

    @Test fun meaningQuerySplitsHyphensAndApostrophes() =
        assertEquals("self control s", meaningQuery("self-control's"))

    @Test fun meaningQueryNeedsThreeCharacters() {
        assertNull(meaningQuery("ab"))
        assertNull(meaningQuery("*\"-()"))
    }
}
