package dev.roelstevens.musikeys

import kotlin.math.min

/** How much faster each round is than the one before, in percent of Normal; Speed-up adds as much in one song. */
const val ROUND_STEP = 15

/** The speeds of one round, in percent of Normal: at the first tile and at the last. */
data class RoundSpeed(val start: Int, val end: Int) {
    /** Whether the round after this one is faster: not once the song's top speed is reached. */
    fun fasterNext(top: Int) = end < top

    companion object {
        /**
         * Round [round], from 1, of a song played at [base] percent with its [top] speed. Every round starts
         * [ROUND_STEP] faster than the one before, which with [speedUp] is where that one ended. No speed is
         * over [top].
         */
        fun of(base: Int, round: Int, speedUp: Boolean, top: Int): RoundSpeed {
            val start = min(base + ROUND_STEP * (round - 1), top)
            return RoundSpeed(start, if (speedUp) min(start + ROUND_STEP, top) else start)
        }
    }
}
