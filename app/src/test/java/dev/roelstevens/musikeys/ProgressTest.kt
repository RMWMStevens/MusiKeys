package dev.roelstevens.musikeys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressTest {
    /** A save: the best results and the opened songs, as the two files of the app keep them. */
    private class Save(best: Map<String, Int> = emptyMap(), opened: Set<String> = emptySet()) {
        val best = best.toMutableMap()
        val opened = opened.toMutableSet()
        val progress = Progress({ this.best[it] ?: 0 }, { it in this.opened }, { this.opened.add(it) })
    }

    private val toEarn = Song.all.filter { it.toEarn }
    private val first = Song.all.filterNot { it.toEarn }
    private val allStars = 3 * Song.all.size

    /** Best results worth [stars] stars: 3 for a finished song, 2 from 65%, 1 from 25%. */
    private fun worth(stars: Int): Map<String, Int> {
        val best = Song.all.map { it.id }.zip(List(stars / 3) { 100 }).toMap()
        val rest = stars % 3
        return if (rest == 0) best else best + (Song.all[stars / 3].id to if (rest == 1) 25 else 65)
    }

    private fun opened(count: Int) = toEarn.take(count).map { it.id }.toSet()

    @Test
    fun openings_everyThreeStarsOpenOneSong_unusedOnesStay() {
        // Per number of stars: the openings with 0, 1, 2, 3, 4 and 5 songs opened. With every song finished
        // they stop at the songs left
        val expected = mapOf(
            0 to listOf(0, 0, 0, 0, 0, 0),
            2 to listOf(0, 0, 0, 0, 0, 0),
            3 to listOf(1, 0, 0, 0, 0, 0),
            8 to listOf(2, 1, 0, 0, 0, 0),
            allStars to List(6) { toEarn.size - it },
        )
        for ((stars, openings) in expected) {
            val saves = openings.indices.map { Save(worth(stars), opened(it)) }
            for (save in saves) assertEquals(stars, save.progress.stars)
            assertEquals("$stars stars", openings, saves.map { it.progress.openings })
        }
    }

    @Test
    fun open_firstSongsAreOpen_theOthersNeedThreeStars() {
        val save = Save(worth(2))

        assertTrue(first.all(save.progress::isOpen))
        assertEquals(toEarn, save.progress.locked)
        assertFalse(save.progress.open(toEarn[1]))
        assertEquals(emptySet<String>(), save.opened)
    }

    @Test
    fun open_savesTheSong_andItNeverLocksAgain() {
        val save = Save(worth(3))

        assertTrue(save.progress.open(toEarn[1]))

        assertEquals(setOf("canon_in_d"), save.opened)
        assertEquals(0, save.progress.openings)
        assertFalse(save.progress.open(toEarn[1]))
        assertFalse(save.progress.open(toEarn[2]))
        save.best.clear()
        assertTrue(save.progress.isOpen(toEarn[1]))
    }

    @Test
    fun count_starsThenSongsToOpenThenAllOpen() {
        assertEquals(Count.Stars(0), Save().progress.count())
        assertEquals(Count.Stars(2), Save(worth(2)).progress.count())
        assertEquals(Count.ToOpen(1), Save(worth(4)).progress.count())
        assertEquals(Count.ToOpen(2), Save(worth(8)).progress.count())
        assertEquals(Count.ToOpen(10), Save(worth(42), opened(4)).progress.count())
        // Never more than there are songs left
        assertEquals(Count.ToOpen(1), Save(worth(allStars), opened(toEarn.size - 1)).progress.count())
        assertEquals(Count.AllOpen, Save(worth(45), opened(toEarn.size)).progress.count())
    }

    @Test
    fun rowOpenings_perCount_isTheOpeningsOrNullWhenAllUnlocked() {
        assertEquals(0, Save(worth(2)).progress.count().rowOpenings)
        assertEquals(1, Save(worth(4)).progress.count().rowOpenings)
        assertEquals(2, Save(worth(8)).progress.count().rowOpenings)
        assertEquals(null, Save(worth(allStars), opened(toEarn.size)).progress.count().rowOpenings)
    }

    @Test
    fun after_aPlayThatEarnsAnOpening_saysSoAndTheStarsForTheNext() {
        assertEquals(After.NewOpening(1, towardsNext = 1), Save(worth(4)).progress.after(before = 0))
        assertEquals(After.NewOpening(2, towardsNext = 0), Save(worth(6)).progress.after(before = 1))
        // No song is left after these
        val oneLeft = Save(worth(allStars), opened(toEarn.size - 1))
        assertEquals(After.NewOpening(1, towardsNext = null), oneLeft.progress.after(before = 0))
    }

    @Test
    fun after_aPlayWithoutOne_saysHowManyStarsAreNeeded_untilNoSongIsLeft() {
        assertEquals(After.MoreStars(1), Save(worth(2)).progress.after(before = 0))
        // An older opening that is not used yet shows on Songs, not here
        assertEquals(After.MoreStars(2), Save(worth(4)).progress.after(before = 1))
        assertEquals(After.Nothing, Save(worth(42), opened(toEarn.size)).progress.after(before = 1))
        assertEquals(After.Nothing, Save(worth(45), opened(toEarn.size)).progress.after(before = 0))
    }

    @Test
    fun update_saveOfVersion1_keepsItsStars() {
        val save = Save(mapOf("fur_elise" to 70))

        assertEquals(2, save.progress.stars)
        assertTrue(first.all(save.progress::isOpen))
        assertEquals(Count.Stars(2), save.progress.count())
    }

    @Test
    fun update_saveWithNineSongs_keepsItsStarsAndTheyOpenSongs() {
        val save = Save(
            mapOf(
                "ode_to_joy" to 100, "minuet_in_g" to 64, "prelude_in_c" to 24, "fur_elise" to 65,
                "gymnopedie_1" to 25, "the_entertainer" to 99, "mountain_king" to 0, "rondo_alla_turca" to 100,
                "clair_de_lune" to 66,
            ),
        )

        assertEquals(14, save.progress.stars)
        assertEquals(4, save.progress.openings)
        assertTrue(first.all(save.progress::isOpen))
    }

    @Test
    fun update_saveWithOpenedSongs_keepsThemOpen() {
        val save = Save(mapOf("fur_elise" to 100), setOf("canon_in_d"))

        assertEquals(3, save.progress.stars)
        assertTrue(save.progress.isOpen(toEarn[1]))
        assertEquals(toEarn - toEarn[1], save.progress.locked)
        assertEquals(0, save.progress.openings)
    }

    // A best result and an opened song are saved under the song's ID: one that is gone loses both
    @Test
    fun update_everyIdThatWasEverInTheApp_isStillThere() {
        // Every id of the releases up to v0.1.5. A release with new songs adds theirs; no line is ever removed
        val everShipped = requireNotNull(javaClass.getResource("/shipped_song_ids.txt")).readText().lines()
            .filter { it.isNotBlank() }

        assertTrue(everShipped.size >= 224)
        assertEquals(emptyList<String>(), everShipped - Song.all.map { it.id }.toSet())
    }
}
