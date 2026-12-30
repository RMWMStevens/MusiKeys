package dev.roelstevens.musikeys

import android.content.Context
import android.util.AttributeSet
import android.widget.RadioButton
import android.widget.RadioGroup

/**
 * A row of choices of which one is filled. They stand under each other when a word does not fit side by side,
 * as with large text. TalkBack reads them as one group.
 */
class ChoicesView(context: Context, attributes: AttributeSet) : RadioGroup(context, attributes) {
    private val buttons get() = (0 until childCount).map { getChildAt(it) as RadioButton }

    /** Fills the choice at [index]; [onPress] is not called. */
    fun mark(index: Int) = check(buttons[index].id)

    /** [press] gets the place of a choice the player presses. */
    fun onPress(press: (Int) -> Unit) {
        buttons.forEachIndexed { index, button -> button.setOnClickListener { press(index) } }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val gaps = (dividerDrawable?.intrinsicWidth ?: 0) * (childCount - 1)
        val each = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight - gaps) / childCount
        val beside = buttons.all { it.paint.measureText(it.text.toString()) + it.paddingLeft + it.paddingRight <= each }
        orientation = if (beside) HORIZONTAL else VERTICAL
        for (button in buttons) {
            val place = button.layoutParams as LayoutParams
            place.width = if (beside) 0 else LayoutParams.MATCH_PARENT
            place.weight = if (beside) 1f else 0f
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
