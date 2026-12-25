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
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.util.concurrent.Executors

/**
 * The one activity: the song list, the settings, the game and the end screen. The game itself is drawn and
 * judged in C++; this class shows the menus, passes on each finger that goes down, and keeps the best results.
 */
class MainActivity : Activity(), SurfaceHolder.Callback {
    private enum class Screen { Songs, Settings, Ask, Playing, Stopping, End }

    private val worker = Executors.newSingleThreadExecutor()
    private val serif: Typeface by lazy { Typeface.createFromAsset(assets, "fonts/Marcellus-Regular.ttf") }
    private val plain: Typeface by lazy { Typeface.createFromAsset(assets, "fonts/AlegreyaSans-Regular.ttf") }
    private val bold: Typeface by lazy { Typeface.createFromAsset(assets, "fonts/AlegreyaSans-Bold.ttf") }
    private val results by lazy { getSharedPreferences("results", MODE_PRIVATE) }
    private val settings by lazy {
        val stored = getSharedPreferences("settings", MODE_PRIVATE)
        Settings(stored::getBoolean) { key, value -> stored.edit().putBoolean(key, value).apply() }
    }

    private lateinit var field: SurfaceView
    private lateinit var songs: View
    private lateinit var settingsScreen: View
    private lateinit var ask: View
    private lateinit var askText: TextView
    private lateinit var playButton: Button
    private lateinit var stopButton: View
    private lateinit var end: ScrollView
    private lateinit var rows: List<View>

    private var screen = Screen.Songs
    private var song = Song.all.first()
    private var loaded = false  // only the worker thread touches it
    private var art: GameArt? = null  // set once its pictures are in C++
    private var drawnFor: Triple<Int, Int, Boolean>? = null
    private var autoplayWaits = false
    private var backRegistered = false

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

    private val backCallback: Any? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) OnBackInvokedCallback { back() } else null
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
        songs = findViewById(R.id.songs)
        settingsScreen = findViewById(R.id.settings)
        ask = findViewById(R.id.ask)
        askText = findViewById(R.id.ask_text)
        playButton = findViewById(R.id.play)
        stopButton = findViewById(R.id.stop)
        end = findViewById(R.id.end)
        rows = addRows(findViewById(R.id.list))
        dress()
        setUpSettings()

        Native.attach(this, applicationContext)
        Native.reset()
        field.holder.addCallback(this)
        listenForTaps()
        playButton.setOnClickListener { play() }
        findViewById<Button>(R.id.again).setOnClickListener { play() }
        findViewById<Button>(R.id.to_songs).setOnClickListener { showSongs() }
        stopButton.setOnClickListener { back() }
        showSongs()
        // For the checks on a phone: the debug build plays by itself, the song it is told or the first
        autoplayWaits = DebugHooks.apply(this, intent)
        if (autoplayWaits) choose(Song.all.find { it.id == intent.getStringExtra("song") } ?: song)

        // The piano and the songs are read off the main thread; Play waits for them
        worker.execute {
            loaded = Native.load(assets, Song.files.toTypedArray())
            if (!loaded) runOnUiThread { askText.setText(R.string.broken) }
        }
    }

    private fun dress() {
        for (menu in listOf(songs, settingsScreen, end)) menu.background = Lacquer()
        findViewById<GrandPianoView>(R.id.grand).face = bold
        val faces = mapOf(
            serif to listOf(R.id.songs_title, R.id.settings_title, R.id.tune, R.id.percent, R.id.end_title),
            plain to listOf(R.id.ask_text, R.id.best, R.id.end_line, R.id.about_text),
            bold to listOf(R.id.play, R.id.again, R.id.to_songs, R.id.every_note_label),
        )
        for ((face, ids) in faces) for (id in ids) findViewById<TextView>(id).typeface = face
    }

    private fun addRows(list: ViewGroup): List<View> {
        // TalkBack says "button" after the row's title, composer and stars
        val asButton = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        }
        return Song.all.map { entry ->
            val row = layoutInflater.inflate(R.layout.row, list, false)
            row.findViewById<TextView>(R.id.row_title).apply { text = entry.title; typeface = serif }
            row.findViewById<TextView>(R.id.row_composer).apply { text = entry.composer; typeface = plain }
            row.findViewById<StarsView>(R.id.row_stars).size = 18 * resources.displayMetrics.density
            row.setOnClickListener { choose(entry) }
            row.accessibilityDelegate = asButton
            list.addView(row)
            row
        }
    }

    private fun setUpSettings() {
        findViewById<View>(R.id.open_settings).setOnClickListener { show(Screen.Settings) }
        findViewById<View>(R.id.settings_back).setOnClickListener { showSongs() }
        val everyNote = findViewById<Switch>(R.id.every_note)
        everyNote.isChecked = settings.tapEveryNote
        everyNote.setOnCheckedChangeListener { _, checked -> settings.tapEveryNote = checked }
        val about = findViewById<View>(R.id.about)
        val text = findViewById<View>(R.id.about_text)
        about.stateDescription = getString(R.string.hidden)
        about.setOnClickListener {
            val open = text.visibility != View.VISIBLE
            text.visibility = visibleIf(open)
            about.stateDescription = getString(if (open) R.string.shown else R.string.hidden)
        }
    }

    /** Shows one screen, with what belongs to it. */
    private fun show(next: Screen) {
        screen = next
        songs.visibility = visibleIf(next == Screen.Songs)
        settingsScreen.visibility = visibleIf(next == Screen.Settings)
        ask.visibility = visibleIf(next == Screen.Ask)
        end.visibility = visibleIf(next == Screen.End)
        stopButton.visibility = visibleIf(next == Screen.Ask || next == Screen.Playing)
        stopButton.contentDescription = getString(if (next == Screen.Playing) R.string.stop else R.string.back_to_songs)
        // TalkBack must not find the game behind a menu
        val game = next == Screen.Ask || next == Screen.Playing || next == Screen.Stopping
        field.importantForAccessibility =
            if (game) View.IMPORTANT_FOR_ACCESSIBILITY_YES else View.IMPORTANT_FOR_ACCESSIBILITY_NO
        if (next == Screen.Playing) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        // Back goes towards the songs; on the songs themselves it leaves the app
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && backRegistered != (next != Screen.Songs)) {
            backRegistered = next != Screen.Songs
            val callback = backCallback as OnBackInvokedCallback
            if (backRegistered) {
                onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            } else {
                onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback)
            }
        }
    }

    private fun visibleIf(shown: Boolean) = if (shown) View.VISIBLE else View.GONE

    private fun back() {
        when (screen) {
            Screen.Playing -> stopSong()
            Screen.Stopping -> showEnd()
            else -> showSongs()
        }
    }

    private fun showSongs() {
        for ((entry, row) in Song.all.zip(rows)) {
            // The best result is a whole percentage: the same marks as for the tiles of one play
            val stars = starsFor(results.getInt(entry.id, 0), 100)
            row.findViewById<StarsView>(R.id.row_stars).count = stars
            row.contentDescription = getString(R.string.song_row, entry.title, entry.composer, stars)
        }
        show(Screen.Songs)
    }

    /** Opens the screen before [next], in the version the setting asks for. */
    private fun choose(next: Song) {
        val started = SystemClock.uptimeMillis()
        song = next
        field.contentDescription = next.title
        drawTopBars()
        Native.choose(Song.files.indexOf(next.file(settings.tapEveryNote)))
        show(Screen.Ask)
        Log.i("MusiKeys", "chose ${next.id} in ${SystemClock.uptimeMillis() - started} ms")
    }

    /** Draws the two pictures that hold the title again, for the song chosen now. */
    private fun drawTopBars() {
        val (waiting, playing) = art?.topBars(song.title) ?: return
        Native.setTopBars(waiting, playing)
        waiting.recycle()
        playing.recycle()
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
        val next = GameArt(this, width, height, animations, labels, serif, bold)
        val title = song.title
        // On the same thread as the loading, so Play turns on only once the songs and piano are there too
        worker.execute {
            if (!loaded) return@execute
            val pictures = next.pictures(title)
            Native.setArt(next.layout(), pictures)
            // C++ has its own copy: without this, tens of MB stay until the next garbage collection
            pictures.forEach { it.recycle() }
            runOnUiThread { artIsReady(next) }
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) = Native.setSurface(null)

    private fun artIsReady(ready: GameArt) {
        art = ready
        // A song may have been chosen while the pictures were drawn
        drawTopBars()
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
                if (screen == Screen.Playing && event.getY(index) >= (art?.hudHeight ?: 0f)) {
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
        if (art == null) return
        // Opens the stream again when it was lost
        if (!Native.openSound()) return say(R.string.no_sound)
        val audio = getSystemService(AudioManager::class.java)
        // Refused during a phone call: the song would play through it, and nothing would stop it
        if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return say(R.string.sound_in_use)
        if (!Native.play()) {
            audio.abandonAudioFocusRequest(focus)
            return
        }
        ending = null
        field.removeCallbacks(showEndLater)
        show(Screen.Playing)
    }

    private fun say(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun stopSong() {
        if (screen == Screen.Playing) ended(Native.stop())
    }

    // Android 12 has no OnBackInvokedDispatcher
    @Deprecated("Deprecated in Java")
    @SuppressLint("GestureBackNavigation")
    override fun onBackPressed() {
        @Suppress("DEPRECATION")
        if (screen == Screen.Songs) super.onBackPressed() else back()
    }

    /** Called on the draw thread when a song ends on its own: a missed tile, or the last note has rung. */
    fun onSongStop(reason: Int, hits: Int, total: Int) {
        runOnUiThread { if (screen == Screen.Playing) finishSong(Reason.entries[reason], hits, total) }
    }

    /** Handles what [Native.tap] and [Native.stop] return. */
    private fun ended(result: Int) {
        if (result >= 0 && screen == Screen.Playing) {
            finishSong(Reason.entries[result and 0xFF], result shr 8, Native.total())
        }
    }

    private fun finishSong(reason: Reason, hits: Int, total: Int) {
        show(Screen.Stopping)

        // Saved at once, so it is kept even when the app is closed during the second before the end screen
        val result = outcome(results.getInt(song.id, 0), hits, total)
        if (result.isNewBest) results.edit().putInt(song.id, result.best).apply()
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
        showTune(findViewById(R.id.tune))
        val title = findViewById<TextView>(R.id.end_title)
        title.setText(title(shown.reason))
        findViewById<TextView>(R.id.end_line).setText(
            if (shown.reason == Reason.Finished) R.string.line_finished else R.string.line_stopped,
        )
        // TalkBack reads the title when the screen appears, so it says why the song stopped
        end.accessibilityPaneTitle = title.text
        end.scrollTo(0, 0)
        show(Screen.End)
        Log.i("MusiKeys", Native.stats())
    }

    // The song's name above the percentage, smaller when it needs more than one line
    private fun showTune(tune: TextView) {
        tune.text = song.title
        tune.textSize = 25f  // in sp
        if (tune.paint.measureText(song.title) > 162 * resources.displayMetrics.density) tune.textSize = 20f
    }
}
