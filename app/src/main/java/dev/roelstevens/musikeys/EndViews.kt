package dev.roelstevens.musikeys

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import kotlin.math.min

/** The black lacquer behind the menus. */
class Lacquer : Drawable() {
    override fun draw(canvas: Canvas) {
        val width = bounds.width().toFloat()
        val height = bounds.height().toFloat()
        val paint = Paint()
        paint.shader = LinearGradient(0f, 0f, 0f, height, 0xFF171D1B.toInt(), 0xFF0A0D0C.toInt(), Shader.TileMode.CLAMP)
        canvas.drawRect(bounds, paint)
        canvas.drawRect(
            bounds,
            Look.gloss(width, height, floatArrayOf(.32f, .33f, .46f, .47f, .54f, .55f, .59f, .60f), 0x0F, 0x0A),
        )
    }

    override fun setAlpha(alpha: Int) = Unit

    override fun setColorFilter(colorFilter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}

/** Three stars, of which the first [count] are gold. */
class StarsView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var count = 0
        set(value) {
            field = value
            popping?.cancel()
            popAt = Float.MAX_VALUE
            contentDescription = resources.getString(R.string.stars_of_three, value)
            invalidate()
        }

    private var popping: ValueAnimator? = null
    private var popAt = Float.MAX_VALUE  // seconds since `pop`; far past when nothing pops

    /** The gold stars come one after another. */
    fun pop() {
        val last = POP_FIRST + 2 * POP_NEXT + POP_TIME
        popping?.cancel()
        popping = ValueAnimator.ofFloat(0f, last).apply {
            duration = (last * 1000).toLong()
            interpolator = LinearInterpolator()
            addUpdateListener {
                popAt = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    /** The width and height of one star: large on the end screen, smaller in the song list. */
    var size = 40 * resources.displayMetrics.density
        set(value) {
            field = value
            requestLayout()
        }
    private val gap = 3 * resources.displayMetrics.density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension((3 * size + 2 * gap).toInt(), size.toInt())
    }

    override fun onDraw(canvas: Canvas) {
        for (i in 0..2) {
            val left = i * (size + gap)
            // How far this star's pop is: below 0 it has not come yet, from 1 on it stands still
            val time = (popAt - POP_FIRST - i * POP_NEXT) / POP_TIME
            val on = i < count && time >= 0
            val scale = when {
                !on || time >= 1 -> 1f
                time < .7f -> .5f + (1.12f - .5f) * time / .7f
                else -> 1.12f - .12f * (time - .7f) / .3f
            }
            canvas.save()
            canvas.scale(scale, scale, left + size / 2, size / 2)
            Look.drawStar(canvas, left, 0f, size, on)
            canvas.restore()
        }
    }

    private companion object {
        const val POP_FIRST = .4f  // seconds before the first star comes
        const val POP_NEXT = .2f   // and between one star and the next
        const val POP_TIME = .35f
    }
}

/** A grand piano seen from above, filled as far as the song was played, with the three star marks beside it. */
class GrandPianoView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var percent = 0
        set(value) {
            field = value
            filling?.cancel()
            filled = value.toFloat()
            contentDescription = resources.getString(R.string.grand_piano, value)
            invalidate()
        }

    private var filled = 0f  // how far the piano is drawn full, in percent
    private var filling: ValueAnimator? = null

    /** Fills the piano from empty to [percent]. */
    fun fillUp() {
        filling?.cancel()
        filling = ValueAnimator.ofFloat(0f, percent.toFloat()).apply {
            duration = 900
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                filled = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    /** The bold letters of the marks. */
    var face: Typeface = Typeface.DEFAULT_BOLD

    private val body = Path().apply {
        moveTo(24f, 420f)
        lineTo(24f, 120f)
        quadTo(24f, 24f, 96f, 24f)
        quadTo(166f, 24f, 170f, 118f)
        quadTo(174f, 214f, 226f, 250f)
        quadTo(272f, 284f, 272f, 344f)
        lineTo(272f, 420f)
        close()
    }

    // Drawn in the mockup's own units: a box of 390 by 500, at most one unit a dp
    private fun scale() = minOf(width / 390f, height / 500f, resources.displayMetrics.density)

    override fun onDraw(canvas: Canvas) {
        val scale = scale()
        canvas.save()
        // A lower view shrinks the piano towards the left, away from the words on the right
        canvas.translate((width - 390 * min(width / 390f, resources.displayMetrics.density)) / 2, 0f)
        canvas.scale(scale, scale)
        drawMarks(canvas)
        val piano = min(262f / 296f, 452f / 470f)
        canvas.translate(48 + (262 - 296 * piano) / 2, 62 + (452 - 470 * piano) / 2)
        canvas.scale(piano, piano)
        drawPiano(canvas)
        canvas.restore()
    }

    private fun drawPiano(canvas: Canvas) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = 0xFF171D1B.toInt()
        canvas.drawPath(body, paint)
        canvas.save()
        canvas.clipPath(body)
        paint.color = 0xFF2F6B5C.toInt()
        canvas.drawRect(0f, 420 - 396 * filled / 100f, 296f, 420f, paint)
        paint.color = Look.BRASS
        paint.alpha = 128
        for (cord in 0 until 17) canvas.drawRect(33.5f + cord * 14.5f, 0f, 34.5f + cord * 14.5f, 420f, paint)
        canvas.restore()
        paint.alpha = 255
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        canvas.drawPath(body, paint)
        drawKeys(canvas)
    }

    // Fourteen white keys with their black ones, seen from above
    private fun drawKeys(canvas: Canvas) {
        canvas.save()
        canvas.concat(
            Matrix().apply {
                setScale(248f / 280, 42f / 90)
                postTranslate(24f, 420f)
            },
        )
        canvas.clipRect(0f, 0f, 280f, 90f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        for (key in 0 until 14) {
            paint.color = Look.IVORY
            canvas.drawRoundRect(key * 20 + .6f, -4f, key * 20 + 19.4f, 89f, 2.5f, 2.5f, paint)
        }
        for (key in 0 until 13) {
            if (key % 7 !in listOf(0, 1, 3, 4, 5)) continue
            paint.color = Look.EBONY
            canvas.drawRoundRect(key * 20 + 14f, -4f, key * 20 + 26f, 56f, 1.5f, 1.5f, paint)
            paint.color = 0x38FFFFFF
            canvas.drawRect(key * 20 + 16f, -4f, key * 20 + 18f, 46f, paint)
        }
        canvas.restore()
    }

    private fun drawMarks(canvas: Canvas) {
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = face
            textAlign = Paint.Align.CENTER
            color = Look.INK
            fontFeatureSettings = "lnum"
        }
        // Large text grows the labels, as far as the room beside the piano allows
        val wanted = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, resources.displayMetrics) / scale()
        text.textSize = min(wanted, 24f)
        for (mark in STAR_MARKS) {
            val y = 452f - mark * (452f - 101f) / 100
            Look.drawStar(canvas, 24f, y - 22, 24f, percent >= mark)
            canvas.drawText(resources.getString(R.string.percent, mark), 36f, y + 2 - text.ascent(), text)
        }
    }
}
