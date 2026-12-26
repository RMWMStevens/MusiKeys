package dev.roelstevens.musikeys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResultsTest {
    @Test
    fun starsFor_atEachMark_givesTheNextStar() {
        val expected = mapOf(0 to 0, 46 to 0, 47 to 1, 120 to 1, 121 to 2, 185 to 2, 186 to 3)
        for ((hits, stars) in expected) assertEquals("$hits of 186", stars, starsFor(hits, 186))
    }

    @Test
    fun starsInRound_afterRound1_keepsThe3Stars() {
        assertEquals(1, starsInRound(round = 1, hits = 47, total = 186))
        assertEquals(3, starsInRound(round = 2, hits = 0, total = 186))
    }

    @Test
    fun bestRound_onlyAFurtherRound_replacesIt() {
        assertEquals(4, bestRound(stored = 4, round = 2))
        assertEquals(5, bestRound(stored = 4, round = 5))
    }

    @Test
    fun outcome_firstResult_isANewBest() {
        assertEquals(Outcome(percent = 68, best = 68, isNewBest = true), outcome(storedBest = 0, hits = 127, total = 186))
    }

    @Test
    fun outcome_onlyABetterResult_replacesTheBest() {
        assertFalse(outcome(storedBest = 68, hits = 93, total = 186).isNewBest)
        assertEquals(68, outcome(storedBest = 68, hits = 93, total = 186).best)
        assertFalse(outcome(storedBest = 68, hits = 127, total = 186).isNewBest)
        assertTrue(outcome(storedBest = 68, hits = 129, total = 186).isNewBest)
        assertEquals(69, outcome(storedBest = 68, hits = 129, total = 186).best)
    }

    @Test
    fun outcome_almostAll_isRoundedDown() {
        assertEquals(99, outcome(storedBest = 0, hits = 185, total = 186).percent)
    }
}
