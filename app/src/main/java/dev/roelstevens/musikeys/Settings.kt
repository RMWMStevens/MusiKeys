package dev.roelstevens.musikeys

/** The settings, kept by [read] and [write] between starts and updates. */
class Settings(
    private val read: (key: String, default: Boolean) -> Boolean,
    private val write: (key: String, value: Boolean) -> Unit,
) {
    /** Off until it is turned on. */
    var tapEveryNote: Boolean
        get() = read(TAP_EVERY_NOTE, false)
        set(value) = write(TAP_EVERY_NOTE, value)

    private companion object {
        const val TAP_EVERY_NOTE = "tap_every_note"
    }
}
