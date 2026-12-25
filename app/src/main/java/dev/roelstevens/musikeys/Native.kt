package dev.roelstevens.musikeys

import android.app.Activity
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.view.Surface

/** Called on the draw thread when a song ends on its own: a missed tile, or the last note has rung. */
interface SongListener {
    fun onSongStop(reason: Int, hits: Int, total: Int)
}

/**
 * The C++ part: the sound, the drawing and the rules. [tap] and [stop] return -1 when the song goes on,
 * else the reason it stopped plus the tiles hit times 256.
 */
object Native {
    init {
        System.loadLibrary("musikeys")
    }

    external fun attach(activity: Activity, listener: SongListener)
    external fun load(assets: AssetManager): Boolean
    external fun tileLengths(): FloatArray
    external fun setArt(layout: FloatArray, pictures: Array<Bitmap>)
    external fun setSurface(surface: Surface?)
    external fun openSound(): Boolean
    external fun closeSound()
    external fun play(): Boolean
    external fun reset()
    external fun tap(column: Int, timeNs: Long): Int
    external fun stop(): Int
    external fun total(): Int
    external fun stats(): String
}
