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
        get() = readInt(SPEED, 100)
        set(value) = writeInt(
            SPEED,
            MIN_SPEED + (value.coerceIn(MIN_SPEED, MAX_SPEED) - MIN_SPEED) / SPEED_STEP * SPEED_STEP,
        )

    /** The timing for sound that is not Bluetooth, in ms, -500 to 500. */
    var timingMs: Int
        get() = readInt(TIMING, 0)
        set(value) = writeInt(TIMING, value.coerceIn(-500, 500))

    /** The timing for Bluetooth sound, which comes late, in ms, -500 to 500. */
    var timingBluetoothMs: Int
        get() = readInt(TIMING_BLUETOOTH, 0)
        set(value) = writeInt(TIMING_BLUETOOTH, value.coerceIn(-500, 500))

    /** On at first: while the sound goes to Bluetooth the song plays by itself and the taps are checked. */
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
        const val MIN_SPEED = 60
        const val MAX_SPEED = 150
        const val SPEED_STEP = 10

        private const val TAP_EVERY_NOTE = "tap_every_note"
        private const val SPEED = "speed"
        private const val TIMING = "timing"
        private const val TIMING_BLUETOOTH = "timing_bluetooth"
        private const val BLUETOOTH_MODE = "bluetooth_mode"
        private const val LESS_MOTION = "less_motion"
    }
}
