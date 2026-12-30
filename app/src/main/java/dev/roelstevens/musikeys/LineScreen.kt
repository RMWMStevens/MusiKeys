package dev.roelstevens.musikeys

import android.graphics.Typeface
import android.view.View
import android.widget.TextView

/**
 * The red line height screen in [root]: its arrows move the line one height down or up. [refresh] fills it with
 * the stored height; [lineMoved] is called after a press on an arrow.
 */
class LineScreen(
    private val root: View,
    private val settings: Settings,
    serif: Typeface,
    bold: Typeface,
    private val lineMoved: () -> Unit,
) {
    private val context = root.context

    init {
        root.setTypefaces(mapOf(serif to listOf(R.id.line_title), bold to listOf(R.id.line_word)))
        root.findViewById<View>(R.id.line_down).setOnClickListener { step(-1) }
        root.findViewById<View>(R.id.line_up).setOnClickListener { step(1) }
    }

    /** The word of the height on the red line screen, and which arrow still moves the line. */
    fun refresh() {
        val height = settings.lineHeight
        root.findViewById<TextView>(R.id.line_word).apply {
            text = context.getString(height.word)
            contentDescription = context.getString(R.string.line_row, context.getString(height.word))
        }
        for ((id, end) in listOf(R.id.line_down to LineHeight.upwards.first(), R.id.line_up to LineHeight.upwards.last())) {
            root.findViewById<View>(id).apply {
                isEnabled = height != end
                alpha = if (isEnabled) 1f else .35f
            }
        }
    }

    /** Moves the red line one height down (-1) or up (1). */
    private fun step(step: Int) {
        val heights = LineHeight.upwards
        settings.lineHeight = heights[(heights.indexOf(settings.lineHeight) + step).coerceIn(heights.indices)]
        refresh()
        lineMoved()
    }
}
