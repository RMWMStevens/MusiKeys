package dev.roelstevens.musikeys

import org.junit.Assert.assertEquals
import org.junit.Test

class SongOrderTest {
    // Levels come from the ids: these two are Easy and Hard, a made-up id is Medium
    private val easy = Song.all.first { it.level == Level.Easy }.id
    private val hard = Song.all.first { it.level == Level.Hard }.id

    private fun song(title: String, id: String = title) = Song(id, title, "")

    private fun titles(entries: List<Entry>) = entries.map {
        when (it) {
            is Entry.Row -> it.song.title
            Entry.Locked -> "[Locked]"
            is Entry.Group -> "[${it.level}]"
        }
    }

    private val stars = mapOf("b" to 3, "A" to 1, "c" to 1)
    private val open = listOf(song("c"), song("b"), song("A"), song("d"))

    private fun arranged(sort: SongSort) = titles(SongOrder.arrange(open, sort, false) { stars[it.title] ?: 0 })

    @Test
    fun arrange_eachSort_sameStarsStandAToZ() {
        assertEquals(listOf("b", "A", "c", "d"), arranged(SongSort.MostStars))
        assertEquals(listOf("d", "A", "c", "b"), arranged(SongSort.FewestStars))
        assertEquals(listOf("A", "b", "c", "d"), arranged(SongSort.AToZ))
        assertEquals(listOf("d", "c", "b", "A"), arranged(SongSort.ZToA))
    }

    @Test
    fun arrange_accentsCaseAndPunctuation_doNotCount() {
        val songs = listOf("The Swan", "Étude", "o'Neill", "Oh! Susanna", "Onward", "fable").map { song(it) }
        assertEquals(
            listOf("Étude", "fable", "Oh! Susanna", "o'Neill", "Onward", "The Swan"),
            titles(SongOrder.arrange(songs, SongSort.AToZ, false) { 0 }),
        )
    }

    @Test
    fun locked_bothSortsByStars_standAToZ() {
        for (sort in listOf(SongSort.MostStars, SongSort.FewestStars, SongSort.AToZ)) {
            assertEquals(listOf("A", "b", "c", "d"), titles(SongOrder.locked(open, sort, false)))
        }
        assertEquals(listOf("d", "c", "b", "A"), titles(SongOrder.locked(open, SongSort.ZToA, false)))
    }

    @Test
    fun songs_inGroups_eachPartHasItsLevelsInOrderAndNoEmptyOne() {
        val unlocked = listOf(song("z", hard), song("y", easy), song("x", hard))
        val locked = listOf(song("w"), song("v", easy))
        assertEquals(
            listOf("[Easy]", "y", "[Hard]", "x", "z", "[Locked]", "[Easy]", "v", "[Medium]", "w"),
            titles(SongOrder.songs(unlocked, locked, SongSort.AToZ, true) { 0 }),
        )
    }

    @Test
    fun songs_noneLocked_hasNoLockedHeading() {
        assertEquals(listOf("b", "c"), titles(SongOrder.songs(open.take(2), emptyList(), SongSort.AToZ, false) { 0 }))
    }

    @Test
    fun songs_filtered_keepsOrderAndDropsEmptyHeadings() {
        val unlocked = listOf(song("Bach", easy), song("Other", hard))
        val locked = listOf(song("Bach locked", hard), song("Other locked", easy))
        val entries = SongOrder.songs(
            SongSearch.filter(unlocked, "bach"),
            SongSearch.filter(locked, "bach"),
            SongSort.AToZ,
            true,
        ) { 0 }
        assertEquals(listOf("[Easy]", "Bach", "[Locked]", "[Hard]", "Bach locked"), titles(entries))
        assertEquals(2, SongOrder.countSongs(entries))
    }

    @Test
    fun songs_notSearching_hasOnlyUnlockedSongs() {
        val entries = SongOrder.songs(open, listOf(song("locked")), SongSort.AToZ, false, searching = false) { 0 }
        assertEquals(listOf("A", "b", "c", "d"), titles(entries))
    }

    @Test
    fun countSongs_noResults_isZero() {
        assertEquals(0, SongOrder.countSongs(SongOrder.songs(emptyList(), emptyList(), SongSort.AToZ, true) { 0 }))
    }
}
