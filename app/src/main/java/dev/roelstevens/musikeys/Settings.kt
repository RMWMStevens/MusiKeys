package dev.roelstevens.musikeys

/** The song speeds to choose from, in percent, with the word the player sees. */
enum class SongSpeed(val percent: Int, val word: Int) {
    Slow(80, R.string.speed_slow),
    Normal(100, R.string.speed_normal),
    Fast(125, R.string.speed_fast);

    companion object {
        /** The choice for a stored speed: up to 80 Slow, up to 110 Normal, above that Fast. */
        fun nearest(percent: Int) = when {
            percent <= Slow.percent -> Slow
            percent <= 110 -> Normal
            else -> Fast
        }
    }
}

/**
 * The heights of the red line: [share] is how far its top stands above the bottom of the screen, as a part of
 * the screen's height. Low is where it stood before there was a choice. Stored by place: keep the order, and
 * add a new one at the end.
 */
enum class LineHeight(val share: Float, val word: Int) {
    Low(264f / 844f, R.string.line_low),
    Medium(.36f, R.string.line_medium),
    High(.42f, R.string.line_high),
    VeryLow(.26f, R.string.line_very_low),
    Lowest(.21f, R.string.line_lowest);

    companion object {
        /** All heights from the lowest to the highest, which is not the order they are stored in. */
        val upwards = entries.sortedBy { it.share }
    }
}

/** The settings, kept by [read] and [write] between starts and updates. */
class Settings(
    private val read: (key: String, default: Boolean) -> Boolean,
    private val write: (key: String, value: Boolean) -> Unit,
    private val readInt: (key: String, default: Int) -> Int,
    private val writeInt: (key: String, value: Int) -> Unit,
) {
    /** The order of the song lists, stored by its place; A to Z until the player chooses. */
    var songSort: SongSort
        get() = SongSort.entries.getOrNull(readInt(SONG_SORT, -1)) ?: SongSort.AToZ
        set(value) = writeInt(SONG_SORT, value.ordinal)

    /** The song lists stand in groups Easy, Medium and Hard. Off until it is turned on. */
    var groupByDifficulty: Boolean
        get() = read(GROUP_BY_DIFFICULTY, false)
        set(value) = write(GROUP_BY_DIFFICULTY, value)

    /** The song gets faster while you play. Off until it is turned on. */
    var speedUp: Boolean
        get() = read(SPEED_UP, false)
        set(value) = write(SPEED_UP, value)

    /** A long note counts once you held it to its end. On until it is turned off. */
    var holdLongNotes: Boolean
        get() = read(HOLD_LONG_NOTES, true)
        set(value) = write(HOLD_LONG_NOTES, value)

    /**
     * The song speed, stored in percent; Normal on a fresh install. An older version stored any step from 60
     * to 150: it reads as the nearest choice.
     */
    var speed: SongSpeed
        get() = SongSpeed.nearest(readInt(SPEED, SongSpeed.Normal.percent))
        set(value) = writeInt(SPEED, value.percent)

    /** The speed of one song: its own once one is picked for it, until then [speed]. */
    fun speedOf(songId: String) = SongSpeed.nearest(readInt("${SPEED}_$songId", speed.percent))

    fun setSpeedOf(songId: String, value: SongSpeed) = writeInt("${SPEED}_$songId", value.percent)

    /** Where the red line stands, stored by its place in the list; Medium until the player chooses. */
    var lineHeight: LineHeight
        get() = LineHeight.entries.getOrNull(readInt(LINE_HEIGHT, -1)) ?: LineHeight.Medium
        set(value) = writeInt(LINE_HEIGHT, value.ordinal)

    /** The timing for sound that is not Bluetooth, in ms, -500 to 500. */
    var timingMs: Int
        get() = readInt(TIMING, 0)
        set(value) = writeInt(TIMING, value.coerceIn(TIMING_RANGE))

    /** The timing for Bluetooth sound, which comes late, in ms, -500 to 500. */
    var timingBluetoothMs: Int
        get() = readInt(TIMING_BLUETOOTH, 0)
        set(value) = writeInt(TIMING_BLUETOOTH, value.coerceIn(TIMING_RANGE))

    /**
     * The sound buffer's size in bursts, 4, and up to 8 once it grew after dropouts: the sound opens at that
     * size, also after a restart. No setting the player sees.
     */
    var bufferBursts: Int
        get() = readInt(BUFFER_BURSTS, 4)
        set(value) = writeInt(BUFFER_BURSTS, value)

    /** On at first: while the sound goes to Bluetooth the first tap starts a song that plays by itself. */
    var bluetoothMode: Boolean
        get() = read(BLUETOOTH_MODE, true)
        set(value) = write(BLUETOOTH_MODE, value)

    /** The timing in use now: the Bluetooth value while the sound goes to Bluetooth, else the other. */
    fun timingNow(bluetooth: Boolean) = if (bluetooth) timingBluetoothMs else timingMs

    /** Keeps the timing for the output in use now. */
    fun setTimingNow(bluetooth: Boolean, value: Int) {
        if (bluetooth) timingBluetoothMs = value else timingMs = value
    }

    /** Bluetooth mode is on while the switch is on and the sound goes to Bluetooth. */
    fun automatic(bluetooth: Boolean) = bluetoothMode && bluetooth

    /** Less motion: the player's choice once stored, until then the phone's "Remove animations". */
    fun lessMotion(phoneRemovesAnimations: Boolean) = read(LESS_MOTION, phoneRemovesAnimations)

    fun setLessMotion(value: Boolean) = write(LESS_MOTION, value)

    companion object {
        internal const val SONG_SORT = "song_sort"
        internal const val GROUP_BY_DIFFICULTY = "group_by_difficulty"
        internal const val SPEED_UP = "speed_up"
        internal const val HOLD_LONG_NOTES = "hold_long_notes"
        internal const val SPEED = "speed"
        internal const val LINE_HEIGHT = "line_height"
        internal const val TIMING = "timing"
        internal const val TIMING_BLUETOOTH = "timing_bluetooth"
        internal const val BLUETOOTH_MODE = "bluetooth_mode"
        internal const val LESS_MOTION = "less_motion"
        internal val TIMING_RANGE = -500..500
        private const val BUFFER_BURSTS = "buffer_bursts"
    }
}
