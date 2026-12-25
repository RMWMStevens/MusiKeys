package dev.roelstevens.musikeys

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {
    @Test
    fun tapEveryNote_freshInstall_isOff() {
        val stored = mutableMapOf<String, Boolean>()
        val settings = Settings({ key, default -> stored[key] ?: default }, stored::set)
        assertFalse(settings.tapEveryNote)
        settings.tapEveryNote = true
        assertTrue(Settings({ key, default -> stored[key] ?: default }, stored::set).tapEveryNote)
    }
}
