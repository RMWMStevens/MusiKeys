package dev.roelstevens.musikeys

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun filePlay(
    song: String = "a",
    at: String = "2027-01-02T20:00:00+01:00",
    speed: Int = 100,
    round: Int = 1,
    hits: Int = 50,
    total: Int = 100,
    ms: Long = 1000,
    reason: Reason = Reason.Missed,
) = Play(at, song, speed, round, hits, total, ms, reason)

class ProgressFileTest {
    private val known = setOf("a", "b")

    @Test
    fun serialize_writesEveryKindOfRecord_inAStableOrder() {
        val file = ProgressFile(
            best = mapOf("b" to 65, "a" to 100),
            rounds = mapOf("b" to BestRound(2, null), "a" to BestRound(3, 125)),
            opened = setOf("b", "a"),
            settings = mapOf(
                Settings.SPEED_UP to true,
                Settings.SPEED to 125,
            ),
            plays = listOf(filePlay()),
        )
        val expected = listOf(
            "MusiKeys progress 1",
            "best\ta\t100",
            "best\tb\t65",
            "round\ta\t3\t125",
            "round\tb\t2\t-",
            "opened\ta",
            "opened\tb",
            "setting\tspeed\t125",
            "setting\tspeed_up\ttrue",
            "play\t2027-01-02T20:00:00+01:00\ta\t100\t1\t50\t100\t1000\tMissed",
            "end",
        ).joinToString("\n", postfix = "\n")

        assertEquals(expected, ProgressFile.serialize(file))
        assertEquals(expected, ProgressFile.serialize(ProgressFile.parse(expected)!!))
    }

    @Test
    fun parse_roundTrip_keepsTheWholeFile() {
        val file = ProgressFile(
            best = mapOf("a" to 100),
            rounds = mapOf("a" to BestRound(3, 125)),
            opened = setOf("a"),
            settings = mapOf(Settings.LESS_MOTION to true),
            plays = listOf(filePlay()),
        )

        assertEquals(file, ProgressFile.parse(ProgressFile.serialize(file)))
    }

    @Test
    fun readProgressText_smallFile_returnsItsText() {
        val text = "MusiKeys progress 1\n"
        val stream = ByteArrayInputStream(text.toByteArray(Charsets.UTF_8))

        assertEquals(text, readProgressText(stream))
    }

    @Test
    fun readProgressText_aboveTheSizeLimit_returnsNull() {
        val stream = object : InputStream() {
            override fun read(): Int = 0

            override fun read(b: ByteArray, off: Int, len: Int): Int = len
        }

        assertNull(readProgressText(stream))
    }

    @Test
    fun fileName_hasTheDate() {
        assertEquals("musikeys-progress-2027-01-02.txt", progressFileName(LocalDate.of(2027, 1, 2)))
    }

    @Test
    fun merge_keepsTheBetterProgress_andAddsOnlyMissingPlays() {
        val first = filePlay()
        val second = filePlay(at = "2027-01-02T20:01:00+01:00")
        val unknown = filePlay(song = "future", at = "2027-01-02T20:02:00+01:00")
        val current = ProgressFile(
            best = mapOf("a" to 80, "b" to 40),
            rounds = mapOf("a" to BestRound(2, 100), "b" to BestRound(3, null)),
            opened = setOf("a"),
            plays = listOf(first),
        )
        val file = ProgressFile(
            best = mapOf("a" to 70, "b" to 90, "future" to 100),
            rounds = mapOf(
                "a" to BestRound(3, null),
                "b" to BestRound(3, 125),
                "future" to BestRound(8, 125),
            ),
            opened = setOf("a", "b", "future"),
            plays = listOf(first, second, second, unknown),
        )

        val merged = mergeProgress(current, file, known)

        assertEquals(mapOf("a" to 80, "b" to 90), merged.best)
        assertEquals(mapOf("a" to BestRound(3, null), "b" to BestRound(3, 125)), merged.rounds)
        assertEquals(setOf("a", "b"), merged.opened)
        assertEquals(listOf(first, second, second, unknown), merged.plays)
        assertEquals("The same file twice changes nothing", merged, mergeProgress(merged, file, known))
    }

    @Test
    fun merge_sameRound_keepsTheFasterSpeed() {
        val current = ProgressFile(rounds = mapOf("a" to BestRound(2, 100)))
        val file = ProgressFile(rounds = mapOf("a" to BestRound(2, 125)))

        assertEquals(BestRound(2, 125), mergeProgress(current, file, known).rounds["a"])
    }

    @Test
    fun parse_rejectsForeignDamagedCutOffAndNewerFiles() {
        val valid = ProgressFile.serialize(
            ProgressFile(
                best = mapOf("a" to 100),
                rounds = mapOf("a" to BestRound(2, 100)),
                opened = setOf("a"),
                settings = mapOf(Settings.TIMING to 0),
                plays = listOf(filePlay()),
            ),
        )
        val invalid = mapOf(
            "foreign" to "another app\n",
            "newer" to valid.replace(ProgressFile.HEADER, "MusiKeys progress 2"),
            "cut off" to valid.removeSuffix("end\n"),
            "after end" to valid + "best\ta\t100\n",
            "blank line" to valid.replace("opened\ta\n", "opened\ta\n\n"),
            "duplicate best" to valid.replace("end\n", "best\ta\t100\nend\n"),
            "duplicate round" to valid.replace("end\n", "round\ta\t2\t100\nend\n"),
            "conflicting duplicate setting" to valid.replace(
                "end\n",
                "setting\tspeed\t80\nsetting\tspeed\t125\nend\n",
            ),
            "percent" to valid.replace("best\ta\t100", "best\ta\t101"),
            "round" to valid.replace("round\ta\t2\t100", "round\ta\t0\t100"),
            "round speed" to valid.replace("round\ta\t2\t100", "round\ta\t2\t201"),
            "unknown setting" to valid.replace("setting\ttiming\t0", "setting\tunknown\t0"),
            "buffer" to valid.replace("setting\ttiming\t0", "setting\tbuffer_bursts\t4"),
            "timing" to valid.replace("setting\ttiming\t0", "setting\ttiming\t501"),
            "boolean" to valid.replace("setting\ttiming\t0", "setting\tspeed_up\tyes"),
            "ordinal" to valid.replace("setting\ttiming\t0", "setting\tsong_sort\t99"),
            "song speed" to valid.replace("setting\ttiming\t0", "setting\tspeed_a\t90"),
            "play" to valid.replace("play\t2027-01-02T20:00:00+01:00", "play\tcut"),
            "play time" to valid.replace("2027-01-02T20:00:00+01:00", "not-a-time"),
            "play speed" to valid.replace("\ta\t100\t1\t50", "\ta\t0\t1\t50"),
        )

        for ((name, text) in invalid) assertNull(name, ProgressFile.parse(text))
    }

    @Test
    fun readProgressFile_roundsWithAndWithoutSpeeds_mapsStoredKeys() {
        val results = mapOf<String, Any>(
            "a" to 80,
            "round_a" to 3,
            "round_speed_a" to 125,
            "round_b" to 2,
        )
        val opened = mapOf<String, Any>("a" to true, "b" to false)
        val play = filePlay()

        val progress = readProgressFile(results, opened, listOf(play))

        assertEquals(mapOf("a" to 80), progress.best)
        assertEquals(
            mapOf("a" to BestRound(3, 125), "b" to BestRound(2, null)),
            progress.rounds,
        )
        assertEquals(setOf("a"), progress.opened)
        assertEquals(listOf(play), progress.plays)
    }

    @Test
    fun changedResultValues_unchangedValues_areNotWritten() {
        val before = ProgressFile(
            best = mapOf("a" to 80, "b" to 40),
            rounds = mapOf(
                "a" to BestRound(2, 100),
                "b" to BestRound(3, 125),
                "c" to BestRound(4, 100),
            ),
        )
        val after = before.copy(
            best = mapOf("a" to 80, "b" to 90),
            rounds = mapOf(
                "a" to BestRound(3, null),
                "b" to BestRound(3, 80),
                "c" to BestRound(4, 100),
            ),
        )

        assertEquals(
            mapOf<String, Int?>(
                "b" to 90,
                "round_a" to 3,
                "round_speed_a" to null,
                "round_speed_b" to 80,
            ),
            changedResultValues(before, after),
        )
    }

    @Test
    fun settings_roundTrip_restoresEveryChoice_andNotTheBuffer() {
        val sourceStore = mutableMapOf<String, Any>()
        val source = settings(sourceStore)
        source.songSort = SongSort.ZToA
        source.groupByDifficulty = true
        source.speedUp = true
        source.holdLongNotes = false
        source.speed = SongSpeed.Fast
        source.setSpeedOf("a", SongSpeed.Slow)
        source.lineHeight = LineHeight.High
        source.timingMs = -30
        source.timingBluetoothMs = 250
        source.bluetoothMode = false
        source.setLessMotion(true)
        source.bufferBursts = 7
        val file = ProgressFile.parse(
            ProgressFile.serialize(ProgressFile(settings = fileSettings(source, sourceStore.keys))),
        )!!.settings
        assertFalse("buffer_bursts" in file)

        val targetStore = mutableMapOf<String, Any>("buffer_bursts" to 4)
        val target = settings(targetStore)
        restoreFileSettings(target, file, known)

        assertEquals(SongSort.ZToA, target.songSort)
        assertTrue(target.groupByDifficulty)
        assertTrue(target.speedUp)
        assertFalse(target.holdLongNotes)
        assertEquals(SongSpeed.Fast, target.speed)
        assertEquals(SongSpeed.Slow, target.speedOf("a"))
        assertEquals(LineHeight.High, target.lineHeight)
        assertEquals(-30, target.timingMs)
        assertEquals(250, target.timingBluetoothMs)
        assertFalse(target.bluetoothMode)
        assertTrue(target.lessMotion(false))
        assertEquals(4, target.bufferBursts)
    }

    @Test
    fun restore_settingsNotInTheFile_stayAsTheyAre() {
        val sourceStore = mutableMapOf<String, Any>(Settings.SPEED to 125)
        val file = fileSettings(settings(sourceStore), sourceStore.keys)
        val targetStore = mutableMapOf<String, Any>(Settings.SPEED_UP to true, Settings.TIMING to 40)
        val target = settings(targetStore)

        restoreFileSettings(target, file, known)

        assertEquals(SongSpeed.Fast, target.speed)
        assertTrue(target.speedUp)
        assertEquals(40, target.timingMs)
        assertTrue(target.lessMotion(true))
    }

    @Test
    fun fileSettings_legacySpeeds_becomeCanonicalChoices() {
        val store = mutableMapOf<String, Any>(Settings.SPEED to 90, "speed_a" to 150)

        val settings = fileSettings(settings(store), store.keys)

        assertEquals(100, settings[Settings.SPEED])
        assertEquals(125, settings["speed_a"])
    }

    @Test
    fun restore_perSongSpeedOfAnUnknownSong_isSkipped() {
        val store = mutableMapOf<String, Any>()
        val settings = settings(store)

        restoreFileSettings(
            settings,
            mapOf("speed_future" to 80, "speed_a" to 125),
            known,
        )

        assertFalse("speed_future" in store)
        assertEquals(125, store["speed_a"])
    }

    @Test
    fun roundTrip_freshInstall_restoresProgressStatisticsAndSettings() {
        val ids = setOf("ode_to_joy", "minuet_in_g", "lullaby")
        val sourceState = ProgressFile(
            best = mapOf("ode_to_joy" to 100, "minuet_in_g" to 65),
            rounds = mapOf("ode_to_joy" to BestRound(4, 125)),
            opened = setOf("lullaby"),
            plays = listOf(
                filePlay(song = "ode_to_joy", hits = 100, reason = Reason.Finished),
                filePlay(song = "ode_to_joy", hits = 100, reason = Reason.Finished),
                filePlay(song = "lullaby", at = "2027-01-02T20:01:00+01:00"),
            ),
        )
        val sourceStore = mutableMapOf<String, Any>()
        val sourceSettings = settings(sourceStore)
        sourceSettings.speed = SongSpeed.Fast
        sourceSettings.setSpeedOf("ode_to_joy", SongSpeed.Slow)
        sourceSettings.lineHeight = LineHeight.High
        sourceSettings.setLessMotion(true)
        sourceSettings.songSort = SongSort.ZToA
        sourceSettings.groupByDifficulty = true
        sourceSettings.bufferBursts = 7
        val parsed = ProgressFile.parse(
            ProgressFile.serialize(
                sourceState.copy(settings = fileSettings(sourceSettings, sourceStore.keys)),
            ),
        )!!

        val restoredState = mergeProgress(ProgressFile(), parsed, ids)
        val targetStore = mutableMapOf<String, Any>("buffer_bursts" to 4)
        val targetSettings = settings(targetStore)
        restoreFileSettings(targetSettings, parsed.settings, ids)

        assertEquals(sourceState, restoredState)
        assertEquals("The same file twice adds no rounds", sourceState, mergeProgress(restoredState, parsed, ids))
        val sourceProgress = Progress(
            best = { sourceState.best[it] ?: 0 },
            opened = { it in sourceState.opened },
            save = {},
        )
        val restoredProgress = Progress(
            best = { restoredState.best[it] ?: 0 },
            opened = { it in restoredState.opened },
            save = {},
        )
        assertEquals(sourceProgress.stars, restoredProgress.stars)
        assertEquals(sourceProgress.locked, restoredProgress.locked)
        assertEquals(totalsOf(sourceState.plays), totalsOf(restoredState.plays))
        assertEquals(sourceSettings.speed, targetSettings.speed)
        assertEquals(sourceSettings.speedOf("ode_to_joy"), targetSettings.speedOf("ode_to_joy"))
        assertEquals(sourceSettings.lineHeight, targetSettings.lineHeight)
        assertEquals(sourceSettings.lessMotion(false), targetSettings.lessMotion(false))
        assertEquals(sourceSettings.songSort, targetSettings.songSort)
        assertEquals(sourceSettings.groupByDifficulty, targetSettings.groupByDifficulty)
        assertEquals(4, targetSettings.bufferBursts)
    }
}
