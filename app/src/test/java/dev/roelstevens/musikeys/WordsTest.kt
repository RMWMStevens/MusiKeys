package dev.roelstevens.musikeys

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class WordsTest {
    // A song is unlocked, not "opened" or "earned"; every text the app shows or says stands in this file
    @Test
    fun texts_sayUnlock_notOpenOrEarn() {
        val text = Regex("<(?:string|item)\\b[^>]*>([^<]*)<")
        val texts = text.findAll(File("src/main/res/values/strings.xml").readText()).map { it.groupValues[1] }
        // Not "Open Source", a name in the licences text
        val old = Regex("\\b(open(?! Source)|opens|opened|opening|earn|earns|earned|earning)\\b", RegexOption.IGNORE_CASE)
        assertEquals(emptyList<String>(), texts.filter { old.containsMatchIn(it) }.toList())
    }
}
