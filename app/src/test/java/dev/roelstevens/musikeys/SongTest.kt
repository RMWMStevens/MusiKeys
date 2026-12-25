package dev.roelstevens.musikeys

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongTest {
    @Test
    fun all_nineSongs_inTheOrderOfTheList() {
        val expected = listOf(
            "Ode to Joy, Beethoven", "Minuet in G, Petzold", "Prelude in C, Bach", "Für Elise, Beethoven",
            "Gymnopédie No. 1, Satie", "The Entertainer, Joplin", "In the Hall of the Mountain King, Grieg",
            "Rondo alla Turca, Mozart", "Clair de lune, Debussy",
        )
        assertEquals(expected, Song.all.map { "${it.title}, ${it.composer}" })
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

    @Test
    fun tapEveryNote_freshInstall_isOff() {
        val stored = mutableMapOf<String, Boolean>()
        val settings = Settings({ key, default -> stored[key] ?: default }, stored::set)
        assertFalse(settings.tapEveryNote)
        settings.tapEveryNote = true
        assertTrue(Settings({ key, default -> stored[key] ?: default }, stored::set).tapEveryNote)
    }
}
