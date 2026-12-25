package dev.roelstevens.musikeys

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class ThirdPartyTest {
    // Tests run in the app/ folder
    private val assets = File("src/main/assets")
    private val list = File("../THIRD-PARTY.md").readText()

    @Test
    fun assets_everyFile_hasASourceLine() {
        val files = assets.walkTopDown().filter { it.isFile }.map { it.relativeTo(assets).invariantSeparatorsPath }
        val missing = files.filterNot { "`$it`" in list }.toList()
        assertTrue("Not named in THIRD-PARTY.md: $missing", missing.isEmpty())
    }

    @Test
    fun canonInD_isNotPublicDomain_namesItsMakerLicenceAndChange() {
        val line = list.lines().single { "`songs/canon_in_d.txt`" in it }
        for (part in listOf("Michael Fischer v. Mollard", "CC BY 4.0", CC_BY_4, "changed")) {
            assertTrue("THIRD-PARTY.md does not say '$part' for Canon in D", part in line)
        }
        val header = File(assets, "songs/canon_in_d.txt").useLines { it.first() }
        assertTrue(header, "(CC BY 4.0, Michael Fischer v. Mollard, changed)" in header)
    }

    private companion object {
        const val CC_BY_4 = "https://creativecommons.org/licenses/by/4.0/"
    }
}
