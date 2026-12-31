package dev.roelstevens.musikeys

/** The orders of the song lists. Stored by place: keep the order, and add a new one at the end. */
enum class SongSort(val word: Int) {
    MostStars(R.string.most_stars_first),
    FewestStars(R.string.fewest_stars_first),
    AToZ(R.string.a_to_z),
    ZToA(R.string.z_to_a),
}

/** What stands in a list of songs: a song, or a heading. */
sealed interface Entry {
    data class Row(val song: Song) : Entry

    /** Above the songs still to earn. */
    data object Locked : Entry

    /** Above the songs of one level, when the list is in groups. */
    data class Group(val level: Level) : Entry
}

object SongOrder {
    /**
     * [songs] in [sort] order; songs with the same stars stand A to Z. [grouped]: first by level, each level that
     * has songs under its heading.
     */
    fun arrange(songs: List<Song>, sort: SongSort, grouped: Boolean, stars: (Song) -> Int): List<Entry> {
        val byTitle = compareBy<Song> { it.sortKey }
        val order = when (sort) {
            SongSort.MostStars -> compareByDescending(stars).then(byTitle)
            SongSort.FewestStars -> compareBy(stars).then(byTitle)
            SongSort.AToZ -> byTitle
            SongSort.ZToA -> byTitle.reversed()
        }
        val sorted = songs.sortedWith(order)
        if (!grouped) return sorted.map { Entry.Row(it) }
        val levels = sorted.groupBy { it.level }
        return Level.entries.flatMap { level ->
            val there = levels[level] ?: return@flatMap emptyList()
            listOf(Entry.Group(level)) + there.map { Entry.Row(it) }
        }
    }

    /** The number of song rows, without the headings between them. */
    fun countSongs(entries: List<Entry>) = entries.count { it is Entry.Row }

    /** The songs still to earn. They have no stars, so under both orders by stars they stand A to Z. */
    fun locked(songs: List<Song>, sort: SongSort, grouped: Boolean) = arrange(songs, sort, grouped) { 0 }

    /** The Songs screen: unlocked songs only, or search results with the locked ones under "Locked". */
    fun songs(
        open: List<Song>,
        locked: List<Song>,
        sort: SongSort,
        grouped: Boolean,
        searching: Boolean = true,
        stars: (Song) -> Int,
    ): List<Entry> {
        val unlocked = arrange(open, sort, grouped, stars)
        return if (!searching || locked.isEmpty()) unlocked else unlocked + Entry.Locked + locked(locked, sort, grouped)
    }
}
