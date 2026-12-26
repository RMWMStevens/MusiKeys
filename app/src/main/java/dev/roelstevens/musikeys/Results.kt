package dev.roelstevens.musikeys

/** Why a song stopped, with the same numbers as in the C++ rules. */
enum class Reason { None, Missed, TooEarly, TooLate, WrongColumn, Stopped, LetGo, Finished }

fun starsFor(hits: Int, total: Int): Int = when {
    total <= 0 -> 0
    hits >= total -> 3
    hits * 100 >= total * 65 -> 2
    hits * 100 >= total * 25 -> 1
    else -> 0
}

/** The result of a song against the best one kept, both as a whole percentage. */
data class Outcome(val percent: Int, val best: Int, val isNewBest: Boolean)

/** Only a better result replaces the best one. */
fun outcome(storedBest: Int, hits: Int, total: Int): Outcome {
    val percent = if (total <= 0) 0 else hits * 100 / total
    return Outcome(percent, maxOf(storedBest, percent), percent > storedBest)
}
