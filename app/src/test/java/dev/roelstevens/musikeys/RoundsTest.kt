package dev.roelstevens.musikeys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoundsTest {
    @Test
    fun of_noSpeedUp_eachRoundIsOneStepFaster() {
        assertEquals(RoundSpeed(100, 100), RoundSpeed.of(100, 1, false, 200))
        assertEquals(RoundSpeed(130, 130), RoundSpeed.of(100, 3, false, 200))
    }

    @Test
    fun of_speedUp_startsWhereTheRoundBeforeEnded() {
        val first = RoundSpeed.of(80, 1, true, 200)
        assertEquals(RoundSpeed(80, 95), first)
        assertEquals(first.end, RoundSpeed.of(80, 2, true, 200).start)
    }

    @Test
    fun of_nearTheTop_neverGoesOverIt() {
        assertEquals(RoundSpeed(145, 150), RoundSpeed.of(100, 4, true, 150))
        assertEquals(RoundSpeed(150, 150), RoundSpeed.of(100, 9, true, 150))
        assertEquals(RoundSpeed(150, 150), RoundSpeed.of(150, 1, false, 150))
    }

    @Test
    fun fasterNext_untilTheRoundEndsAtTheTop() {
        assertTrue(RoundSpeed(135, 135).fasterNext(150))
        assertFalse(RoundSpeed(145, 150).fasterNext(150))
    }
}
