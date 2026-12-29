package dev.roelstevens.musikeys

import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What every song file's tiles and columns must be. Tests run in the app/ folder. */
class SongTilesTest {
    /** [column] is null for a note that plays by itself. */
    private class Note(val start: Double, val pitch: Int, val column: Int?)

    private class Tile(val pitch: Int, val column: Int)

    /** What a placement loses: moves against the melody first, then jumps that move only one column. */
    private data class Cost(val against: Int = 0, val short: Int = 0) : Comparable<Cost> {
        operator fun plus(other: Cost) = Cost(against + other.against, short + other.short)

        override fun compareTo(other: Cost) = compareValuesBy(this, other, Cost::against, Cost::short)
    }

    private val songs = File("src/main/assets/songs").listFiles()!!.sorted().associate { file ->
        file.nameWithoutExtension to file.readLines()
            .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("pedal") && !it.startsWith("top ") }
            .map { line ->
                val (start, _, pitch, column) = line.split(" ")
                Note(start.toDouble(), pitch.toInt(), column.toIntOrNull())
            }
    }

    /** The tiles in song order, each with the pitch of its highest note. */
    private fun tiles(notes: List<Note>) = notes.filter { it.column != null }.groupBy { it.start }.toSortedMap()
        .map { (_, chord) -> Tile(chord.maxOf { it.pitch }, chord.first().column!!) }

    /** The tiles, in groups of neighbours with one pitch. */
    private fun runs(tiles: List<Tile>) = tiles.fold(mutableListOf<MutableList<Tile>>()) { runs, tile ->
        if (runs.lastOrNull()?.last()?.pitch == tile.pitch) runs.last() += tile else runs += mutableListOf(tile)
        runs
    }

    private fun cost(before: Tile, tile: Tile): Cost {
        if (before.pitch == tile.pitch) return Cost()
        val move = tile.column - before.column
        if (move == 0 || (move > 0) != (tile.pitch > before.pitch)) return Cost(against = 1)
        return Cost(short = if (abs(tile.pitch - before.pitch) >= 3 && abs(move) < 2) 1 else 0)
    }

    /** The least any placement of these tiles can lose, under the rules for one note again and again. */
    private fun least(tiles: List<Tile>): Cost {
        // The last tile of the placement so far, by its column
        var best = mapOf<Int, Pair<Tile?, Cost>>(0 to (null to Cost()))
        for (run in runs(tiles)) {
            val next = mutableMapOf<Int, Pair<Tile?, Cost>>()
            val pitch = run.first().pitch
            for ((before, lost) in best.values) {
                for (first in 1..4) {
                    for (second in 1..4) {
                        if ((second != first) != (run.size >= 4)) continue
                        if (before?.column == first) continue
                        val last = Tile(pitch, if (run.size % 2 == 0) second else first)
                        val total = lost + (before?.let { cost(it, Tile(pitch, first)) } ?: Cost())
                        val known = next[last.column]
                        if (known == null || total < known.second) next[last.column] = last to total
                    }
                }
            }
            best = next
        }
        return best.values.minOf { it.second }
    }

    @Test
    fun columns_everySong_loseNoMoreThanTheyMust() {
        for ((name, notes) in songs) {
            val tiles = tiles(notes)
            val lost = tiles.zipWithNext(::cost).fold(Cost(), Cost::plus)
            assertEquals(name, least(tiles), lost)
        }
    }

    @Test
    fun columns_everySong_oneNoteKeepsItsColumnUnlessItComesFourTimes() {
        for ((name, notes) in songs) {
            for (run in runs(tiles(notes))) {
                val columns = run.map { it.column }
                val expected = if (run.size < 4) 1 else 2
                assertEquals("$name $columns", expected, columns.toSet().size)
                assertEquals("$name $columns", columns.indices.map { columns[it % expected] }, columns)
            }
        }
    }

    @Test
    fun tiles_everySong_theFirstNoteIsOne() {
        for ((name, notes) in songs) {
            val first = notes.minOf { it.start }
            assertTrue(name, notes.any { it.start == first && it.column != null })
        }
    }

    @Test
    fun tiles_tuneInTheLeftHand_isTappedWhole() {
        assertTappedWhole("fur_elise", 29.5..33.0, moments = 15)
        assertTappedWhole("fur_elise", 50.5..54.0, moments = 15)
        assertTappedWhole("the_entertainer", 4.75..6.0, moments = 5)
    }

    // The opening run of Arabesque No. 1 goes from hand to hand
    @Test
    fun tiles_tuneGoesFromHandToHand_isTappedWhole() {
        assertTappedWhole("arabesque_1", 0.0..4.2, moments = 24)
    }

    // A key both hands strike at once sounds once: no pitch starts twice at one moment
    @Test
    fun notes_everySong_noPitchTwiceAtOneStart() {
        for ((name, notes) in songs) {
            val doubled = notes.groupingBy { it.start to it.pitch }.eachCount().filter { it.value > 1 }.keys
            assertTrue("$name $doubled", doubled.isEmpty())
        }
    }

    @Test
    fun tiles_fastRunInTheLeftHand_standsAtLeast015Apart() {
        assertTilesAt("maple_leaf_rag", 7.5, 7.65, 7.8, 7.95, 8.1, 8.25, 8.4, 8.55, 8.7, 8.85, 9.0)
        // Its run comes every 0.094 s: every second note can be a tile
        assertTilesAt("revolutionary_etude", 0.75, 0.9375, 1.125, 1.3125, 1.5)
    }

    @Test
    fun tiles_eineKleineNachtmusik_openingIsTappedWhole() {
        assertTilesAt(
            "eine_kleine_nachtmusik", 0.0, 0.6818, 0.9091, 1.5909, 1.8182, 2.0455, 2.2727, 2.5, 2.7273, 3.6364,
            4.3182, 4.5455, 5.2273, 5.4545, 5.6818, 5.9091,
        )
    }

    // The tune of this hymn lies from D4 up, its accompaniment below
    @Test
    fun tiles_slowTune_theAccompanimentIsNone() {
        val tiles = tiles(songs.getValue("nearer_my_god_to_thee"))
        assertEquals(emptyList<Int>(), tiles.map { it.pitch }.filter { it < 62 })
    }

    // The right hand of this prelude plays the last 6 of every 8 sixteenths, at 66 quarter notes a minute
    @Test
    fun tiles_preludeInC_everyRightHandNoteIsOne() {
        val sixteenth = 60.0 / 66 / 4
        val starts = songs.getValue("prelude_in_c").filter { it.column != null }.map { it.start }.take(100)
        val expected = (0..200).filter { it == 0 || it % 8 >= 2 }.take(100)
        assertEquals(expected, starts.map { Math.round(it / sixteenth).toInt() })
    }

    // Its quick notes come every 0.125 s: every second one is a tile
    @Test
    fun tiles_rondoAllaTurca_everySecondQuickNoteIsOne() {
        assertTilesAt("rondo_alla_turca", *DoubleArray(31) { 32.0 + it * 0.25 })
    }

    /** The tiles from the first to the last of [starts], in seconds, are exactly at [starts]. */
    private fun assertTilesAt(name: String, vararg starts: Double) {
        val tapped = songs.getValue(name).filter { it.column != null && it.start in starts.first()..starts.last() }
            .map { it.start }.distinct()
        assertEquals(name, starts.toList(), tapped)
    }

    @Test
    fun level_everySong_isThatOfItsBusiest10Seconds() {
        val wrong = Song.all.mapNotNull { song ->
            val starts = songs.getValue(song.id).filter { it.column != null }.map { it.start }.distinct().sorted()
            var first = 0
            var busiest = 0
            for ((last, start) in starts.withIndex()) {
                while (start - starts[first] >= 10) first++
                busiest = maxOf(busiest, last - first + 1)
            }
            val level = when {
                busiest <= 20 -> Level.Easy
                busiest <= 30 -> Level.Medium
                else -> Level.Hard
            }
            if (level == song.level) null else "${song.id} $level"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /** Every moment of the song in [seconds] has a tile, and there are [moments] of them. */
    private fun assertTappedWhole(name: String, seconds: ClosedRange<Double>, moments: Int) {
        val there = songs.getValue(name).filter { it.start in seconds }
        val tapped = there.filter { it.column != null }.map { it.start }.distinct()
        assertEquals("$name $seconds", moments, tapped.size)
        assertEquals("$name $seconds", there.map { it.start }.distinct(), tapped)
    }
}
