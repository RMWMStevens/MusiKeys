package dev.roelstevens.musikeys

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongTest {
    @Test
    fun all_openSongs_thenTheOnesToEarn() {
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
        val titles = Song.all.filter { it.toEarn }.drop(14).map { it.sortKey }
        assertEquals(titles.sorted(), titles)
    }

    // An id or a title twice would share one best result or look like a mistake in the list
    @Test
    fun all_idsAndTitles_areUnique() {
        assertEquals(Song.all.size, Song.all.map { it.id }.toSet().size)
        assertEquals(Song.all.size, Song.all.map { it.title }.toSet().size)
    }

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

    private fun found(query: String) = SongSearch.filter(Song.all, query).map { it.id }

    @Test
    fun matches_realSongs_wordStartsInTitleAndComposer() {
        assertEquals(8, found("bach").size)
        assertFalse(found("bach").contains("barcarolle"))
        assertEquals(listOf("fur_elise"), found("fur"))
        assertEquals(listOf("fur_elise"), found("Für"))
        assertEquals(listOf("fur_elise"), found("elise fur"))
        assertEquals(2, found("saint saens").size)
        assertEquals(2, found("dvorak").size)
        assertTrue(found("tetris").isEmpty())
        assertEquals(Song.all.size, found("   ").size)
    }

    @Test
    fun matches_realSongs_hyphensAndApostrophesInPartsAndJoined() {
        assertTrue(found("can can").contains("can_can"))
        assertTrue(found("cancan").contains("can_can"))
        assertTrue(found("bo peep").contains("little_bo_peep"))
        assertTrue(found("bopeep").contains("little_bo_peep"))
        assertTrue(found("kaapren").contains("al_die_willen_te_kaapren_varen"))
        assertTrue(found("kaap'ren").contains("al_die_willen_te_kaapren_varen"))
        assertTrue(found("kaap ren").contains("al_die_willen_te_kaapren_varen"))
        assertTrue(found("fantaisie impromptu").contains("fantaisie_impromptu"))
        assertTrue(found("fantaisieimpromptu").contains("fantaisie_impromptu"))
    }

    @Test
    fun matches_syntheticPunctuation_caseAndAccentsDoNotCount() {
        val song = Song("synthetic", "Kaap’ren-Can", "Dvořák")
        assertEquals(listOf(song), SongSearch.filter(listOf(song), "KAAP REN CAN"))
        assertEquals(listOf(song), SongSearch.filter(listOf(song), "kaaprencan"))
        assertEquals(listOf(song), SongSearch.filter(listOf(song), "dvorak"))
        assertTrue(SongSearch.filter(listOf(song), "cap ren").isEmpty())
    }
}
