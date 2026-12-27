package dev.roelstevens.musikeys

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/** For the checks on a phone, only in the debug build. */
object DebugHooks {
    init {
        System.loadLibrary("musikeys")
    }

    /**
     * Shows the app over the lock screen. The `best` extra ("ode_to_joy=100,minuet_in_g=30") sets best results,
     * so a check need not earn stars. The `speed` extra ("125") sets the song speed in the settings (a song with
     * its own speed keeps that), `bursts` ("3") the sound buffer size the app remembers, and `bluetooth` pretends
     * the sound goes to Bluetooth. The `fault` extra makes a phone's fault on purpose: `position` gives no sound
     * position for 9 s and then one that counts from 0 again, `drawing` destroys the drawing context after
     * `after` ms (8000). With the `autoplay` extra the app plays the whole song itself, and this returns true.
     */
    fun apply(activity: Activity, intent: Intent, settings: Settings, pretendBluetooth: (Boolean) -> Unit): Boolean {
        activity.setShowWhenLocked(true)
        activity.setTurnScreenOn(true)
        intent.getStringExtra("best")?.let { list ->
            val results = activity.getSharedPreferences("results", Context.MODE_PRIVATE).edit()
            for (entry in list.split(',')) {
                val (id, best) = entry.split('=')
                require(Song.all.any { it.id == id }) { "No song '$id'" }
                results.putInt(id, best.toInt())
            }
            results.apply()
        }
        intent.getStringExtra("speed")?.let { settings.speed = SongSpeed.nearest(it.toInt()) }
        intent.getStringExtra("bursts")?.let { settings.bufferBursts = it.toInt() }
        if (intent.getBooleanExtra("bluetooth", false)) pretendBluetooth(true)
        when (val fault = intent.getStringExtra("fault")) {
            null -> Unit
            "position" -> faultPosition()
            "drawing" -> Handler(Looper.getMainLooper())
                .postDelayed({ faultDrawing() }, intent.getIntExtra("after", 8000).toLong())
            else -> error("No fault '$fault': give position or drawing")
        }
        if (!intent.getBooleanExtra("autoplay", false)) return false
        autoplay()
        return true
    }

    private external fun autoplay()
    private external fun faultPosition()
    private external fun faultDrawing()
}
