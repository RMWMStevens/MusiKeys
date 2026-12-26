package dev.roelstevens.musikeys

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.util.concurrent.Executors

/**
 * True when a change of sound focus ends what plays: a phone call or other music does. A message sound only
 * asks the others to play softer, and the song goes on.
 */
fun endsSound(focusChange: Int): Boolean =
    focusChange < 0 && focusChange != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK

/**
 * The one activity: the song list, the songs to earn, the settings, the game and the end screen. The game
 * itself is drawn and judged in C++; this class shows the menus, passes on each finger that goes down, and keeps
 * the best results and the opened songs.
 */
class MainActivity : Activity(), SurfaceHolder.Callback {
    private enum class Screen { Songs, Earn, Settings, Timing, Line, Ask, Playing, Stopping, End }

    private val worker = Executors.newSingleThreadExecutor()
    private val serif: Typeface by lazy { Typeface.createFromAsset(assets, "fonts/Marcellus-Regular.ttf") }
    private val plain: Typeface by lazy { Typeface.createFromAsset(assets, "fonts/AlegreyaSans-Regular.ttf") }
    private val bold: Typeface by lazy { Typeface.createFromAsset(assets, "fonts/AlegreyaSans-Bold.ttf") }
    private val results by lazy { getSharedPreferences("results", MODE_PRIVATE) }
    private val opened by lazy { getSharedPreferences("opened", MODE_PRIVATE) }
    private val progress by lazy {
        Progress(
            best = { results.getInt(it, 0) },
            opened = { opened.getBoolean(it, false) },
            save = ::saveOpened,
        )
    }
    // TalkBack says "button" after a row's title, composer and stars
    private val asButton = object : View.AccessibilityDelegate() {
        override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(host, info)
            info.className = Button::class.java.name
        }
    }
    private val settings by lazy {
        val stored = getSharedPreferences("settings", MODE_PRIVATE)
        Settings(
            stored::getBoolean,
            { key, value -> stored.edit().putBoolean(key, value).apply() },
            stored::getInt,
            { key, value -> stored.edit().putInt(key, value).apply() },
        )
    }

    // The sound output: which device the stream plays to, and whether that is Bluetooth
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    private var outputBluetooth = false
    private var pretendBluetooth = false  // the debug build can pretend the sound goes to Bluetooth

    private fun soundGoesToBluetooth(): Boolean {
        if (pretendBluetooth) return true
        val id = Native.soundDeviceId()
        if (id <= 0) return false
        val device = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).find { it.id == id } ?: return false
        return device.type in BLUETOOTH_TYPES
    }

    /** Checks the sound output; true when it changed. A change ends a song and restarts the Timing screen. */
    private fun pushOutput(): Boolean {
        val bluetooth = soundGoesToBluetooth()
        if (bluetooth == outputBluetooth) return false
        outputBluetooth = bluetooth
        outputChanged()
        return true
    }

    /** The output changed: a song ends as when you leave the app, and the Timing screen starts its notes
     * again, or leaves with a message when the stream stays gone. */
    private fun outputChanged() {
        stopSong()
        if (screen == Screen.Timing) restartTiming()
        if (screen == Screen.Settings) refreshTimingRow()
    }

    /** Starts the Timing screen's notes again with the timing in use now; leaves for Settings with a
     * message when the stream cannot be opened. */
    private fun restartTiming() {
        // The stream may be gone for good: leave with a message, or the tiles fall without a sound
        if (!Native.openSound()) {
            say(R.string.no_sound)
            show(Screen.Settings)
            return
        }
        // The reopen can land on another output than the caller sampled while the stream was down.
        // Set it directly, not via pushOutput(): that recurses into outputChanged() and restartTiming()
        outputBluetooth = soundGoesToBluetooth()
        Native.stopTiming()
        if (Native.startTiming(timingNow())) timingScreen?.refresh()
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) { pushOutput() }
        override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) { pushOutput() }
    }

    /** The timing in use now: the Bluetooth value while the sound goes to Bluetooth, else the other. */
    private fun timingNow() = settings.timingNow(outputBluetooth)

    private fun setTimingNow(value: Int) = settings.setTimingNow(outputBluetooth, value)

    /** Less motion: the player's choice once stored, until then the phone's "Remove animations". */
    private fun lessMotionNow() = settings.lessMotion(!ValueAnimator.areAnimatorsEnabled())

    private lateinit var field: SurfaceView
    private lateinit var songs: View
    private var settingsScreen: View? = null  // inflated on first use, so the cold start stays fast
    private var timingScreenView: View? = null
    private var lineScreen: View? = null
    private lateinit var ask: View
    private lateinit var askText: TextView
    private lateinit var playButton: Button
    private lateinit var stopButton: View
    private lateinit var end: ScrollView
    private lateinit var earnScreen: View
    private lateinit var earn: SongsToEarn
    private var timingScreen: TimingScreen? = null  // built when the Timing screen inflates
    private var rows = listOf<View>()
    private var lockedRows = listOf<View>()
    private lateinit var toEarnTitle: View

    private var screen = Screen.Songs
    private var song = Song.all.first()
    private var loaded = false  // only the worker thread touches it
    private var art: GameArt? = null  // set once its pictures are in C++
    private var drawnFor: Triple<Int, Int, Boolean>? = null
    private var autoplayWaits = false
    private var backRegistered = false

    private val showEndLater = Runnable { showEnd() }
    private var ending: Ending? = null

    /** [openings] is how many songs the stars could open before this play. */
    private data class Ending(val reason: Reason, val outcome: Outcome, val stars: Int, val openings: Int)

    private val focus by lazy {
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            // A phone call or another app's music ends the song
            .setOnAudioFocusChangeListener { change ->
                if (endsSound(change)) {
                    stopSong()
                    earn.stopListening()
                    if (screen == Screen.Timing) show(Screen.Settings)
                }
            }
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
        ask = findViewById(R.id.ask)
        askText = findViewById(R.id.ask_text)
        playButton = findViewById(R.id.play)
        stopButton = findViewById(R.id.stop)
        stopButton.accessibilityDelegate = asButton  // a plain View: TalkBack would not say it can be pressed
        end = findViewById(R.id.end)
        earnScreen = findViewById(R.id.earn)
        toEarnTitle = findViewById(R.id.to_earn_title)
        earn = SongsToEarn(this, progress, ::addRow, ::takeSound, ::giveSoundBack, ::choose) { settings.speed.percent }
        setUpSongs(rebuilt = savedInstanceState != null)
        dress()
        findViewById<View>(R.id.open_settings).setOnClickListener { show(Screen.Settings) }
        audioManager.registerAudioDeviceCallback(deviceCallback, Handler(Looper.getMainLooper()))

        Native.attach(this, applicationContext)
        Native.reset()
        field.holder.addCallback(this)
        listenForTaps()
        playButton.setOnClickListener { play() }
        findViewById<Button>(R.id.again).setOnClickListener { play() }
        findViewById<Button>(R.id.to_songs).setOnClickListener { showSongs() }
        stopButton.setOnClickListener { back() }
        // For the checks on a phone: the debug build sets results it is given, so the list shows them
        autoplayWaits = DebugHooks.apply(this, intent, settings) { pretendBluetooth = it }
        showSongs()
        // And it plays by itself, the song it is told or the first
        if (autoplayWaits) {
            val wanted = intent.getStringExtra("song") ?: song.id
            choose(
                Song.all.find { it.id == wanted }
                    ?: error("No song '$wanted': give one of ${Song.all.joinToString { it.id }}"),
            )
        }

        // The piano and the songs are read off the main thread; Play waits for them
        worker.execute {
            loaded = Native.load(assets, Song.files.toTypedArray())
            // Said at once too: Listen on the songs to earn stays off, and that screen has no text for it
            if (!loaded) runOnUiThread { askText.setText(R.string.broken); say(R.string.broken) }
        }
    }

    // Written before the next line runs, so an opened song stays open when the app is killed at once
    @SuppressLint("ApplySharedPref")
    private fun saveOpened(id: String) {
        opened.edit().putBoolean(id, true).commit()
    }

    private fun dress() {
        for (menu in listOf(songs, earnScreen, end)) menu.background = Lacquer()
        findViewById<GrandPianoView>(R.id.grand).face = bold
        findViewById<StarsView>(R.id.count_stars).size = 26 * resources.displayMetrics.density
        val faces = mapOf(
            serif to listOf(R.id.songs_title, R.id.to_earn_title, R.id.tune, R.id.percent, R.id.end_title),
            plain to listOf(R.id.ask_text, R.id.best, R.id.end_line, R.id.stars_text, R.id.speed_only),
            bold to listOf(
                R.id.play, R.id.again, R.id.to_songs, R.id.count_text, R.id.choose_a_song, R.id.open_choose,
                R.id.ask_speed, R.id.end_speed_label, R.id.end_slow, R.id.end_normal, R.id.end_fast,
            ),
        )
        for ((face, ids) in faces) for (id in ids) findViewById<TextView>(id).typeface = face
        earn.setFaces(serif, plain, bold)
        findViewById<ChoicesView>(R.id.end_speed_choices).onPress(::pickSongSpeed)
    }

    /** A speed picked on the end screen: kept for this song only, and the screen says so. */
    private fun pickSongSpeed(index: Int) {
        val speed = SongSpeed.entries[index]
        settings.setSpeedOf(song.id, speed)
        findViewById<TextView>(R.id.speed_only).apply {
            text = getString(R.string.speed_this_song, getString(speed.word))
            visibility = View.VISIBLE
        }
    }

    /** The look of the Settings screen; called once its views inflate. */
    private fun dressSettings() {
        settingsScreen?.background = Lacquer()
        val faces = mapOf(
            serif to listOf(R.id.settings_title),
            plain to listOf(
                R.id.about_text, R.id.speed_about_text, R.id.bluetooth_about_text, R.id.less_motion_about_text,
                R.id.licences_text,
            ),
            bold to listOf(
                R.id.every_note_label, R.id.speed_label, R.id.speed_slow, R.id.speed_normal, R.id.speed_fast,
                R.id.timing_label, R.id.timing_value, R.id.line_label, R.id.line_value,
                R.id.bluetooth_label, R.id.less_motion_label, R.id.licences_label,
            ),
        )
        for ((face, ids) in faces) for (id in ids) findViewById<TextView>(id).typeface = face
    }

    /** The look of the red line height screen; called once its views inflate. */
    private fun dressLine() {
        val faces = mapOf(
            serif to listOf(R.id.line_title),
            bold to listOf(R.id.line_word),
        )
        for ((face, ids) in faces) for (id in ids) findViewById<TextView>(id).typeface = face
    }

    /** The look of the Timing screen; called once its views inflate. */
    private fun dressTiming() {
        val faces = mapOf(
            serif to listOf(R.id.timing_title),
            plain to listOf(R.id.timing_help),
            bold to listOf(R.id.timing_screen_value),
        )
        for ((face, ids) in faces) for (id in ids) findViewById<TextView>(id).typeface = face
    }

    /** Adds the row of one song: its title and composer, read by TalkBack as one button. */
    private fun addRow(list: ViewGroup, entry: Song): View {
        val row = layoutInflater.inflate(R.layout.row, list, false)
        row.findViewById<TextView>(R.id.row_title).apply { text = entry.title; typeface = serif }
        row.findViewById<TextView>(R.id.row_composer).apply { text = entry.composer; typeface = plain }
        row.findViewById<StarsView>(R.id.row_stars).size = 18 * resources.displayMetrics.density
        row.accessibilityDelegate = asButton
        list.addView(row)
        return row
    }

    private fun setUpSongs(rebuilt: Boolean) {
        val list = findViewById<ViewGroup>(R.id.list)
        fun songRow(entry: Song) = addRow(list, entry).apply { setOnClickListener { choose(entry) } }
        val (toEarn, first) = Song.all.partition { it.toEarn }
        rows = first.map(::songRow)
        fun addEarnRows() {
            rows += toEarn.map(::songRow)
            val earnList = findViewById<ViewGroup>(R.id.to_earn_list)
            lockedRows = toEarn.map { entry ->
                addRow(earnList, entry).apply {
                    findViewById<View>(R.id.row_stars).visibility = View.GONE
                    findViewById<View>(R.id.row_lock).visibility = View.VISIBLE
                    contentDescription = getString(R.string.locked_row, entry.title, entry.composer)
                    setOnClickListener { showSongsToEarn(entry) }
                }
            }
        }
        // The songs to earn stand below the first screen: on a fresh start their rows are made after the first
        // frame, so the app starts no slower for them. A screen built again must be whole at once, or it comes
        // back scrolled less far
        if (rebuilt) {
            addEarnRows()
        } else {
            list.post {
                addEarnRows()
                fillSongs()
            }
        }
        findViewById<View>(R.id.choose_a_song).setOnClickListener { showSongsToEarn(progress.locked.first()) }
        findViewById<View>(R.id.open_choose).setOnClickListener { showSongsToEarn(progress.locked.first()) }
        findViewById<View>(R.id.earn_back).setOnClickListener { showSongs() }
        setUpAbout(R.id.stars_about, R.id.stars_text)
    }

    /** An (i) button with the text it shows and hides, closed at first. */
    private fun setUpAbout(button: Int, explanation: Int) {
        val about = findViewById<View>(button)
        val text = findViewById<View>(explanation)
        about.stateDescription = getString(R.string.hidden)
        about.setOnClickListener {
            val open = text.visibility != View.VISIBLE
            text.visibility = visibleIf(open)
            about.stateDescription = getString(if (open) R.string.shown else R.string.hidden)
        }
    }

    /** The Settings screen inflates the first time it opens, so the cold start does not pay for its views. */
    private fun ensureSettings() {
        if (settingsScreen != null) return
        findViewById<ViewStub>(R.id.settings_stub).inflate()
        settingsScreen = findViewById(R.id.settings)
        dressSettings()
        setUpSettings()
    }

    /** The Timing screen inflates the first time it opens, for the same reason. */
    private fun ensureTiming() {
        if (timingScreenView != null) return
        findViewById<ViewStub>(R.id.timing_stub).inflate()
        timingScreenView = findViewById(R.id.timing)
        dressTiming()
        findViewById<View>(R.id.timing_back).setOnClickListener { show(Screen.Settings) }
        timingScreen = TimingScreen(this, ::timingNow, ::setTimingNow)
    }

    /** The red line height screen inflates the first time it opens, for the same reason. */
    private fun ensureLine() {
        if (lineScreen != null) return
        findViewById<ViewStub>(R.id.line_stub).inflate()
        lineScreen = findViewById(R.id.line)
        dressLine()
        findViewById<View>(R.id.line_back).setOnClickListener { show(Screen.Settings) }
        findViewById<View>(R.id.line_down).setOnClickListener { stepLine(-1) }
        findViewById<View>(R.id.line_up).setOnClickListener { stepLine(1) }
    }

    /** Moves the red line one height down (-1) or up (1). */
    private fun stepLine(step: Int) {
        val heights = LineHeight.upwards
        settings.lineHeight = heights[(heights.indexOf(settings.lineHeight) + step).coerceIn(heights.indices)]
        showLineWord()
        showLine()
    }

    /** The word of the height on the red line screen, and which arrow still moves the line. */
    private fun showLineWord() {
        val height = settings.lineHeight
        findViewById<TextView>(R.id.line_word).apply {
            text = getString(height.word)
            contentDescription = getString(R.string.line_row, getString(height.word))
        }
        for ((id, end) in listOf(R.id.line_down to LineHeight.upwards.first(), R.id.line_up to LineHeight.upwards.last())) {
            findViewById<View>(id).apply {
                isEnabled = height != end
                alpha = if (isEnabled) 1f else .35f
            }
        }
    }

    /** Puts the red line at the chosen height. The pictures stay: only their places move. */
    private fun showLine() {
        val shown = art ?: return
        Native.setLine(shown.lineY(settings.lineHeight.share))
    }

    private fun setUpSettings() {
        findViewById<View>(R.id.settings_back).setOnClickListener { showSongs() }
        val timingRow = findViewById<View>(R.id.timing_row)
        // Disabled until the songs are loaded, as the Play button is: a tap would do nothing
        timingRow.isEnabled = art != null
        timingRow.setOnClickListener { openTiming() }

        // Disabled with the Timing row: its screen shows the pictures
        val lineRow = findViewById<View>(R.id.line_row)
        lineRow.isEnabled = art != null
        lineRow.accessibilityDelegate = asButton
        lineRow.setOnClickListener { openLine() }

        findViewById<ChoicesView>(R.id.speed_choices).onPress { settings.speed = SongSpeed.entries[it] }
        setUpAbout(R.id.speed_about, R.id.speed_about_text)

        val everyNote = findViewById<Switch>(R.id.every_note)
        everyNote.setOnCheckedChangeListener { _, checked -> settings.tapEveryNote = checked }
        setUpAbout(R.id.about, R.id.about_text)

        findViewById<View>(R.id.timing_row).accessibilityDelegate = asButton

        val bluetooth = findViewById<Switch>(R.id.bluetooth_mode)
        bluetooth.setOnCheckedChangeListener { _, checked -> settings.bluetoothMode = checked }
        setUpAbout(R.id.bluetooth_about, R.id.bluetooth_about_text)

        val lessMotion = findViewById<Switch>(R.id.less_motion)
        // On a change, not a click: a swipe sends no click. Setting the switch to what is in use, as
        // `refreshSettings` does, stores nothing, so the phone's "Remove animations" still counts
        lessMotion.setOnCheckedChangeListener { _, checked ->
            if (checked != lessMotionNow()) {
                settings.setLessMotion(checked)
                artMayHaveChanged()
            }
        }
        setUpAbout(R.id.less_motion_about, R.id.less_motion_about_text)

        // Music and licences: a row that opens its text, like the (i) buttons
        val licencesRow = findViewById<View>(R.id.licences_row)
        val licencesText = findViewById<View>(R.id.licences_text)
        val chevron = findViewById<ImageView>(R.id.licences_chevron)
        licencesRow.contentDescription = getString(R.string.music_licences)
        licencesRow.accessibilityDelegate = asButton
        licencesRow.stateDescription = getString(R.string.hidden)
        licencesRow.setOnClickListener {
            val open = licencesText.visibility != View.VISIBLE
            licencesText.visibility = visibleIf(open)
            chevron.rotation = if (open) 270f else 90f
            licencesRow.stateDescription = getString(if (open) R.string.shown else R.string.hidden)
        }
    }

    /** The Timing row shows the value in use now; called when Settings opens and the output changes. */
    private fun refreshTimingRow() {
        val row = findViewById<View>(R.id.timing_row)
        val ms = timingNow()
        findViewById<TextView>(R.id.timing_value).text = getString(R.string.timing_value, ms)
        row.contentDescription = getString(R.string.timing_row, ms)
    }

    /** Fills the Settings screen with the stored values; called when it opens. */
    private fun refreshSettings() {
        findViewById<ChoicesView>(R.id.speed_choices).mark(settings.speed.ordinal)
        val height = getString(settings.lineHeight.word)
        findViewById<TextView>(R.id.line_value).text = height
        findViewById<View>(R.id.line_row).contentDescription = getString(R.string.line_row, height)
        findViewById<Switch>(R.id.every_note).isChecked = settings.tapEveryNote
        findViewById<Switch>(R.id.bluetooth_mode).isChecked = settings.bluetoothMode
        findViewById<Switch>(R.id.less_motion).isChecked = lessMotionNow()
        refreshTimingRow()
    }

    /** Opens the Timing screen with the sound ready; says why when it cannot be had. */
    private fun openTiming() {
        ensureTiming()
        if (!takeSound()) return
        if (!Native.startTiming(timingNow())) {
            giveSoundBack()
            return
        }
        timingScreen?.refresh()
        show(Screen.Timing)
    }

    /** Opens the red line height screen. It asks for no sound, so other music plays on. */
    private fun openLine() {
        ensureLine()
        showLineWord()
        Native.startFalling()
        show(Screen.Line)
    }

    /** Shows one screen, with what belongs to it. */
    private fun show(next: Screen) {
        // The Settings, Timing and red line screens inflate on first use
        if (next == Screen.Settings) ensureSettings()
        if (next == Screen.Timing) ensureTiming()
        // Leaving the Timing screen stops its notes
        if (screen == Screen.Timing && next != Screen.Timing) {
            Native.stopTiming()
            giveSoundBack()
        }
        if (screen == Screen.Line && next != Screen.Line) Native.stopTiming()
        screen = next
        // Listening stops when the player goes elsewhere
        if (next != Screen.Earn) earn.stopListening()
        if (next == Screen.Settings) {
            pushOutput()
            refreshSettings()
        }
        songs.visibility = visibleIf(next == Screen.Songs)
        earnScreen.visibility = visibleIf(next == Screen.Earn)
        settingsScreen?.visibility = visibleIf(next == Screen.Settings)
        timingScreenView?.visibility = visibleIf(next == Screen.Timing)
        lineScreen?.visibility = visibleIf(next == Screen.Line)
        ask.visibility = visibleIf(next == Screen.Ask)
        end.visibility = visibleIf(next == Screen.End)
        stopButton.visibility = visibleIf(next == Screen.Ask || next == Screen.Playing)
        stopButton.contentDescription = getString(if (next == Screen.Playing) R.string.stop else R.string.back_to_songs)
        // TalkBack must not find the game behind a menu; on Timing and the red line screen the field is decoration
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
            Screen.Timing, Screen.Line -> show(Screen.Settings)
            else -> showSongs()
        }
    }

    private fun showSongs() {
        fillSongs()
        show(Screen.Songs)
    }

    private fun fillSongs() {
        // An opened song stands below the first ones; the others stand under "To earn"
        for ((entry, row) in Song.all.zip(rows)) {
            row.visibility = visibleIf(progress.isOpen(entry))
            val stars = progress.starsOf(entry)
            row.findViewById<StarsView>(R.id.row_stars).count = stars
            row.contentDescription = getString(R.string.song_row, entry.title, entry.composer, stars)
        }
        for ((entry, row) in Song.all.filter { it.toEarn }.zip(lockedRows)) {
            row.visibility = visibleIf(!progress.isOpen(entry))
        }
        toEarnTitle.visibility = visibleIf(progress.locked.isNotEmpty())
        showCount(progress.count())
    }

    /** What stands above the list: the stars towards the next song, or what they can open. */
    private fun showCount(count: Count) {
        val stars = findViewById<StarsView>(R.id.count_stars)
        stars.visibility = visibleIf(count is Count.Stars)
        if (count is Count.Stars) stars.count = count.towardsNext
        findViewById<TextView>(R.id.count_text).text = when (count) {
            is Count.Stars -> getString(R.string.stars_of_three, count.towardsNext)
            is Count.ToOpen -> resources.getQuantityString(R.plurals.songs_to_open, count.songs, count.songs)
            Count.AllOpen -> getString(R.string.all_open)
        }
        findViewById<View>(R.id.choose_a_song).visibility = visibleIf(count is Count.ToOpen)
    }

    private fun showSongsToEarn(picked: Song) {
        earn.show(picked)
        show(Screen.Earn)
    }

    /** Opens the screen before [next], in the version the setting asks for. */
    private fun choose(next: Song) {
        val started = SystemClock.uptimeMillis()
        song = next
        field.contentDescription = next.title
        ask.accessibilityPaneTitle = next.title
        drawTopBars()
        val speed = settings.speedOf(next.id)
        findViewById<TextView>(R.id.ask_speed).apply {
            text = getString(R.string.song_speed_is, getString(speed.word))
            visibility = visibleIf(speed != SongSpeed.Normal)
        }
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
        pushOutput()
        // The phone's "Remove animations" may have changed while the app was away: the switch and the pictures
        if (screen == Screen.Settings) refreshSettings()
        artMayHaveChanged()
    }

    override fun onPause() {
        stopSong()
        earn.stopListening()
        // Leaving the Timing screen stops its notes, and the red line screen goes back the same way
        if (screen == Screen.Timing || screen == Screen.Line) show(Screen.Settings)
        // Leaving the app shows the end screen at once, so it is there on return
        if (ending != null) showEnd()
        Native.closeSound()
        super.onPause()
    }

    override fun onDestroy() {
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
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
        rebuildArt(width, height)
    }

    /** Puts "Play again" at the height of the red line, so the finger finds it where it was playing. */
    private fun placeAgain() {
        val shown = art ?: return
        val again = findViewById<Button>(R.id.again)
        findViewById<View>(R.id.end_buttons).minimumHeight =
            shown.lineFromBottom(settings.lineHeight.share).toInt() + again.minHeight / 2
    }

    /** Redraws the pictures when the size or the less motion setting changed; keeps them otherwise. */
    private fun rebuildArt(width: Int, height: Int) {
        val animations = !lessMotionNow()
        // The pictures stay right when the surface comes back at the same size, as after leaving the app
        val wanted = Triple(width, height, animations)
        if (wanted == drawnFor) return
        drawnFor = wanted
        val labels = listOf(R.string.missed, R.string.too_early, R.string.too_late, R.string.wrong_column, R.string.stopped)
            .map { getString(it) }
        val next = GameArt(this, width, height, animations, labels, serif, bold)
        val title = song.title
        val line = settings.lineHeight.share
        // On the same thread as the loading, so Play turns on only once the songs and piano are there too
        worker.execute {
            if (!loaded) return@execute
            val pictures = next.pictures(title)
            Native.setArt(next.layout(line), pictures)
            // C++ has its own copy: without this, tens of MB stay until the next garbage collection
            pictures.forEach { it.recycle() }
            runOnUiThread { artIsReady(next, title) }
        }
    }

    /** Redraws the pictures when the phone or the player changed less motion; called from onResume and the switch. */
    private fun artMayHaveChanged() {
        if (field.width > 0 && field.height > 0) rebuildArt(field.width, field.height)
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) = Native.setSurface(null)

    private fun artIsReady(ready: GameArt, drawnTitle: String) {
        art = ready
        // The words before a song stand right under the top bar, whose height follows the text size
        val words = findViewById<View>(R.id.ask_words)
        (words.layoutParams as ViewGroup.MarginLayoutParams).topMargin = ready.hudHeight.toInt()
        words.requestLayout()
        // A song may have been chosen, or the line moved, while the pictures were drawn
        if (song.title != drawnTitle) drawTopBars()
        showLine()
        placeAgain()  // the end screen may be open when the size changes
        playButton.isEnabled = true
        settingsScreen?.findViewById<View>(R.id.timing_row)?.isEnabled = true
        settingsScreen?.findViewById<View>(R.id.line_row)?.isEnabled = true
        earn.allowListening()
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
        if (art == null || !takeSound()) return
        val bluetooth = outputBluetooth
        if (!Native.play(settings.speedOf(song.id).percent, timingNow(), settings.automatic(bluetooth))) {
            giveSoundBack()
            return
        }
        ending = null
        field.removeCallbacks(showEndLater)
        show(Screen.Playing)
    }

    /** Makes the sound ready to play, or says why it cannot be had. */
    private fun takeSound(): Boolean {
        // Opens the stream again when it was lost
        if (!Native.openSound()) return say(R.string.no_sound)
        pushOutput()
        // Refused during a phone call: the song would play through it, and nothing would stop it
        val asked = audioManager.requestAudioFocus(focus)
        return asked == AudioManager.AUDIOFOCUS_REQUEST_GRANTED || say(R.string.sound_in_use)
    }

    private fun giveSoundBack() {
        audioManager.abandonAudioFocusRequest(focus)
    }

    private fun say(text: Int): Boolean {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        return false
    }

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

    /** Called on an Oboe thread when the sound stream's route changes. */
    fun onRouteChanged() {
        runOnUiThread { pushOutput() }
    }

    /** Called on the draw thread when the sound stream was lost on the Timing screen. */
    fun onSoundLost() {
        runOnUiThread {
            val changed = pushOutput()
            if (screen == Screen.Timing && !changed) restartTiming()
        }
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
        val openings = progress.openings
        val result = outcome(results.getInt(song.id, 0), hits, total)
        if (result.isNewBest) results.edit().putInt(song.id, result.best).apply()
        ending = Ending(reason, result, starsFor(hits, total), openings)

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
        giveSoundBack()
        val percent = shown.outcome.percent
        findViewById<GrandPianoView>(R.id.grand).percent = percent
        findViewById<StarsView>(R.id.stars).count = shown.stars
        findViewById<TextView>(R.id.percent).text = getString(R.string.percent, percent)
        findViewById<TextView>(R.id.best).text =
            if (shown.outcome.isNewBest) getString(R.string.new_best) else getString(R.string.best, shown.outcome.best)
        findViewById<TextView>(R.id.tune).text = song.title
        findViewById<ChoicesView>(R.id.end_speed_choices).mark(settings.speedOf(song.id).ordinal)
        findViewById<View>(R.id.speed_only).visibility = View.INVISIBLE
        showAfter(shown.reason, progress.after(shown.openings))
        // TalkBack reads this when the screen appears, so it says why the song stopped before anything else
        end.accessibilityPaneTitle = getString(title(shown.reason))
        end.scrollTo(0, 0)
        placeAgain()
        show(Screen.End)
        Log.i("MusiKeys", Native.stats())
    }

    /** The title and line at the end: why the song stopped, or the song the stars can now open. */
    private fun showAfter(reason: Reason, after: After) {
        val opened = after as? After.NewOpening
        findViewById<TextView>(R.id.end_title).text = if (opened != null) {
            resources.getQuantityString(R.plurals.songs_to_open, opened.openings, opened.openings)
        } else {
            getString(title(reason))
        }
        val line = when (after) {
            is After.NewOpening -> after.towardsNext?.let { getString(R.string.then_stars, it) }
            is After.MoreStars -> resources.getQuantityString(R.plurals.more_stars, after.needed, after.needed)
            After.Nothing -> getString(
                if (reason == Reason.Finished) R.string.line_finished else R.string.line_stopped,
            )
        }
        findViewById<TextView>(R.id.end_line).apply {
            text = line
            // The gap below the title stays when there is no line
            visibility = if (line == null) View.INVISIBLE else View.VISIBLE
        }
        // With a song to open, "Choose a song" is the white button
        findViewById<View>(R.id.open_choose).visibility = visibleIf(opened != null)
        findViewById<Button>(R.id.again).apply {
            setBackgroundResource(if (opened != null) R.drawable.outline else R.drawable.pill)
            setTextColor(getColor(if (opened != null) R.color.ink else R.color.ebony))
        }
    }

    private companion object {
        /** The output device types that count as Bluetooth sound, which comes late. No permission needed. */
        // TYPE_BLE_BROADCAST is from API 33; the constant is inlined, and older phones never report that type
        @SuppressLint("InlinedApi")
        val BLUETOOTH_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
            AudioDeviceInfo.TYPE_BLE_BROADCAST,
            AudioDeviceInfo.TYPE_HEARING_AID,
        )
    }
}
