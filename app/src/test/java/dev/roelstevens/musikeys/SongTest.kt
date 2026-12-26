package dev.roelstevens.musikeys

import java.io.File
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
        assertEquals(toEarn, locked.map { "${it.title}, ${it.composer}" })
    }

    @Test
    fun all_furElise_keepsTheKeyOfTheFirstVersionsBest() {
        assertEquals("fur_elise", Song.all.single { it.title == "Für Elise" }.id)
    }

    @Test
    fun file_everyNoteOn_changesOnlyPreludeAndRondo() {
        val changed = Song.all.filter { it.file(everyNote = true) != it.file(everyNote = false) }
        assertEquals(listOf("Prelude in C", "Rondo alla Turca"), changed.map { it.title })
        assertEquals(listOf("prelude_in_c_every", "rondo_alla_turca_every"), changed.map { it.file(everyNote = true) })
        for (song in Song.all) assertEquals(song.id, song.file(everyNote = false))
    }

    @Test
    fun files_everySongFile_isLoaded() {
        // Tests run in the app/ folder
        val there = File("src/main/assets/songs").listFiles()!!.map { it.nameWithoutExtension }
        assertEquals(there.sorted(), Song.files.sorted())
    }
}
