package dev.roelstevens.musikeys

/** Why a song stopped, with the same numbers as in the C++ rules. */
enum class Reason { None, Missed, TooEarly, TooLate, WrongColumn, Stopped, LetGo, Finished }

/** From how much of a song each star is earned, in percent. */
val STAR_MARKS = listOf(25, 65, 100)

fun starsFor(hits: Int, total: Int): Int =
    if (total <= 0) 0 else STAR_MARKS.count { hits * 100 >= total * it }

/** The stars of the round a song stopped in: the 3 of round 1 stay through the later rounds. */
fun starsInRound(round: Int, hits: Int, total: Int): Int = if (round > 1) 3 else starsFor(hits, total)

/**
 * The best round kept for a song: the furthest one the player was in when it stopped, with the song speed in
 * percent it was played at. [speed] is null for a round kept without one.
 */
data class BestRound(val round: Int, val speed: Int?)

/** A further round replaces the kept one, and the same round at a faster speed; a kept round without a speed
 * loses that tie. */
fun bestRound(stored: BestRound, round: Int, speed: Int): BestRound =
    if (round > stored.round || round == stored.round && speed > (stored.speed ?: 0)) BestRound(round, speed)
    else stored

/** The result of a song against the best one kept, both as a whole percentage. */
data class Outcome(val percent: Int, val best: Int, val isNewBest: Boolean)

/** Only a better result replaces the best one. */
fun outcome(storedBest: Int, hits: Int, total: Int): Outcome {
    val percent = if (total <= 0) 0 else hits * 100 / total
    return Outcome(percent, maxOf(storedBest, percent), percent > storedBest)
}
