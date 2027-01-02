package dev.roelstevens.musikeys

import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private val songs = listOf(
    Song("a", "Álpha", "One"), Song("b", "Bravo", "Two"), Song("c", "Charlie", "Three"),
    Song("d", "Delta", "Four"), Song("e", "Echo", "Five"), Song("f", "Foxtrot", "Six"),
)

private fun play(
    song: String = "a",
    hits: Int = 50,
    total: Int = 100,
    round: Int = 1,
    reason: Reason = Reason.Missed,
    ms: Long = 1000,
    speed: Int = 100,
) = Play("2026-12-27T20:00:00+01:00", song, speed, round, hits, total, ms, reason)

class PlaysTest {
    // The file is what is tested here
    @get:Rule
    val folder = TemporaryFolder()

    private val file by lazy { File(folder.root, Plays.NAME) }

    @Test
    fun line_holdsTheWholePlay_andReadsBack() {
        val play = play(song = "ode_to_joy", hits = 12, total = 200, round = 2, ms = 5321, speed = 125)

        assertEquals("2026-12-27T20:00:00+01:00\tode_to_joy\t125\t2\t12\t200\t5321\tMissed", play.line())
        assertEquals(play, Play.of(play.line()))
    }

    @Test
    fun line_cutOffAnywhere_isNoPlay() {
        for (reason in Reason.entries) {
            val line = play(reason = reason).line()
            for (length in line.indices) assertNull(line.take(length), Play.of(line.take(length)))
        }
    }

    @Test
    fun line_withNumbersThatCannotBe_isNoPlay() {
        assertNull(Play.of(play(hits = 101).line()))
        assertNull(Play.of(play(total = 0, hits = 0).line()))
        assertNull(Play.of(play(round = 0).line()))
        assertNull(Play.of(play(ms = -1).line()))
        assertNull(Play.of("x".repeat(20)))
    }

    @Test
    fun add_keepsTheLinesThere_andStartsItsOwnAfterAHalfWrittenOne() {
        val plays = Plays(file)
        assertEquals(emptyList<Play>(), plays.read())
        plays.add(play("a"))
        file.appendText("damaged\n" + play("b").line().dropLast(3))
        val before = file.readText()

        plays.add(play("c"))

        assertEquals(before + "\n" + play("c").line() + "\n", file.readText())
        assertEquals(listOf("a", "c"), plays.read().map { it.song })
    }

    @Test
    fun read_overTheByteLimit_throwsIOException() {
        val plays = Plays(file)
        plays.add(play("a"))

        assertThrows(IOException::class.java) { plays.read(file.length() - 1) }
        assertEquals(listOf("a"), plays.read().map { it.song })
    }

    @Test
    fun totals_countEveryLine_alsoUnder10Percent_andASongThatIsGone() {
        val totals = totalsOf(
            listOf(
                play("a", hits = 9, ms = 1000),
                play("gone", hits = 100, reason = Reason.Finished, ms = 2000),
                play("b", hits = 100, reason = Reason.Finished, ms = 3000),
                play("b", hits = 100, round = 2, reason = Reason.Finished, ms = 4000),
            ),
            songs,
        )

        assertEquals(10_000L, totals.ms)
        assertEquals(309L, totals.tiles)
        assertEquals(3, totals.plays)
        assertEquals(3, totals.whole)
        // The gone song counts in the totals, not in the lists
        assertEquals(listOf("b"), totals.mostPlayed.map { it.song.id })
    }

    @Test
    fun longestRun_goesOnThroughTheRoundsOfOneSong() {
        val whole = play("a", hits = 100, reason = Reason.Finished)
        val three = totalsOf(listOf(whole, whole.copy(round = 2), play("a", hits = 30, round = 3)), songs)
        assertEquals(Run(230, songs[0]), three.run)

        // The same song started again
        val again = totalsOf(listOf(whole, play("a", hits = 30)), songs)
        assertEquals(100, again.run.tiles)

        // Another song between
        val between = totalsOf(listOf(whole, play("b", hits = 5), whole.copy(round = 2, hits = 40)), songs)
        assertEquals(100, between.run.tiles)

        // A round that was not whole does not carry over
        val broken = totalsOf(listOf(play("a", hits = 90), play("a", hits = 30, round = 2)), songs)
        assertEquals(90, broken.run.tiles)

        assertEquals(Run(0, null), totalsOf(emptyList(), songs).run)
    }

    @Test
    fun mostPlayed_countsRoundsFrom10Percent_five_sameNumberAToZ() {
        fun times(song: String, count: Int, hits: Int = 10) = List(count) { play(song, hits = hits) }
        val totals = totalsOf(
            times("a", 2) + times("a", 3, hits = 9) + times("b", 2) + times("c", 4) + times("d", 1) +
                times("e", 1) + times("f", 1) + play("d", hits = 100, round = 2, reason = Reason.Finished),
            songs,
        )

        assertEquals(
            listOf("c" to 4, "a" to 2, "b" to 2, "d" to 2, "e" to 1),
            totals.mostPlayed.map { it.song.id to it.value },
        )
    }

    @Test
    fun hardest_isTheLowestAverageInRound1_from3Tries() {
        fun tries(song: String, vararg hits: Int) = hits.map { play(song, hits = it) }
        val totals = totalsOf(
            // Two tries are too few
            tries("a", 1, 1) +
                // Tries under 10% count: 5, 5 and 50 make 20
                tries("b", 5, 5, 50) +
                // Stopped by the player, and a later round: neither counts, so 30
                tries("c", 30, 30, 30) + play("c", hits = 1, reason = Reason.Stopped) +
                play("c", hits = 1, round = 2) +
                // The same average as c, after it A to Z
                tries("d", 20, 30, 40) + tries("e", 90, 90, 90) + tries("gone", 1, 1, 1),
            songs,
        )

        assertEquals(listOf("b" to 20, "c" to 30, "d" to 30), totals.hardest.map { it.song.id to it.value })
    }

    @Test
    fun bestSongs_furthestRound_thenSpeed_thenPercentage_thenAToZ() {
        fun best(id: Int, round: Int, speed: Int? = null, percent: Int = 100) =
            SongBest(songs[id], BestRound(round, speed), percent)
        val furthest = bestSongs(listOf(best(0, 3, 100), best(1, 5), best(2, 5, 75), best(3, 1, percent = 80)))
        assertEquals(listOf("c", "b", "a"), furthest.map { it.song.id })

        val percent = bestSongs(listOf(best(0, 1, percent = 40), best(1, 1, percent = 90), best(2, 1, percent = 40)))
        assertEquals(listOf("b", "a", "c"), percent.map { it.song.id })

        // Without a result a song is left out
        assertEquals(emptyList<SongBest>(), bestSongs(listOf(best(0, 1, percent = 0))))
    }

    @Test
    fun songsByStars_countsEachSongOnce() {
        val stars = mapOf("a" to 3, "b" to 3, "c" to 1)

        assertEquals(listOf(2, 0, 1, 3), songsByStars(songs) { stars[it.id] ?: 0 })
    }

    @Test
    fun timePlayed_underAndOverAnHour_showsMinutesOrHoursToo() {
        assertEquals("0 min", timePlayed(59_999))
        assertEquals("48 min", timePlayed(48 * 60_000L))
        assertEquals("1 h 48 min", timePlayed(108 * 60_000L + 59_000))
    }

    @Test
    fun grouped_thousands_getAComma() {
        assertEquals("10,360", grouped(10_360))
    }
}
