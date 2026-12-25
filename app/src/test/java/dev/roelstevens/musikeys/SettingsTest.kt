package dev.roelstevens.musikeys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest {
    private fun store() = mutableMapOf<String, Any>()

    private fun settings(store: MutableMap<String, Any>) = Settings(
        { key, default -> store[key] as? Boolean ?: default },
        { key, value -> store[key] = value },
        { key, default -> store[key] as? Int ?: default },
        { key, value -> store[key] = value },
    )

    @Test
    fun tapEveryNote_freshInstall_isOff() {
        val store = store()
        assertFalse(settings(store).tapEveryNote)
        settings(store).tapEveryNote = true
        assertTrue(settings(store).tapEveryNote)
    }

    @Test
    fun settings_freshInstall_haveTheirDefaults() {
        val settings = settings(store())
        assertEquals(100, settings.speedPercent)
        assertEquals(0, settings.timingMs)
        assertEquals(0, settings.timingBluetoothMs)
        assertTrue(settings.bluetoothMode)
    }

    @Test
    fun lessMotion_freshInstall_followsThePhone() {
        val settings = settings(store())
        assertTrue(settings.lessMotion(true))
        assertFalse(settings.lessMotion(false))
    }

    @Test
    fun lessMotion_afterAChoice_keepsTheChoice() {
        val settings = settings(store())
        settings.setLessMotion(false)
        assertFalse(settings.lessMotion(true))
        settings.setLessMotion(true)
        assertTrue(settings.lessMotion(false))
    }

    @Test
    fun allSettings_surviveARestart() {
        val store = store()
        val settings = settings(store)
        settings.tapEveryNote = true
        settings.speedPercent = 80
        settings.timingMs = -30
        settings.timingBluetoothMs = 250
        settings.bluetoothMode = false
        settings.setLessMotion(true)
        // A new Settings over the same store, as after a restart or an update
        val again = settings(store)
        assertTrue(again.tapEveryNote)
        assertEquals(80, again.speedPercent)
        assertEquals(-30, again.timingMs)
        assertEquals(250, again.timingBluetoothMs)
        assertFalse(again.bluetoothMode)
        assertTrue(again.lessMotion(false))
    }

    @Test
    fun speedAndTiming_areLimitedInTheSetter() {
        val settings = settings(store())
        settings.speedPercent = 137
        assertEquals(130, settings.speedPercent)  // the speed keeps its steps of 10
        settings.speedPercent = 200
        assertEquals(150, settings.speedPercent)
        settings.speedPercent = 10
        assertEquals(60, settings.speedPercent)
        settings.timingMs = 7
        assertEquals(7, settings.timingMs)  // the timings are not rounded to steps
        settings.timingMs = 503
        assertEquals(500, settings.timingMs)
        settings.timingBluetoothMs = -503
        assertEquals(-500, settings.timingBluetoothMs)
    }

    @Test
    fun timing_keepsTwoValuesApart() {
        val settings = settings(store())
        settings.timingMs = 20
        settings.timingBluetoothMs = 300
        assertEquals(20, settings.timingMs)
        assertEquals(300, settings.timingBluetoothMs)
    }

    @Test
    fun timingNow_usesTheValueForTheOutput() {
        val settings = settings(store())
        settings.timingMs = 20
        settings.timingBluetoothMs = 300
        assertEquals(20, settings.timingNow(false))
        assertEquals(300, settings.timingNow(true))
        settings.setTimingNow(true, 250)
        assertEquals(250, settings.timingBluetoothMs)
        assertEquals(20, settings.timingMs)
        settings.setTimingNow(false, -30)
        assertEquals(-30, settings.timingMs)
        assertEquals(250, settings.timingBluetoothMs)
    }

    @Test
    fun automatic_onlyWithBluetoothOutputAndTheSwitchOn() {
        val settings = settings(store())
        assertTrue(settings.automatic(true))  // the switch is on at first
        assertFalse(settings.automatic(false))
        settings.bluetoothMode = false
        assertFalse(settings.automatic(true))
    }
}
