package dev.roelstevens.musikeys

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutTest {
    // Tests run in the app/ folder. Alegreya Sans draws digits old-style unless asked: a 0 then reads as an o
    @Test
    fun textsWithNumbers_askForLiningDigits() {
        val views = listOf(
            "main", "search_header", "settings", "timing", "row", "statistics", "stat_song", "stat_best", "stat_total", "stat_bar",
        ).flatMap { File("src/main/res/layout/$it.xml").readText().split("<") }
        val numbered = listOf(
            "best", "round", "end_line", "count_text", "search_count", "need", "earn_title", "stars_text", "licences_text", "row_round",
            "stat_value", "total_value", "total_under", "bar_count", "played_about_text", "hardest_about_text",
            "hardest_none", "timing_value", "timing_screen_value",
        )
        val missing = numbered.filterNot { id ->
            val found = views.filter { "android:id=\"@+id/$id\"" in it }
            found.isNotEmpty() && found.all { it.contains("android:fontFeatureSettings=\"lnum\"") }
        }
        assertTrue("Without lnum: $missing", missing.isEmpty())
    }
}
