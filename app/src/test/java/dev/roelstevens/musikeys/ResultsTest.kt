package dev.roelstevens.musikeys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ResultsTest {
    @Test
    fun reason_inKotlinAndCpp_hasTheSameOrder() {
        val rules = File("src/main/cpp/core/game.h").readText()
        val names = Regex("""enum class Reason : int \{([^}]*)\}""").find(rules)!!.groupValues[1]
            .split(",").map { it.substringBefore("=").trim() }
        assertEquals(names, Reason.entries.map { it.name })
    }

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
    fun bestRound_onlyAFurtherRoundOrTheSameOneFaster_replacesIt() {
        val kept = BestRound(round = 4, speed = 100)
        assertEquals(kept, bestRound(kept, round = 2, speed = 125))
        assertEquals(BestRound(5, 80), bestRound(kept, round = 5, speed = 80))
        assertEquals(BestRound(4, 125), bestRound(kept, round = 4, speed = 125))
        assertEquals(kept, bestRound(kept, round = 4, speed = 80))
    }

    // A made-up save of a version that kept the round only
    @Test
    fun bestRound_keptWithoutASpeed_getsOneOnceThatRoundIsReachedAgain() {
        val kept = BestRound(round = 3, speed = null)
        assertEquals(kept, bestRound(kept, round = 2, speed = 125))
        assertEquals(BestRound(3, 80), bestRound(kept, round = 3, speed = 80))
        assertEquals(BestRound(4, 100), bestRound(kept, round = 4, speed = 100))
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
