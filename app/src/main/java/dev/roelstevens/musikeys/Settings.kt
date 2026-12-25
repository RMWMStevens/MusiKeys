package dev.roelstevens.musikeys

/** The settings, kept by [read] and [write] between starts and updates. */
class Settings(
    private val read: (key: String, default: Boolean) -> Boolean,
    private val write: (key: String, value: Boolean) -> Unit,
    private val readInt: (key: String, default: Int) -> Int,
    private val writeInt: (key: String, value: Int) -> Unit,
) {
    /** Off until it is turned on. */
    var tapEveryNote: Boolean
        get() = read(TAP_EVERY_NOTE, false)
        set(value) = write(TAP_EVERY_NOTE, value)

    /** The song speed, 60 to 150 in steps of 10; 100 on a fresh install. */
    var speedPercent: Int
        get() = readInt(SPEED, 100).coerceIn(60, 150)
        set(value) = writeInt(SPEED, 60 + (value.coerceIn(60, 150) - 60) / 10 * 10)

    /** The timing for sound that is not Bluetooth, in ms, -500 to 500 in steps of 10. */
    var timingMs: Int
        get() = readInt(TIMING, 0).coerceIn(-500, 500)
        set(value) = writeInt(TIMING, (value.coerceIn(-500, 500) + 500) / 10 * 10 - 500)

    /** The timing for Bluetooth sound, which comes late, in ms. */
    var timingBluetoothMs: Int
        get() = readInt(TIMING_BLUETOOTH, 0).coerceIn(-500, 500)
        set(value) = writeInt(TIMING_BLUETOOTH, (value.coerceIn(-500, 500) + 500) / 10 * 10 - 500)

    /** On at first: while the sound goes to Bluetooth the song plays by itself and the taps are checked. */
    var bluetoothMode: Boolean
        get() = read(BLUETOOTH_MODE, true)
        set(value) = write(BLUETOOTH_MODE, value)

    /** The player's choice for less motion; counts only once [lessMotionChosen] is true. */
    var lessMotion: Boolean
        get() = read(LESS_MOTION, false)
        set(value) = write(LESS_MOTION, value)

    /** False until the player touches the less motion switch: until then the phone's setting counts. */
    var lessMotionChosen: Boolean
        get() = read(LESS_MOTION_CHOSEN, false)
        set(value) = write(LESS_MOTION_CHOSEN, value)

    private companion object {
        const val TAP_EVERY_NOTE = "tap_every_note"
        const val SPEED = "speed"
        const val TIMING = "timing"
        const val TIMING_BLUETOOTH = "timing_bluetooth"
        const val BLUETOOTH_MODE = "bluetooth_mode"
        const val LESS_MOTION = "less_motion"
        const val LESS_MOTION_CHOSEN = "less_motion_chosen"
    }
}
