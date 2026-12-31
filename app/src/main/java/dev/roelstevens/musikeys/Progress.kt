package dev.roelstevens.musikeys

private const val STARS_A_SONG = 3

/**
 * What the player has earned: the stars of the best result of every song together, of which every 3 open 1
 * song of their choice. [best] gives a song's best result, [opened] whether it was opened and [save] keeps
 * that it is.
 */
class Progress(
    private val best: (id: String) -> Int,
    private val opened: (id: String) -> Boolean,
    private val save: (id: String) -> Unit,
) {
    /** The stars of a song's best result: a whole percentage, with the same marks as for the tiles of a play. */
    fun starsOf(song: Song) = starsFor(best(song.id), 100)

    val stars get() = Song.all.sumOf(::starsOf)

    fun isOpen(song: Song) = !song.toEarn || opened(song.id)

    /** The songs still to earn. */
    val locked get() = Song.all.filterNot(::isOpen)

    /** How many songs the stars can open now. */
    val openings get() =
        (stars / STARS_A_SONG - Song.all.count { it.toEarn && opened(it.id) }).coerceIn(0, locked.size)

    /** Stars towards the next song. */
    val towardsNext get() = stars % STARS_A_SONG

    /** Stars still needed for the next song. */
    val needed get() = STARS_A_SONG - towardsNext

    /** Opens a locked song when the stars allow it. */
    fun open(song: Song): Boolean {
        if (isOpen(song) || openings == 0) return false
        save(song.id)
        return true
    }

    /** What the Songs screen says above the list. */
    fun count(): Count = when {
        locked.isEmpty() -> Count.AllOpen
        openings > 0 -> Count.ToOpen(openings)
        else -> Count.Stars(towardsNext)
    }

    /** How many songs the bottom row can unlock: null when none are locked, 0 when the stars are not enough. */
    fun rowOpenings() = count().rowOpenings

    /** What the end screen says about a play. [before] is how many openings there were before it. */
    fun after(before: Int): After = when {
        openings > before -> After.NewOpening(openings, towardsNext.takeIf { openings < locked.size })
        openings < locked.size -> After.MoreStars(needed)
        else -> After.Nothing
    }
}

sealed interface Count {
    data class ToOpen(val songs: Int) : Count

    data class Stars(val towardsNext: Int) : Count

    data object AllOpen : Count
}

/** How many songs the bottom row can unlock for this count. */
val Count.rowOpenings: Int?
    get() = when (this) {
        is Count.ToOpen -> songs
        is Count.Stars -> 0
        Count.AllOpen -> null
    }

sealed interface After {
    /** The play brought an opening. [towardsNext] is null when no song is left after these. */
    data class NewOpening(val openings: Int, val towardsNext: Int?) : After

    data class MoreStars(val needed: Int) : After

    /** No song is left that more stars would open. */
    data object Nothing : After
}
