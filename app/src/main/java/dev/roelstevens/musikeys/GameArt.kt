package dev.roelstevens.musikeys

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.TypedValue
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Draws the pictures of the playing screen, for the C++ to move around, and says where they go. */
class GameArt(
    private val context: Context,
    private val width: Int,
    private val height: Int,
    private val animations: Boolean,
    private val labels: List<String>,
    private val serif: Typeface,
    private val bold: Typeface,
) {
    private val density = context.resources.displayMetrics.density
    private fun dp(value: Float) = value * density
    private fun sp(value: Float) =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, context.resources.displayMetrics)

    private val margin = dp(34f)
    private val line1 = max(dp(48f), sp(24f) * 1.3f)
    private val top = dp(36f)
    private val trackTop = top + line1 + dp(10f)
    val hudHeight = trackTop + dp(8f + 12f + 12f)

    /** Where the red line goes when its top stands [share] of the height above the bottom. */
    fun lineY(share: Float) = height * (1 - share)

    /** How far the middle of the 16 dp thick red line is above the bottom edge. */
    fun lineFromBottom(share: Float) = height - lineY(share) - dp(8f)

    // Where the label goes that says why the song stopped: under the top bar, above the playing fingers
    private val labelTop = hudHeight + dp(16f)

    /** The same order as `Layout` in renderer.h, with the line at [share]. */
    fun layout(share: Float) = floatArrayOf(
        lineY(share), dp(464f), dp(12f), dp(6f), margin,
        width - dp(20f), top + line1 / 2,
        dp(20f), width - dp(28f), trackTop, dp(8f),
        labelTop,
        if (animations) 1f else 0f,
        // The corners, the lower edge and their glow
        ceil(margin + dp(16f)), ceil(margin + dp(24f)),
        max(1f, dp(1f)),
        density,
    )

    /** The same order as `PictureId` in renderer.h. */
    fun pictures(title: String): Array<Bitmap> {
        val digitPaint = digits()
        val pictures = mutableListOf(background(), line())
        pictures += topBars(title)
        pictures += star(false)
        pictures += star(true)
        for (glyph in listOf("0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "%")) pictures += glyph(glyph, digitPaint)
        for (label in labels) pictures += pill(label)
        for (state in 0..3) pictures += tile(state)
        return pictures.toTypedArray()
    }

    /** The top bar before and during a song, the only pictures with its title. */
    fun topBars(title: String) = arrayOf(hud(title, false), hud(title, true))

    private fun digits() = text(bold, sp(24f), Look.INK).apply { fontFeatureSettings = "tnum, lnum" }

    private fun text(face: Typeface, size: Float, color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = face
        textSize = size
        this.color = color
    }

    private fun picture(width: Float, height: Float, draw: Canvas.() -> Unit): Bitmap =
        Bitmap.createBitmap(max(1, ceil(width).toInt()), max(1, ceil(height).toInt()), Bitmap.Config.ARGB_8888)
            .also { Canvas(it).draw() }

    // Half the screen's size: it has no sharp edges, and a full one costs 10 MB more. C++ stretches it
    private fun background() = picture(width / 2f, height / 2f) {
        val w = this.width.toFloat()  // the picture's, not the screen's
        val h = this.height.toFloat()
        val paint = Paint()
        paint.shader = LinearGradient(0f, 0f, 0f, h, 0xFF131917.toInt(), 0xFF090C0B.toInt(), Shader.TileMode.CLAMP)
        drawRect(0f, 0f, w, h, paint)
        drawRect(0f, 0f, w, h, Look.gloss(w, h, floatArrayOf(.30f, .31f, .47f, .48f, .56f, .57f, .62f, .63f), 0x12, 0x0B))
    }

    // The line of red felt with its brass edge, and the shadow under it
    private fun line() = picture(width.toFloat(), dp(28f)) {
        val w = width.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Look.BRASS
        paint.setShadowLayer(dp(6f), 0f, dp(3f), 0x66000000)
        drawRect(-dp(8f), 0f, w + dp(8f), dp(16f), paint)
        paint.clearShadowLayer()
        paint.color = 0xFFA82844.toInt()
        drawRect(0f, dp(3f), w, dp(13f), paint)
        paint.color = 0xFF6A1A2C.toInt()
        drawRect(0f, dp(13f), w, dp(16f), paint)
    }

    private fun hud(title: String, playing: Boolean) = picture(width.toFloat(), hudHeight) {
        drawColor(Look.GROUND)
        val middle = top + line1 / 2
        // The button on top of it: the arrow back to the songs, or the X that stops the song
        val button = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(26f * 2.2f / 24)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            color = Look.INK
        }
        val x = dp(14f + 24f)
        val unit = dp(26f / 24)  // the icons are drawn in a box of 24
        if (playing) {
            drawLine(x - 6 * unit, middle - 6 * unit, x + 6 * unit, middle + 6 * unit, button)
            drawLine(x + 6 * unit, middle - 6 * unit, x - 6 * unit, middle + 6 * unit, button)
        } else {
            val arrow = Path().apply {
                moveTo(x + 3 * unit, middle - 7 * unit)
                lineTo(x - 4 * unit, middle)
                lineTo(x + 3 * unit, middle + 7 * unit)
            }
            drawPath(arrow, button)
        }
        val left = dp(14f + 48f + 6f)
        val paint = text(serif, sp(24f), Look.INK)
        // The title gives way to the percentage when both no longer fit: a long one, or large text
        val room = width - left - digits().measureText("100%") - dp(28f)
        if (paint.measureText(title) > room) paint.textSize *= room / paint.measureText(title)
        drawText(title, left, middle - (paint.ascent() + paint.descent()) / 2, paint)
    }

    private fun star(on: Boolean) = picture(dp(30f), dp(30f)) {
        Look.drawStar(this, dp(2f), dp(2f), dp(26f), on, Look.PANEL)
    }

    private fun glyph(glyph: String, paint: Paint) = picture(paint.measureText(glyph), paint.descent() - paint.ascent()) {
        drawText(glyph, 0f, -paint.ascent(), paint)
    }

    // The label that says why the song stopped
    private fun pill(label: String): Bitmap {
        val paint = text(bold, sp(22f), Look.EBONY)
        val height = max(dp(44f), paint.descent() - paint.ascent() + dp(16f))
        val width = min(dp(14f + 26f + 8f + 20f) + paint.measureText(label), this.width.toFloat())
        return picture(width, height) {
            val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Look.IVORY }
            drawRoundRect(0f, 0f, width, height, height / 2, height / 2, fill)
            fill.style = Paint.Style.STROKE
            fill.strokeWidth = dp(26f * 2.2f / 24)
            fill.strokeCap = Paint.Cap.ROUND
            fill.color = Look.EBONY
            val x = dp(14f + 13f)
            val half = dp(26f * 6 / 24)
            drawLine(x - half, height / 2 - half, x + half, height / 2 + half, fill)
            drawLine(x + half, height / 2 - half, x - half, height / 2 + half, fill)
            drawText(label, dp(14f + 26f + 8f), height / 2 - (paint.ascent() + paint.descent()) / 2, paint)
        }
    }

    private fun rounded(rect: RectF, topRadius: Float, bottomRadius: Float, bottomHeight: Float = bottomRadius) =
        Path().apply {
            val radii = floatArrayOf(
                topRadius, topRadius, topRadius, topRadius,
                bottomRadius, bottomHeight, bottomRadius, bottomHeight,
            )
            addRoundRect(rect, radii, Path.Direction.CW)
        }

    /**
     * A white tile: [state] 0 plain, 1 hit (gold edge), 2 the one that went wrong (red edge); 3 is a gold one,
     * the long note that is held. Drawn at one height; C++ stretches or shrinks its middle to the length of the
     * note.
     */
    private fun tile(state: Int): Bitmap {
        val tileWidth = width / 4f - dp(12f)
        val tileHeight = dp(104f)
        return picture(tileWidth + 2 * margin, tileHeight + 2 * margin) {
            val body = RectF(margin, margin, margin + tileWidth, margin + tileHeight)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)

            val ring = when (state) {
                1 -> dp(3f)
                2, 3 -> dp(4f)
                else -> 0f
            }
            val around = RectF(body).apply { inset(-ring, -ring) }
            paint.color = when (state) {
                1, 3 -> Look.GOLD
                2 -> Look.MISS
                else -> Look.IVORY
            }
            if (animations) {
                val glow = when (state) {
                    1 -> 0x88F2C95C.toInt()
                    3 -> 0xCCF2C95C.toInt()
                    2 -> 0x88FF7D90.toInt()
                    else -> 0x2EFFFFFF
                }
                paint.setShadowLayer(dp(if (state == 0) 21f else 25f), 0f, 0f, glow)
            }
            drawPath(rounded(around, dp(4f) + ring, dp(12f) + ring), paint)
            paint.clearShadowLayer()

            // The thick lower edge, then the face of the key above it
            val held = state == 3
            paint.color = if (held) 0xFFB98A1C.toInt() else 0xFFB2BEB5.toInt()
            val whole = rounded(body, dp(4f), dp(12f))
            drawPath(whole, paint)
            val face = RectF(body).apply { bottom -= dp(9f) }
            val colors = if (held) {
                intArrayOf(0xFFFFE9A6.toInt(), Look.GOLD, Look.GOLD)
            } else {
                intArrayOf(0xFFDFE6DF.toInt(), -1, -1)
            }
            paint.shader = LinearGradient(
                0f, body.top, 0f, face.bottom, colors, floatArrayOf(0f, .8f, 1f), Shader.TileMode.CLAMP,
            )
            drawPath(rounded(face, dp(4f), dp(12f), dp(4f)), paint)
            paint.shader = LinearGradient(
                body.left, 0f, body.right, 0f,
                intArrayOf(0x22000000, 0, 0, 0x22000000), floatArrayOf(0f, .08f, .92f, 1f), Shader.TileMode.CLAMP,
            )
            drawPath(whole, paint)
        }
    }
}
