package dev.roelstevens.musikeys

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View
import android.widget.TextView

fun visibleIf(shown: Boolean) = if (shown) View.VISIBLE else View.GONE

/** Gives the texts under this view their typeface, per the ids listed with each in [faces]. */
fun View.setTypefaces(faces: Map<Typeface, List<Int>>) {
    for ((face, ids) in faces) for (id in ids) findViewById<TextView>(id).typeface = face
}

/**
 * The 3 rectangles of a level: filled when they count, else an outline. Dark on the white row of a picked song.
 * The row or heading around it says the level to TalkBack.
 */
class LevelView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var level = Level.Easy
        set(value) {
            field = value
            invalidate()
        }

    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1.5f * dp }

    // The layout gives the size of the whole: 3 rectangles with gaps of 3 dp
    override fun onDraw(canvas: Canvas) {
        val gap = 3 * dp
        val wide = (width - 2 * gap) / 3
        val edge = paint.strokeWidth / 2
        for (i in 0..2) {
            val filled = i <= level.ordinal
            paint.color = when {
                isActivated -> if (filled) Look.EBONY else DIM
                else -> if (filled) Look.IVORY else Look.EDGE
            }
            paint.style = if (filled) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
            val left = i * (wide + gap)
            canvas.drawRoundRect(left + edge, edge, left + wide - edge, height - edge, 2 * dp, 2 * dp, paint)
        }
    }

    private companion object {
        const val DIM = 0xFF66736C.toInt()
    }
}

/** The open lid of the piano behind the title of the menus. */
class LidView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val edge = Path().apply {
        moveTo(390f, 104f)
        quadTo(330f, 100f, 270f, 128f)
        quadTo(200f, 160f, 110f, 154f)
        quadTo(40f, 150f, 0f, 132f)
    }
    private val lid = Path(edge).apply {
        lineTo(0f, 0f)
        lineTo(390f, 0f)
        close()
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        // Drawn in the mockup's own units: a box of 390 by 170, stretched to the view
        canvas.scale(width / 390f, height / 170f)
        paint.style = Paint.Style.FILL
        paint.color = 0xFF1D3A35.toInt()
        canvas.drawPath(lid, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = Look.BRASS
        canvas.drawPath(edge, paint)
    }
}
