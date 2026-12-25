package dev.roelstevens.musikeys

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View

/** The open lid of the piano behind the title of the song list and the settings. */
class LidView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val edge = Path().apply {
        moveTo(390f, 104f)
        quadTo(330f, 100f, 270f, 128f)
        quadTo(200f, 160f, 110f, 154f)
        quadTo(40f, 150f, 0f, 132f)
    }
    private val lid = Path().apply {
        moveTo(0f, 0f)
        lineTo(390f, 0f)
        lineTo(390f, 104f)
        quadTo(330f, 100f, 270f, 128f)
        quadTo(200f, 160f, 110f, 154f)
        quadTo(40f, 150f, 0f, 132f)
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
