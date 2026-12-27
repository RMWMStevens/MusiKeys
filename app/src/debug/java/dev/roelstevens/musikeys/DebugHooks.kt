package dev.roelstevens.musikeys

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import java.io.File
import kotlin.random.Random

/** For the checks on a phone, only in the debug build. */
object DebugHooks {
    init {
        System.loadLibrary("musikeys")
    }

    /**
     * Shows the app over the lock screen. The `best` extra ("ode_to_joy=100,minuet_in_g=30x5@75") sets best
     * results, so a check need not earn stars: a percentage, and for a best round above 1 the round and its song
     * speed. The `plays` extra ("20000") adds that many made-up rounds to the statistics. The `speed` extra
     * ("125") sets the song speed in the settings (a song with its own speed keeps that), `bursts` ("3") the
     * sound buffer size the app remembers, and `bluetooth` pretends the sound goes to Bluetooth. The `fault`
     * extra makes a phone's fault on purpose: `position` gives no sound position for 9 s and then one that counts
     * from 0 again, `drawing` destroys the drawing context after `after` ms (8000). With the `autoplay` extra the
     * app plays the whole song itself, and this returns true.
     */
    fun apply(activity: Activity, intent: Intent, settings: Settings, pretendBluetooth: (Boolean) -> Unit): Boolean {
        activity.setShowWhenLocked(true)
        activity.setTurnScreenOn(true)
        intent.getStringExtra("best")?.let { list ->
            val results = activity.getSharedPreferences("results", Context.MODE_PRIVATE).edit()
            for (entry in list.split(',')) {
                val (id, best) = entry.split('=')
                require(Song.all.any { it.id == id }) { "No song '$id'" }
                results.putInt(id, best.substringBefore('x').toInt())
                if ('x' !in best) continue
                val (round, speed) = best.substringAfter('x').split('@')
                results.putInt("round_$id", round.toInt()).putInt("round_speed_$id", speed.toInt())
            }
            results.apply()
        }
        intent.getStringExtra("plays")?.let { addPlays(activity, it.toInt()) }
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

    // Made-up rounds of the first 40 songs, the same ones each time
    private fun addPlays(activity: Activity, count: Int) {
        val random = Random(1)
        val plays = List(count) {
            val whole = random.nextInt(4) == 0
            val total = 100 + random.nextInt(300)
            Play(
                at = "2026-12-27T20:00:00+01:00",
                song = Song.all[random.nextInt(40)].id,
                speed = 100,
                round = 1 + random.nextInt(2),
                hits = if (whole) total else 1 + random.nextInt(total),
                total = total,
                ms = 1000L + random.nextInt(90_000),
                reason = if (whole) Reason.Finished else Reason.Missed,
            )
        }
        Plays(File(activity.filesDir, Plays.NAME)).add(*plays.toTypedArray())
    }

    private external fun autoplay()
    private external fun faultPosition()
    private external fun faultDrawing()
}
