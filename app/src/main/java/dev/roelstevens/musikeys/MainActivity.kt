package dev.roelstevens.musikeys

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.util.concurrent.Executors

/**
 * The only screen. The game itself is drawn and judged in C++; this class shows the menus, passes on each
 * finger that goes down, and keeps the best result.
 */
class MainActivity : Activity(), SurfaceHolder.Callback {
    private val worker = Executors.newSingleThreadExecutor()
    private val serif: Typeface by lazy { Typeface.createFromAsset(assets, "fonts/Marcellus-Regular.ttf") }
    private val plain: Typeface by lazy { Typeface.createFromAsset(assets, "fonts/AlegreyaSans-Regular.ttf") }
    private val bold: Typeface by lazy { Typeface.createFromAsset(assets, "fonts/AlegreyaSans-Bold.ttf") }

    private lateinit var field: SurfaceView
    private lateinit var ask: View
    private lateinit var askText: TextView
    private lateinit var playButton: Button
    private lateinit var stopButton: View
    private lateinit var end: View

    private var playing = false
    private var loaded = false  // only the worker thread touches it
    private var artReady = false
    private var drawnFor: Triple<Int, Int, Boolean>? = null
    private var hudBottom = 0f
    private var autoplayWaits = false

    private val showEndLater = Runnable { showEnd() }
    private var ending: Ending? = null

    private data class Ending(val reason: Reason, val outcome: Outcome, val stars: Int)

    private val focus by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            // A phone call or another app's sound ends the song
            .setOnAudioFocusChangeListener { change -> if (change < 0) stopSong() }
            .build()
    }

    private val back: Any? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) OnBackInvokedCallback { stopSong() } else null
    }

    // Android 15 and newer always draw under the system bars; before that it has to be asked
    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The whole screen from the first frame: a surface that changes size later means drawing every picture twice
        window.setDecorFitsSystemWindows(false)
        window.attributes = window.attributes.apply { fitInsetsTypes = 0 }
        setContentView(R.layout.main)
        field = findViewById(R.id.field)
        ask = findViewById(R.id.ask)
        askText = findViewById(R.id.ask_text)
        playButton = findViewById(R.id.play)
        stopButton = findViewById(R.id.stop)
        end = findViewById(R.id.end)
        dress()

        Native.attach(this, applicationContext)
        Native.reset()
        field.holder.addCallback(this)
        listenForTaps()
        playButton.setOnClickListener { play() }
        findViewById<Button>(R.id.again).setOnClickListener { play() }
        stopButton.setOnClickListener { stopSong() }
        autoplayWaits = DebugHooks.apply(this, intent)

        // The piano and the song are read off the main thread; Play waits for them
        worker.execute {
            loaded = Native.load(assets)
            if (!loaded) runOnUiThread { askText.setText(R.string.broken) }
        }
    }

    private fun dress() {
        end.background = Lacquer()
        findViewById<GrandPianoView>(R.id.grand).face = bold
        for (id in listOf(R.id.tune, R.id.percent, R.id.end_title)) findViewById<TextView>(id).typeface = serif
        for (id in listOf(R.id.ask_text, R.id.best, R.id.end_line)) findViewById<TextView>(id).typeface = plain
        playButton.typeface = bold
        findViewById<Button>(R.id.again).typeface = bold
    }

    override fun onResume() {
        super.onResume()
        // Opened here so the first note is not late; `play` says so when it could not be
        Native.openSound()
    }

    override fun onPause() {
        stopSong()
        // Leaving the app shows the end screen at once, so it is there on return
        if (ending != null) showEnd()
        Native.closeSound()
        super.onPause()
    }

    override fun onDestroy() {
        worker.shutdown()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) {
            stopSong()
            return
        }
        window.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Unit

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        Native.setSurface(holder.surface)
        val animations = ValueAnimator.areAnimatorsEnabled()
        // The pictures stay right when the surface comes back at the same size, as after leaving the app
        val wanted = Triple(width, height, animations)
        if (wanted == drawnFor) return
        drawnFor = wanted
        val labels = listOf(R.string.missed, R.string.too_early, R.string.too_late, R.string.wrong_column, R.string.stopped)
            .map { getString(it) }
        val title = getString(R.string.song_title)
        // On the same thread as the loading, so Play turns on only once the song and piano are there too
        worker.execute {
            if (!loaded) return@execute
            val art = GameArt(this, width, height, animations, title, labels, serif, bold)
            val pictures = art.pictures()
            Native.setArt(art.layout(), pictures)
            // C++ has its own copy: without this, tens of MB stay until the next garbage collection
            pictures.forEach { it.recycle() }
            runOnUiThread { artIsReady(art.hudHeight) }
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) = Native.setSurface(null)

    private fun artIsReady(hudHeight: Float) {
        hudBottom = hudHeight
        artReady = true
        playButton.isEnabled = true
        if (autoplayWaits) {
            autoplayWaits = false
            // The sound stream needs a moment for its first timestamp
            field.postDelayed({ play() }, 1000)
        }
    }

    @SuppressLint("ClickableViewAccessibility") // A tap in time with the music is the game itself
    private fun listenForTaps() {
        field.setOnTouchListener { view, event ->
            val action = event.actionMasked
            if (action == MotionEvent.ACTION_DOWN) view.requestUnbufferedDispatch(event)
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
                val index = event.actionIndex
                if (playing && event.getY(index) >= hudBottom) {
                    val column = (event.getX(index) * 4 / view.width).toInt().coerceIn(0, 3)
                    val time = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        event.eventTimeNanos
                    } else {
                        event.eventTime * 1_000_000
                    }
                    ended(Native.tap(column, time))
                }
            }
            true
        }
    }

    private fun play() {
        if (!artReady) return
        // Opens the stream again when it was lost
        if (!Native.openSound()) return say(R.string.no_sound)
        val audio = getSystemService(AudioManager::class.java)
        // Refused during a phone call: the song would play through it, and nothing would stop it
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return say(R.string.sound_in_use)
        if (!Native.play()) {
            audio.abandonAudioFocusRequest(focus)
            return
        }
        playing = true
        ending = null
        field.removeCallbacks(showEndLater)
        ask.visibility = View.GONE
        end.visibility = View.GONE
        stopButton.visibility = View.VISIBLE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                back as OnBackInvokedCallback,
            )
        }
    }

    private fun say(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun stopSong() {
        if (playing) ended(Native.stop())
    }

    // Android 12 has no OnBackInvokedDispatcher
    @Deprecated("Deprecated in Java")
    @SuppressLint("GestureBackNavigation")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (playing) stopSong() else super.onBackPressed()
    }

    /** Called on the draw thread when a song ends on its own: a missed tile, or the last note has rung. */
    fun onSongStop(reason: Int, hits: Int, total: Int) {
        runOnUiThread { if (playing) finishSong(Reason.entries[reason], hits, total) }
    }

    /** Handles what [Native.tap] and [Native.stop] return. */
    private fun ended(result: Int) {
        if (result >= 0 && playing) finishSong(Reason.entries[result and 0xFF], result shr 8, Native.total())
    }

    private fun finishSong(reason: Reason, hits: Int, total: Int) {
        playing = false
        stopButton.visibility = View.GONE
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(back as OnBackInvokedCallback)
        }

        // Saved at once, so it is kept even when the app is closed during the second before the end screen
        val results = getSharedPreferences("results", MODE_PRIVATE)
        val result = outcome(results.getInt(SONG, 0), hits, total)
        if (result.isNewBest) results.edit().putInt(SONG, result.best).apply()
        ending = Ending(reason, result, starsFor(hits, total))

        // After a mistake all stands still for a second; a finished song goes on at once
        if (reason == Reason.Finished) {
            showEnd()
        } else {
            field.postDelayed(showEndLater, 1000)
        }
    }

    private fun title(reason: Reason) = when (reason) {
        Reason.Missed -> R.string.end_missed
        Reason.TooEarly -> R.string.end_too_early
        Reason.TooLate -> R.string.end_too_late
        Reason.WrongColumn -> R.string.wrong_column
        Reason.Finished -> R.string.end_finished
        Reason.Stopped, Reason.None -> R.string.end_stopped
    }

    private fun showEnd() {
        val shown = ending ?: return
        ending = null
        field.removeCallbacks(showEndLater)
        getSystemService(AudioManager::class.java).abandonAudioFocusRequest(focus)
        val percent = shown.outcome.percent
        findViewById<GrandPianoView>(R.id.grand).percent = percent
        findViewById<StarsView>(R.id.stars).count = shown.stars
        findViewById<TextView>(R.id.percent).text = getString(R.string.percent, percent)
        findViewById<TextView>(R.id.best).text =
            if (shown.outcome.isNewBest) getString(R.string.new_best) else getString(R.string.best, shown.outcome.best)
        val title = findViewById<TextView>(R.id.end_title)
        title.setText(title(shown.reason))
        findViewById<TextView>(R.id.end_line).setText(
            if (shown.reason == Reason.Finished) R.string.line_finished else R.string.line_stopped,
        )
        // TalkBack reads the title when the screen appears, so it says why the song stopped
        end.accessibilityPaneTitle = title.text
        end.visibility = View.VISIBLE
        Log.i("MusiKeys", Native.stats())
    }

    private companion object {
        /** The key of the song's best result. A later version of the same song keeps it. */
        const val SONG = "fur_elise"
    }
}
