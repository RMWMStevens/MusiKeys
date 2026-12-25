package dev.roelstevens.musikeys

import android.content.Context
import android.content.res.AssetManager
import android.graphics.Bitmap
import android.view.Surface

/**
 * The C++ part: the sound, the drawing and the rules. [tap] and [stop] return -1 when the song goes on,
 * else the reason it stopped plus the tiles hit times 256. [listen] plays a whole song by itself, and
 * [listening] turns false when it has ended.
 */
object Native {
    init {
        System.loadLibrary("musikeys")
    }

    external fun attach(activity: MainActivity, app: Context)
    external fun load(assets: AssetManager, files: Array<String>): Boolean
    external fun choose(song: Int)
    external fun setArt(layout: FloatArray, pictures: Array<Bitmap>)
    external fun setTopBars(waiting: Bitmap, playing: Bitmap)
    external fun setSurface(surface: Surface?)
    external fun openSound(): Boolean
    external fun closeSound()
    external fun play(): Boolean
    external fun reset()
    external fun tap(column: Int, timeNs: Long): Int
    external fun stop(): Int
    external fun total(): Int
    external fun stats(): String
    external fun listen(song: Int): Boolean
    external fun listening(): Boolean
    external fun stopListening()
}
