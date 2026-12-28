package dev.roelstevens.musikeys

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.view.Surface

/**
 * The C++ part: the sound, the drawing and the rules. [tap], [lift] and [stop] return -1 when the song goes on,
 * else the reason it stopped plus the tiles that count times 256. [listen] plays a whole song by itself, and
 * [listening] turns false when it has ended. [choose] takes whether long notes are tiles to hold. [play] takes
 * the speed at the first and at the last tile in percent, the timing offset in ms and whether Bluetooth mode is
 * on for this song. [top] is the top speed of the chosen song, in percent. [startTiming] runs the metronome of
 * the Timing screen with the offset it is given; [setTimingOffset] changes it at once, so a press shows at the
 * next tile. [startFalling] shows the same tiles without sound, until [stopTiming]. [setLine] moves the red
 * line, without drawing a picture again.
 */
object Native {
    init {
        System.loadLibrary("musikeys")
    }

    external fun attach(activity: MainActivity, app: Context)
    external fun load(assets: AssetManager, files: Array<String>): Boolean
    external fun choose(song: Int, hold: Boolean)
    external fun top(): Int
    external fun setArt(layout: FloatArray, pictures: Array<Bitmap>)
    external fun setTopBars(waiting: Bitmap, playing: Bitmap)
    external fun setLine(lineY: Float)
    external fun setSurface(surface: Surface?)
    external fun openSound(): Boolean
    external fun closeSound()

    /** The sound buffer's size in bursts, 4, and up to 8 once it grew: every stream opens at that size. */
    external fun bursts(): Int

    /** What an earlier start of the app saw of [bursts]; before the first [openSound]. */
    external fun keepBursts(bursts: Int)
    external fun play(startPercent: Int, endPercent: Int, timingMs: Int, automatic: Boolean): Boolean
    external fun reset()
    external fun tap(column: Int, finger: Int, timeNs: Long): Int

    /** A finger lifted, or its touch was cancelled. */
    external fun lift(finger: Int, timeNs: Long): Int
    external fun stop(): Int
    external fun total(): Int

    /** The ms from the first tile hit until the last song stopped; 0 when no tile was hit. */
    external fun playedMs(): Long
    external fun stats(): String
    external fun listen(song: Int, speedPercent: Int): Boolean
    external fun listening(): Boolean
    external fun stopListening()

    /** The output device the sound stream plays to, as AudioManager knows it; 0 when no stream is open. */
    external fun soundDeviceId(): Int

    external fun startTiming(offsetMs: Int): Boolean
    external fun setTimingOffset(offsetMs: Int)
    external fun startFalling(): Boolean
    external fun stopTiming()
}
