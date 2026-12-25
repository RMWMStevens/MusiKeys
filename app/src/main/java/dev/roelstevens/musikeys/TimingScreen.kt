package dev.roelstevens.musikeys

import android.app.Activity
import android.widget.Button
import android.widget.TextView

/**
 * The Timing screen: one note a second plays by itself while − or + moves the timing. The change takes
 * effect from the next beat, so the player hears it there. [value] is the timing in use now (Bluetooth or
 * not), [setValue] keeps it.
 */
class TimingScreen(
    private val activity: Activity,
    private val value: () -> Int,
    private val setValue: (Int) -> Unit,
) {
    private val valueText: TextView = activity.findViewById(R.id.timing_screen_value)

    init {
        activity.findViewById<Button>(R.id.timing_minus).setOnClickListener { step(-10) }
        activity.findViewById<Button>(R.id.timing_plus).setOnClickListener { step(10) }
    }

    /** Shows the value in use now; called when the screen opens and when the sound output changes. */
    fun refresh() {
        val ms = value()
        valueText.text = activity.getString(R.string.timing_value, ms)
        valueText.contentDescription = activity.getString(R.string.timing_row, ms)
    }

    private fun step(delta: Int) {
        setValue(value() + delta)
        Native.setTimingOffset(value())
        refresh()
    }
}
