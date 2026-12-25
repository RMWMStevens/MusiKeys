package dev.roelstevens.musikeys

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Look H, the black grand piano: its colours and the shapes that both the game and the menus draw. */
object Look {
    const val GROUND = 0xFF0E1211.toInt()
    const val INK = 0xFFF1F5EC.toInt()
    const val EDGE = 0xFF8FA39A.toInt()
    const val PANEL = 0xFF1D2523.toInt()
    const val GOLD = 0xFFF2C95C.toInt()
    const val BRASS = 0xFFE6C263.toInt()
    const val IVORY = 0xFFF4F6F1.toInt()
    const val EBONY = 0xFF15191A.toInt()
    const val MISS = 0xFFFF7D90.toInt()

    /** A five-pointed star in a box of 24 by 24. */
    private val star = Path().apply {
        moveTo(12f, 1.8f)
        for ((x, y) in listOf(
            15.1f to 8.4f, 22.2f to 9.3f, 17f to 14.3f, 18.3f to 21.5f, 12f to 18f,
            5.7f to 21.5f, 7f to 14.3f, 1.8f to 9.3f, 8.9f to 8.4f,
        )) lineTo(x, y)
        close()
    }

    fun drawStar(canvas: Canvas, left: Float, top: Float, size: Float, on: Boolean, offFill: Int = 0) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        canvas.save()
        canvas.translate(left, top)
        canvas.scale(size / 24, size / 24)
        val fill = if (on) GOLD else offFill
        if (fill != 0) {
            paint.color = fill
            canvas.drawPath(star, paint)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.8f
        paint.strokeJoin = Paint.Join.ROUND
        paint.color = if (on) GOLD else EDGE
        canvas.drawPath(star, paint)
        canvas.restore()
    }

    /** A gradient at an angle over a box, measured as CSS does: 0 is upwards, clockwise. */
    fun angled(width: Float, height: Float, degrees: Double, colors: IntArray, stops: FloatArray): Shader {
        val radians = Math.toRadians(degrees)
        val x = sin(radians).toFloat()
        val y = -cos(radians).toFloat()
        val half = (abs(width * x) + abs(height * y)) / 2
        return LinearGradient(
            width / 2 - x * half, height / 2 - y * half, width / 2 + x * half, height / 2 + y * half,
            colors, stops, Shader.TileMode.CLAMP,
        )
    }

    /** The two soft bands of light across the lacquer. */
    fun gloss(width: Float, height: Float, first: FloatArray, firstAlpha: Int, secondAlpha: Int): Paint {
        fun white(alpha: Int) = (alpha shl 24) or 0xFFFFFF
        val clear = white(0)
        val colors = intArrayOf(
            clear, clear, white(firstAlpha), white(firstAlpha), clear, clear,
            white(secondAlpha), white(secondAlpha), clear, clear,
        )
        val stops = floatArrayOf(0f, *first, 1f)
        return Paint().apply { shader = angled(width, height, 118.0, colors, stops) }
    }
}
