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
}
