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

    // Each tune and piece file names the printed score it was checked against
    @Test
    fun tunesAndPieces_everyPrint_isLinkedInItsSongsRow() {
        val prints = listOf("tunes" to Regex("(?m)^print: (\\S+)"), "pieces" to Regex("\"print\": \"([^\"]+)\""))
        for ((folder, print) in prints) {
            for (file in File("../tools/$folder").listFiles()!!) {
                val url = print.find(file.readText())!!.groupValues[1].replace("(", "%28").replace(")", "%29")
                val row = list.lines().single { "`songs/${file.nameWithoutExtension}.txt`" in it }
                assertTrue("The row of ${file.nameWithoutExtension} does not link $url", "($url)" in row)
            }
        }
    }

    @Test
    fun ccBySongs_areNotPublicDomain_nameTheirMakerLicenceAndChange() {
        val songs = listOf(
            Triple("canon_in_d", "4.0", "Michael Fischer v. Mollard"),
            Triple("consolation_no_3", "3.0", "Ryan Prince"),
            Triple("venetian_boat_song", "3.0", "Ryan Prince"),
        )
        for ((song, version, maker) in songs) {
            val line = list.lines().single { "`songs/$song.txt`" in it }
            val url = "https://creativecommons.org/licenses/by/$version/"
            for (part in listOf(maker, "CC BY $version", url, "changed")) {
                assertTrue("THIRD-PARTY.md does not say '$part' for $song", part in line)
            }
            val header = File(assets, "songs/$song.txt").useLines { it.first() }
            assertTrue(header, "(CC BY $version, $maker, changed)" in header)
        }
    }

    @Test
    fun licencesText_namesEveryMakerInThirdParty() {
        val strings = File("src/main/res/values/strings.xml").readText()
        val text = strings.lines().single { it.contains("name=\"licences_text\"") }
        for (name in makers()) {
            assertTrue("The licences text does not name $name", text.contains(name, ignoreCase = true))
        }
    }

    // The app shows no licence text itself, so its text says where they and the sources are
    @Test
    fun licencesText_namesTheRepo_andTheLlvmExceptionShips() {
        assertTrue("github.com/RMWMStevens/MusiKeys" in File("src/main/res/values/strings.xml").readText())
        assertTrue("LLVM Exceptions" in File(assets, "licences/LLVM-exception.txt").readText())
    }

    // Every name in the Maker column of THIRD-PARTY.md's tables. A cell holds names, sometimes with a
    // qualifier ("typeset for the X", "typeset by Y for the X"); a new kind of qualifier fails the test
    // until the text or this rule names it
    private fun makers(): List<String> {
        val names = mutableListOf<String>()
        var column = -1
        for (line in list.lines().filter { it.startsWith('|') }) {
            val cells = line.split('|').map { it.trim() }.filter { it.isNotEmpty() }
            if ("Maker" in cells) {
                column = cells.indexOf("Maker")
                continue
            }
            if (cells.all { it.matches(Regex(":?-+:?")) }) continue  // the separator row
            if (column < 0 || column >= cells.size) continue
            for (part in cells[column].split(';', ',')) {
                val name = part.trim()
                if (name.isEmpty() || name.startsWith("changed")) continue
                val stripped =
                    name.removePrefix("arranged by ").removePrefix("typeset by ").removePrefix("typeset for the ")
                names += stripped.split(" for the ").map { it.trim() }.filter { it.isNotEmpty() }
            }
        }
        return names
    }
}
