package dev.roelstevens.musikeys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongSearchTest {
    private fun found(query: String) = SongSearch.filter(Song.all, query).map { it.id }

    @Test
    fun filter_realSongs_wordStartsInTitleAndComposer() {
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
    fun filter_realSongs_bachHasOneUnlockedAndSevenLocked() {
        val (open, locked) = Song.all.partition { !it.toEarn }
        assertEquals(1, SongSearch.filter(open, "bach").size)
        assertEquals(7, SongSearch.filter(locked, "bach").size)
    }

    @Test
    fun filter_realSongs_hyphensAndApostrophesInPartsAndJoined() {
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
    fun filter_syntheticPunctuation_caseAndAccentsDoNotCount() {
        val song = Song("synthetic", "Kaap’ren-Can", "Dvořák")
        assertEquals(listOf(song), SongSearch.filter(listOf(song), "KAAP REN CAN"))
        assertEquals(listOf(song), SongSearch.filter(listOf(song), "kaaprencan"))
        assertEquals(listOf(song), SongSearch.filter(listOf(song), "dvorak"))
        assertTrue(SongSearch.filter(listOf(song), "cap ren").isEmpty())
    }
}
