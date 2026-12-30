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
    fun settings_freshInstall_haveTheirDefaults() {
        val settings = settings(store())
        assertEquals(SongSpeed.Normal, settings.speed)
        assertEquals(LineHeight.Medium, settings.lineHeight)
        assertEquals(0, settings.timingMs)
        assertEquals(0, settings.timingBluetoothMs)
        assertTrue(settings.bluetoothMode)
        assertTrue(settings.holdLongNotes)
        assertFalse(settings.speedUp)
        assertEquals(4, settings.bufferBursts)
        assertEquals(SongSort.AToZ, settings.songSort)
        assertFalse(settings.groupByDifficulty)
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
        settings.songSort = SongSort.FewestStars
        settings.groupByDifficulty = true
        settings.speed = SongSpeed.Slow
        settings.lineHeight = LineHeight.High
        settings.timingMs = -30
        settings.timingBluetoothMs = 250
        settings.bluetoothMode = false
        settings.setLessMotion(true)
        settings.speedUp = true
        settings.holdLongNotes = false
        settings.bufferBursts = 3
        // A new Settings over the same store, as after a restart or an update
        val again = settings(store)
        assertEquals(SongSort.FewestStars, again.songSort)
        assertTrue(again.groupByDifficulty)
        assertEquals(SongSpeed.Slow, again.speed)
        assertEquals(LineHeight.High, again.lineHeight)
        assertEquals(-30, again.timingMs)
        assertEquals(250, again.timingBluetoothMs)
        assertFalse(again.bluetoothMode)
        assertTrue(again.lessMotion(false))
        assertTrue(again.speedUp)
        assertFalse(again.holdLongNotes)
        assertEquals(3, again.bufferBursts)
    }

    @Test
    fun songSort_isStoredByItsPlace() {
        // The order of the choices themselves: a new one would change what players chose
        val byNumber = listOf(SongSort.MostStars, SongSort.FewestStars, SongSort.AToZ, SongSort.ZToA)
        val store = store()
        byNumber.forEachIndexed { stored, sort ->
            settings(store).songSort = sort
            assertEquals(stored, store["song_sort"])
            assertEquals(sort, settings(store).songSort)
        }
    }

    @Test
    fun speed_storedByAnOlderVersion_isTheNearestChoice() {
        val old = mapOf(
            60 to SongSpeed.Slow, 70 to SongSpeed.Slow, 80 to SongSpeed.Slow, 90 to SongSpeed.Normal,
            100 to SongSpeed.Normal, 110 to SongSpeed.Normal, 120 to SongSpeed.Fast, 130 to SongSpeed.Fast,
            140 to SongSpeed.Fast, 150 to SongSpeed.Fast,
        )
        for ((percent, speed) in old) {
            val store = store()
            store["speed"] = percent
            assertEquals("$percent", speed, settings(store).speed)
            assertEquals("Reading writes nothing", percent, store["speed"])
        }
    }

    @Test
    fun lineHeight_isStoredAsTheChoice_onlyWhenChosen() {
        val store = store()
        assertEquals(LineHeight.Medium, settings(store).lineHeight)
        assertFalse("line_height" in store)
        // The numbers themselves: a new order would change what players chose
        val byNumber = listOf(LineHeight.Low, LineHeight.Medium, LineHeight.High, LineHeight.VeryLow, LineHeight.Lowest)
        byNumber.forEachIndexed { stored, height ->
            settings(store).lineHeight = height
            assertEquals(stored, store["line_height"])
            assertEquals(height, settings(store).lineHeight)
        }
    }

    @Test
    fun lineHeight_heights_twoBelowWhereTheLineStoodAndTwoAbove() {
        assertEquals(1 - 580f / 844f, LineHeight.Low.share, 0.0001f)
        assertEquals(.36f, LineHeight.Medium.share)
        assertEquals(.42f, LineHeight.High.share)
        assertEquals(.26f, LineHeight.VeryLow.share)
        assertEquals(.21f, LineHeight.Lowest.share)
        // The order the arrows go in
        assertEquals(
            listOf(LineHeight.Lowest, LineHeight.VeryLow, LineHeight.Low, LineHeight.Medium, LineHeight.High),
            LineHeight.upwards,
        )
    }

    @Test
    fun speedOf_noOwnSpeed_followsTheSetting() {
        val store = store()
        settings(store).speed = SongSpeed.Fast
        assertEquals(SongSpeed.Fast, settings(store).speedOf("ode_to_joy"))
        assertFalse("speed_ode_to_joy" in store)
    }

    @Test
    fun speedOf_afterAChoice_keepsItForThatSongOnly() {
        val store = store()
        settings(store).speed = SongSpeed.Fast
        settings(store).setSpeedOf("ode_to_joy", SongSpeed.Slow)
        assertEquals(SongSpeed.Slow, settings(store).speedOf("ode_to_joy"))
        assertEquals("Other songs keep the setting", SongSpeed.Fast, settings(store).speedOf("mountain_king"))
        assertEquals(SongSpeed.Fast, settings(store).speed)

        // Picking the general speed for a song holds too, when the setting moves later
        settings(store).setSpeedOf("mountain_king", SongSpeed.Fast)
        settings(store).speed = SongSpeed.Normal
        assertEquals(SongSpeed.Slow, settings(store).speedOf("ode_to_joy"))
        assertEquals(SongSpeed.Fast, settings(store).speedOf("mountain_king"))
    }

    @Test
    fun timing_isLimitedInTheSetter() {
        val settings = settings(store())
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
