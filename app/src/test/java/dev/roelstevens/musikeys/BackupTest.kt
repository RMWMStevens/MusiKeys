package dev.roelstevens.musikeys

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupTest {
    // Tests run in the app/ folder
    private val rules = File("src/main/res/xml/data_extraction_rules.xml").readText()

    @Test
    fun cloudBackup_holdsResultsOpenedSongsAndPlays_onlyWhenEncrypted() {
        val included = Regex("<include domain=\"([^\"]+)\" path=\"([^\"]+)\"").findAll(rules)
            .map { it.groupValues[1] to it.groupValues[2] }.toList()

        assertEquals(
            listOf("sharedpref" to "results.xml", "sharedpref" to "opened.xml", "file" to Plays.NAME),
            included,
        )
        assertTrue("disableIfNoEncryptionCapabilities=\"true\"" in rules)
    }
}
