package dev.roelstevens.musikeys

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutTest {
    // Tests run in the app/ folder. Alegreya Sans draws digits old-style unless asked: a 0 then reads as an o
    @Test
    fun textsWithNumbers_askForLiningDigits() {
        val views = listOf("res/layout/main.xml", "res/layout/settings.xml", "res/layout/row.xml")
            .flatMap { File("src/main/$it").readText().split("<") }
        val numbered = listOf(
            "best", "round", "end_line", "count_text", "need", "stars_text", "speed_about_text", "licences_text",
            "row_round",
        )
        val missing = numbered.filterNot { id ->
            views.single { "android:id=\"@+id/$id\"" in it }.contains("android:fontFeatureSettings=\"lnum\"")
        }
        assertTrue("Without lnum: $missing", missing.isEmpty())
    }
}
