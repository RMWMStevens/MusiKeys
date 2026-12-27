package dev.roelstevens.musikeys

import java.io.File
import java.text.Normalizer
import org.junit.Assert.assertEquals
import org.junit.Test

class SongTest {
    @Test
    fun all_everySong_inTheOrderOfTheList() {
        val open = listOf(
            "Ode to Joy, Beethoven", "Minuet in G, Petzold", "Prelude in C, Bach", "Für Elise, Beethoven",
            "Gymnopédie No. 1, Satie", "The Entertainer, Joplin", "In the Hall of the Mountain King, Grieg",
            "Rondo alla Turca, Mozart", "Clair de lune, Debussy",
        )
        val toEarn = listOf(
            "Lullaby, Brahms", "Canon in D, Pachelbel", "Träumerei, Schumann", "Prelude in E minor, Chopin",
            "Waltz in A-flat, Brahms", "Arabesque, Burgmüller", "Pathétique Sonata, slow part, Beethoven",
            "Raindrop Prelude, Chopin", "Toccata in D minor, Bach", "Maple Leaf Rag, Joplin",
            "Arabesque No. 1, Debussy", "Minute Waltz, Chopin", "Fantaisie-\u200BImpromptu, Chopin",
            "Revolutionary Étude, Chopin",
        )
        val (locked, free) = Song.all.partition { it.toEarn }
        assertEquals(open, free.map { "${it.title}, ${it.composer}" })
        assertEquals(toEarn, locked.take(toEarn.size).map { "${it.title}, ${it.composer}" })
    }

    @Test
    fun all_moreSongs_areByTitle() {
        val titles = Song.all.filter { it.toEarn }.drop(14).map { sortKey(it.title) }
        assertEquals(titles.sorted(), titles)
    }

    // An id or a title twice would share one best result or look like a mistake in the list
    @Test
    fun all_idsAndTitles_areUnique() {
        assertEquals(Song.all.size, Song.all.map { it.id }.toSet().size)
        assertEquals(Song.all.size, Song.all.map { it.title }.toSet().size)
    }

    // The title without accents, case and punctuation
    private fun sortKey(title: String) =
        Normalizer.normalize(title.lowercase(), Normalizer.Form.NFD).filter { it.isLetterOrDigit() || it == ' ' }

    @Test
    fun all_furElise_keepsTheKeyOfTheFirstVersionsBest() {
        assertEquals("fur_elise", Song.all.single { it.title == "Für Elise" }.id)
    }

    @Test
    fun files_everySongFile_isLoaded() {
        // Tests run in the app/ folder
        val there = File("src/main/assets/songs").listFiles()!!.map { it.nameWithoutExtension }
        assertEquals(there.sorted(), Song.files.sorted())
    }

    @Test
    fun level_everySong_isThatOfItsBusiest10Seconds() {
        val wrong = Song.all.mapNotNull { song ->
            val starts = File("src/main/assets/songs/${song.id}.txt").readLines()
                .filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("pedal") && !it.startsWith("top ") }
                .map { it.split(" ") }
                .filter { it[3] != "L" }
                .map { it[0].toDouble() }
                .distinct()
                .sorted()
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
}
