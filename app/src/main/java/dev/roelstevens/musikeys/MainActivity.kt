package dev.roelstevens.musikeys

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Typeface
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.Button
import android.widget.CheckBox
import android.widget.ListView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executors

/**
 * True when a change of sound focus ends what plays: a phone call or other music does. A message sound only
 * asks the others to play softer, and the song goes on.
 */
fun endsSound(focusChange: Int): Boolean =
    focusChange < 0 && focusChange != AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK

/**
 * The one activity: the song list, the songs to earn, the statistics, the settings, the game and the end screen.
 * The game itself is drawn and judged in C++; this class shows the menus, passes on each finger that goes down or
 * lifts, and keeps the best results, the opened songs and the rounds played.
 */
class MainActivity : Activity(), SurfaceHolder.Callback {
    private enum class Screen { Songs, Statistics, Settings, Timing, Line, Ask, Playing, Stopping, Great, End }
    private enum class FileAction { Save, Restore }

    private var fileAction: FileAction? = null
    private val worker = Executors.newSingleThreadExecutor()
    // The plays' own thread: the other one reads the songs at the start, and the statistics must not wait for that
    private val playsWorker = Executors.newSingleThreadExecutor()
    private val plays by lazy { Plays(File(filesDir, Plays.NAME)) }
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
    private val storedSettings by lazy { getSharedPreferences("settings", MODE_PRIVATE) }
    private val settings by lazy {
        Settings(
            storedSettings::getBoolean,
            { key, value -> storedSettings.edit().putBoolean(key, value).apply() },
            storedSettings::getInt,
            { key, value -> storedSettings.edit().putInt(key, value).apply() },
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
        if (screen == Screen.Settings) settingsScreen?.refreshTiming()
    }

    /** Starts the Timing screen's notes again with the timing in use now; leaves for Settings with a
     * message when the stream cannot be opened or nothing can be drawn. */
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
        // As in `openTiming`: only a drawing that could not be built again refuses
        if (!Native.startTiming(timingNow())) {
            say(R.string.no_drawing)
            show(Screen.Settings)
            return
        }
        timingScreen?.refresh()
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
    private var settingsView: View? = null  // inflated on first use, so the cold start stays fast
    private var settingsScreen: SettingsScreen? = null  // built when the Settings screen inflates
    private var timingScreenView: View? = null
    private var lineView: View? = null
    private var lineScreen: LineScreen? = null  // built when the red line height screen inflates
    private var statisticsView: View? = null
    private var statistics: StatisticsScreen? = null  // built when the Statistics screen inflates
    private var greatScreen: View? = null
    private var greatSince = 0L
    private var round = 1
    private var roundSpeed = RoundSpeed(100, 100)  // of the round played last
    private var openingsBefore = 0  // how many songs the stars could open before round 1
    private var barTitle = ""  // the title in the top bar's pictures
    private lateinit var ask: View
    private lateinit var askText: TextView
    private lateinit var playButton: Button
    private lateinit var stopButton: View
    private lateinit var end: ScrollView
    private lateinit var earnScreen: View
    private lateinit var earn: SongsToEarn
    private var timingScreen: TimingScreen? = null  // built when the Timing screen inflates
    private lateinit var songList: SongList
    private var lockedListAdapter: SongList? = null
    private lateinit var songListView: ListView
    private lateinit var pickListView: ListView
    private lateinit var songsHeader: View  // inside the list, so its views are looked up in it
    private lateinit var songsSearch: SearchBar
    private val searching get() = ::songsSearch.isInitialized && songsSearch.isOpen
    private var songsCount: Count = Count.Stars(0)
    private var rowOpen = false
    private var rowAnimating = false
    private var searchSongs = listOf<Song>()
    private var savedListPosition = 0
    private var savedListTop = 0
    private var songListBottom = 0
    private var pickListBottom = 0

    private var screen = Screen.Songs
    private var song = Song.all.first()
    private var loaded = false  // only the worker thread touches it
    private var art: GameArt? = null  // set once its pictures are in C++
    private var drawnFor: Triple<Int, Int, Boolean>? = null
    private var autoplayWaits = false
    private var backRegistered = false
    private var menuTransition: MenuTransition? = null

    private data class MenuTransition(
        val old: View,
        val next: View,
        val oldFocusability: Int,
    )

    private val showEndLater = Runnable { showEnd() }
    private var ending: Ending? = null

    private data class Ending(
        val reason: Reason,
        val outcome: Outcome,
        val stars: Int,
        val round: Int,
        val bestRound: BestRound,
    )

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
                    if (screen == Screen.Great) showEnd()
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
        fileAction = savedInstanceState?.getString(STATE_FILE_ACTION)?.let { saved ->
            FileAction.entries.find { it.name == saved }
        }
        // The whole screen from the first frame: a surface that changes size later means drawing every picture twice
        window.setDecorFitsSystemWindows(false)
        window.attributes = window.attributes.apply { fitInsetsTypes = 0 }
        // The keyboard must not resize the drawing surface; the song lists take its inset themselves
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        setContentView(R.layout.main)
        field = findViewById(R.id.field)
        songs = findViewById(R.id.songs)
        ask = findViewById(R.id.ask)
        askText = findViewById(R.id.ask_text)
        playButton = findViewById(R.id.play)
        stopButton = findViewById(R.id.stop)
        stopButton.accessibilityDelegate = AsButton  // a plain View: TalkBack would not say it can be pressed
        end = findViewById(R.id.end)
        earnScreen = findViewById(R.id.earn)
        earn = SongsToEarn(
            this, progress, ::takeSound, ::giveSoundBack, ::choose, { settings.speed.percent },
            ::panelAllowed, ::lockedStateChanged, ::panelChanged, ::lessMotionNow,
        )
        dress()
        setUpSongs()
        setUpImeInsets()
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
        Native.keepBursts(settings.bufferBursts)  // before the sound opens, in `onResume`
        if (fileAction == null) showSongs() else show(Screen.Settings)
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
            // Said at once too: a tap on a locked song plays nothing, and that screen has no text for it
            if (!loaded) runOnUiThread { askText.setText(R.string.broken); say(R.string.broken) }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_FILE_ACTION, fileAction?.name)
        super.onSaveInstanceState(outState)
    }

    /** Opens Android's own file screen. No permission is needed for the uri the player returns. */
    @Suppress("DEPRECATION")
    private fun openProgressFile(action: FileAction) {
        val saving = action == FileAction.Save
        val intent = Intent(if (saving) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/plain")
        if (saving) intent.putExtra(Intent.EXTRA_TITLE, progressFileName(LocalDate.now()))
        fileAction = action
        try {
            startActivityForResult(intent, if (saving) SAVE_FILE_REQUEST else OPEN_FILE_REQUEST)
        } catch (e: ActivityNotFoundException) {
            fileScreenFailed(action, e)
        } catch (e: SecurityException) {
            fileScreenFailed(action, e)
        }
    }

    private fun fileScreenFailed(action: FileAction, error: Exception) {
        fileAction = null
        Log.e("MusiKeys", "The file screen could not be opened: ${error.javaClass.simpleName}")
        say(if (action == FileAction.Save) R.string.progress_save_failed else R.string.progress_restore_failed)
    }

    /** A canceled file screen is silent. Android delivers an outstanding result to the recreated activity. */
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val action = when (requestCode) {
            SAVE_FILE_REQUEST -> FileAction.Save
            OPEN_FILE_REQUEST -> FileAction.Restore
            else -> return
        }
        fileAction = null
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (action == FileAction.Save) saveProgressTo(uri) else restoreProgressFrom(uri)
    }

    /** Saves after the rounds still queued on this worker, so a round that just ended is in the file. */
    private fun saveProgressTo(uri: Uri) {
        playsWorker.execute {
            try {
                val state = readProgressState()
                val file = progressFileOf(state, fileSettings(settings, storedSettings.all.keys))
                val stream = contentResolver.openOutputStream(uri, "wt")
                    ?: throw IOException("The file screen returned no output stream")
                stream.bufferedWriter(Charsets.UTF_8).use { it.write(ProgressFile.serialize(file)) }
                runOnUiThread { say(R.string.progress_saved) }
            } catch (e: IOException) {
                fileWorkFailed(FileAction.Save, e)
            } catch (e: SecurityException) {
                fileWorkFailed(FileAction.Save, e)
            }
        }
    }

    /** Checks the whole file before the first write, then keeps the better of the phone and the file. */
    private fun restoreProgressFrom(uri: Uri) {
        playsWorker.execute {
            try {
                val stream = contentResolver.openInputStream(uri)
                    ?: throw IOException("The file screen returned no input stream")
                val text = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val file = ProgressFile.parse(text)
                if (file == null) {
                    runOnUiThread { say(R.string.progress_invalid) }
                    return@execute
                }
                val current = readProgressState()
                val knownSongs = Song.all.mapTo(mutableSetOf()) { it.id }
                val merged = mergeProgress(current, file, knownSongs)
                writeProgressChanges(current, merged)
                restoreFileSettings(settings, file.settings, knownSongs)
                val added = merged.plays.drop(current.plays.size)
                if (added.isNotEmpty()) plays.add(*added.toTypedArray())
                runOnUiThread {
                    refreshAfterRestore()
                    val unlocked = Song.all.count(progress::isOpen)
                    val message = resources.getQuantityString(
                        R.plurals.progress_restored, unlocked, progress.stars, unlocked,
                    )
                    say(message)
                }
            } catch (e: IOException) {
                fileWorkFailed(FileAction.Restore, e)
            } catch (e: SecurityException) {
                fileWorkFailed(FileAction.Restore, e)
            }
        }
    }

    private fun fileWorkFailed(action: FileAction, error: Exception) {
        Log.e("MusiKeys", "The progress file work failed: ${error.javaClass.simpleName}")
        runOnUiThread {
            say(if (action == FileAction.Save) R.string.progress_save_failed else R.string.progress_restore_failed)
        }
    }

    /** Reads every store on the plays worker; the preference maps also keep ids of songs this version knows no more. */
    private fun readProgressState(): ProgressState {
        val best = mutableMapOf<String, Int>()
        val numbers = mutableMapOf<String, Int>()
        val speeds = mutableMapOf<String, Int>()
        for ((key, value) in results.all) {
            when {
                key.startsWith("round_speed_") -> speeds[key.removePrefix("round_speed_")] = value as Int
                key.startsWith("round_") -> numbers[key.removePrefix("round_")] = value as Int
                else -> best[key] = value as Int
            }
        }
        val rounds = (numbers.keys + speeds.keys).associateWith { id ->
            BestRound(numbers[id] ?: 1, speeds[id]?.takeIf { it > 0 })
        }
        return ProgressState(
            best = best,
            rounds = rounds,
            opened = opened.all.filterValues { it == true }.keys,
            plays = plays.read(),
        )
    }

    /** Writes only values that changed. A false commit is an error, not a successful restore. */
    private fun writeProgressChanges(before: ProgressState, after: ProgressState) {
        val keptResults = results.edit()
        var resultsChanged = false
        for ((id, percent) in after.best) {
            if (before.best[id] == percent) continue
            keptResults.putInt(id, percent)
            resultsChanged = true
        }
        for ((id, round) in after.rounds) {
            if (before.rounds[id] == round) continue
            keptResults.putInt("round_$id", round.round)
            if (round.speed == null) keptResults.remove("round_speed_$id")
            else keptResults.putInt("round_speed_$id", round.speed)
            resultsChanged = true
        }
        if (resultsChanged && !keptResults.commit()) throw IOException("The results could not be kept")

        val newOpened = after.opened - before.opened
        if (newOpened.isEmpty()) return
        val keptOpened = opened.edit()
        for (id in newOpened) keptOpened.putBoolean(id, true)
        if (!keptOpened.commit()) throw IOException("The opened songs could not be kept")
    }

    /** Settings getters read the store at once; these calls refresh the views and native drawing that cache values. */
    private fun refreshAfterRestore() {
        settingsScreen?.refresh()
        lineScreen?.refresh()
        showLine()
        placeAgain()
        artMayHaveChanged()
        val moves = !lessMotionNow()
        window.decorView.giveOnPress(moves)
        songsHeader.giveOnPress(moves)
        fillSongs()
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
        window.decorView.setTypefaces(
            mapOf(
                serif to listOf(R.id.songs_title, R.id.tune, R.id.percent, R.id.end_title),
                plain to listOf(R.id.ask_text, R.id.best, R.id.end_line, R.id.stars_text, R.id.speed_only),
                bold to listOf(
                    R.id.play, R.id.again, R.id.to_songs, R.id.count_text, R.id.open_choose,
                    R.id.ask_speed, R.id.ask_speed_up, R.id.round, R.id.end_speed_label, R.id.end_slow,
                    R.id.end_normal, R.id.end_fast,
                ),
            ),
        )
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

    /** The look of the Timing screen; called once its views inflate. */
    private fun dressTiming() {
        window.decorView.setTypefaces(
            mapOf(
                serif to listOf(R.id.timing_title),
                plain to listOf(R.id.timing_help),
                bold to listOf(R.id.timing_screen_value),
            ),
        )
    }

    /** The look of a new row of a song list: TalkBack reads it as one button. */
    private fun dressRow(row: View) {
        row.findViewById<TextView>(R.id.row_title).typeface = serif
        row.findViewById<TextView>(R.id.row_composer).typeface = plain
        row.findViewById<TextView>(R.id.row_round).typeface = plain
        row.findViewById<StarsView>(R.id.row_stars).size = 18 * resources.displayMetrics.density
        row.accessibilityDelegate = AsButton
    }

    /** A row of either song list. Locked rows share their play/stop binding with search results. */
    private fun bindRow(row: View, entry: Song) {
        if (!progress.isOpen(entry)) {
            earn.bindRow(row, entry) {
                if (::songsSearch.isInitialized) songsSearch.hideKeyboard()
            }
            return
        }
        row.setBackgroundResource(R.drawable.row)
        row.isActivated = false
        row.stateDescription = null
        row.findViewById<View>(R.id.row_result).visibility = View.VISIBLE
        row.findViewById<View>(R.id.row_sign).visibility = View.GONE
        row.findViewById<TextView>(R.id.row_title).setTextColor(getColor(R.color.ink))
        row.findViewById<TextView>(R.id.row_composer).setTextColor(getColor(R.color.quiet))
        val stars = progress.starsOf(entry)
        row.findViewById<StarsView>(R.id.row_stars).apply {
            visibility = View.VISIBLE
            count = stars
        }
        // From round 2 on: a song played whole once has its 3 stars to say that
        val best = bestRoundOf(entry.id).takeIf { it.round > 1 }
        row.findViewById<TextView>(R.id.row_round).apply {
            visibility = visibleIf(best != null)
            text = best?.let(::roundText)
        }
        val spoken = getString(R.string.song_row, entry.title, spokenBy(row, entry), stars)
        row.contentDescription = if (best == null) spoken else "$spoken, ${spokenRound(best)}"
        row.setOnClickListener { openSong(entry) }
    }

    /** A tap on an unlocked song opens it; a locked one comes only from Statistics. */
    private fun openSong(entry: Song) {
        if (progress.isOpen(entry)) choose(entry) else showSongsToEarn(entry)
    }

    private fun bestRoundOf(id: String) = BestRound(
        results.getInt("round_$id", 1),
        results.getInt("round_speed_$id", 0).takeIf { it > 0 },  // none for a round kept by an earlier version
    )

    private fun speedWord(percent: Int) = getString(SongSpeed.nearest(percent).word).lowercase()

    /** A best round as the lists show it: "5x (normal)", or "5x" when its speed is not known. */
    private fun roundText(best: BestRound) =
        best.speed?.let { getString(R.string.row_round_at, best.round, speedWord(it)) }
            ?: getString(R.string.row_round, best.round)

    /** What TalkBack says of a best round. */
    private fun spokenRound(best: BestRound) =
        best.speed?.let { getString(R.string.spoken_round_at, best.round, speedWord(it)) }
            ?: getString(R.string.spoken_round, best.round)

    /** Called after [dress]: what stands above the songs moves into the list here. */
    private fun setUpSongs() {
        songsHeader = findViewById(R.id.songs_header)
        findViewById<View>(R.id.open_statistics).setOnClickListener { show(Screen.Statistics) }
        findViewById<View>(R.id.open_settings).setOnClickListener { show(Screen.Settings) }
        setUpOrder()
        findViewById<View>(R.id.open_choose).setOnClickListener { showSongs(rowOpen = true) }
        window.decorView.setUpAbout(R.id.stars_about, R.id.stars_text)
        songListView = findViewById(R.id.song_list)
        songListBottom = songListView.paddingBottom
        songList = SongList(
            songListView, songsHeader, ::dressRow, ::bindRow, { it.typeface = serif },
        ) { it.typeface = bold }
        pickListView = findViewById(R.id.pick_list)
        pickListBottom = pickListView.paddingBottom
        earn.header.accessibilityDelegate = AsButton
        earn.header.setOnClickListener { setRowOpen(!rowOpen) }
        findViewById<View>(R.id.earn_open_search).setOnClickListener { openSongsSearch() }
        findViewById<View>(R.id.open_search).setOnClickListener { openSongsSearch() }
        setSongsTitleLayout()
    }

    /** Inflates the one search field on first use, so the cold start does not pay for it. */
    private fun openSongsSearch() {
        if (rowOpen) setRowOpen(false, animate = false)
        if (!::songsSearch.isInitialized) {
            songsSearch = SearchBar(
                activity = this,
                header = findViewById<ViewStub>(R.id.songs_search_stub).inflate(),
                list = songListView,
                listHeader = songsHeader,
                onChange = ::fillSongs,
                onOpenChange = { open ->
                    if (!open) {
                        earn.clear()
                        placeRow(animate = false)
                        songListView.setSelection(0)
                    }
                    updateBackRegistration()
                    updateListInsets()
                },
                onKeyboardChange = ::searchKeyboardChanged,
            )
            songsSearch.setFaces(plain)
        }
        songsSearch.open()
    }

    private fun setUpImeInsets() {
        window.decorView.setOnApplyWindowInsetsListener { _, insets ->
            val visible = insets.isVisible(WindowInsets.Type.ime())
            val bottom = if (visible) insets.getInsets(WindowInsets.Type.ime()).bottom else 0
            if (::songsSearch.isInitialized) {
                songsSearch.setKeyboardVisible(visible, bottom)
            }
            updateListInsets()
            insets
        }
    }

    private fun searchKeyboardChanged() {
        if (::songsSearch.isInitialized && songsSearch.keyboardVisible) earn.stopListening()
        earn.refreshPanel(animate = false)
        updateListInsets()
    }

    private fun panelAllowed(): Boolean {
        if (::songsSearch.isInitialized && songsSearch.keyboardVisible) return false
        if (searching) return earn.picked?.let { it in searchSongs } == true
        return rowOpen
    }

    private fun lockedStateChanged() {
        for ((row, song) in songList.rows()) {
            if (!progress.isOpen(song)) earn.mark(row, song)
        }
        for ((row, song) in lockedListAdapter?.rows().orEmpty()) {
            if (!progress.isOpen(song)) earn.mark(row, song)
        }
    }

    private fun panelChanged() {
        updateListInsets()
        ensurePickedVisible()
    }

    /** At a large font size the title gets its own line, so all four actions keep their 48 dp targets. */
    private fun setSongsTitleLayout() {
        if (resources.configuration.fontScale < 1.5f) return
        val bar = findViewById<LinearLayout>(R.id.songs_title_bar)
        val title = findViewById<TextView>(R.id.songs_title)
        val actions = findViewById<LinearLayout>(R.id.songs_actions)
        bar.orientation = LinearLayout.VERTICAL
        title.layoutParams = (title.layoutParams as LinearLayout.LayoutParams).apply {
            width = ViewGroup.LayoutParams.MATCH_PARENT
            weight = 0f
        }
        (actions.layoutParams as LinearLayout.LayoutParams).width = ViewGroup.LayoutParams.MATCH_PARENT
        actions.gravity = Gravity.END or Gravity.CENTER_VERTICAL
    }

    /** The order button and its menu: the order of both song lists, and whether they stand in groups. */
    private fun setUpOrder() {
        val button = findViewById<View>(R.id.open_order)
        button.setOnClickListener {
            val menu = layoutInflater.inflate(R.layout.order_menu, findViewById(android.R.id.content), false)
            val density = resources.displayMetrics.density
            val popup = PopupWindow(menu, (252 * density).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT, true)
            popup.elevation = 12 * density
            fun chosen() {
                popup.dismiss()
                val keys = button.isFocused
                fillSongs()
                // A keyboard user stays on the button: the layout of the new rows hands the focus to the first one
                // and scrolls the header, with the button, out of the list
                if (keys) {
                    val list = findViewById<ListView>(R.id.song_list)
                    list.postOnAnimation {
                        list.post {
                            list.scrollListBy(-list.height)
                            button.requestFocus()
                        }
                    }
                }
            }
            menu.findViewById<TextView>(R.id.sort_by).typeface = plain
            val sorts = menu.findViewById<RadioGroup>(R.id.sorts)
            for (sort in SongSort.entries) {
                val row = sorts.getChildAt(sort.ordinal) as RadioButton
                row.typeface = bold
                row.setText(sort.word)
                row.isChecked = sort == settings.songSort
                row.setOnClickListener {
                    settings.songSort = sort
                    chosen()
                }
            }
            menu.findViewById<CheckBox>(R.id.group_by_difficulty).apply {
                typeface = bold
                isChecked = settings.groupByDifficulty
                setOnClickListener {
                    settings.groupByDifficulty = isChecked
                    chosen()
                }
            }
            button.isActivated = true
            popup.setOnDismissListener { button.isActivated = false }
            // Below the button, its right edge at that of the settings button, 2 buttons further (statistics, settings)
            popup.showAsDropDown(button, (96 * density).toInt(), 0, Gravity.END)
        }
    }

    private fun lockedEntries() = SongOrder.locked(progress.locked, settings.songSort, settings.groupByDifficulty)

    /** The locked adapter is built on first use, so the cold start does not pay for it. */
    private fun lockedList(): SongList {
        lockedListAdapter?.let { return it }
        return SongList(pickListView, null, ::dressRow, ::bindRow, {}) { it.typeface = bold }.also {
            lockedListAdapter = it
        }
    }

    /** Current wrapping height, including a label or Search visibility change not laid out yet. */
    private fun rowHeaderHeight(): Int {
        if (songs.width == 0) return 0
        earn.header.measure(
            View.MeasureSpec.makeMeasureSpec(songs.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        return earn.header.measuredHeight
    }

    /** The row, panel and keyboard each add their own height once, on the list that is actually shown. */
    private fun updateListInsets() {
        val panel = if (earn.panelVisible) earn.bottom.height else 0
        val listBottom = if (searching && earn.panelVisible) 0 else songListBottom
        val headerHeight = rowHeaderHeight()
        val row = if (!searching && (!rowOpen || rowAnimating) && earnScreen.visibility == View.VISIBLE) {
            headerHeight
        } else {
            0
        }
        val ime = if (::songsSearch.isInitialized) songsSearch.keyboardInset else 0
        songListView.setPadding(
            songListView.paddingLeft, songListView.paddingTop, songListView.paddingRight,
            listBottom + row + panel + ime,
        )
        pickListView.setPadding(
            pickListView.paddingLeft, 0, pickListView.paddingRight, pickListBottom + panel,
        )
        val params = pickListView.layoutParams as ViewGroup.MarginLayoutParams
        if (params.topMargin != headerHeight) {
            params.topMargin = headerHeight
            pickListView.layoutParams = params
        }
    }

    /** Scrolls only when the new panel covers the picked row, and only by the covered height. */
    private fun ensurePickedVisible() {
        val song = earn.picked ?: return
        if (!earn.panelVisible) return
        val listView = if (searching) songListView else if (rowOpen) pickListView else return
        val adapter = if (searching) songList else lockedList()
        val row = adapter.rows().firstOrNull { it.second == song }?.first ?: return
        listView.post {
            if (!earn.panelVisible || earn.picked != song) return@post
            val rowAt = IntArray(2)
            val panelAt = IntArray(2)
            row.getLocationOnScreen(rowAt)
            earn.bottom.getLocationOnScreen(panelAt)
            val covered = rowAt[1] + row.height - panelAt[1]
            if (covered > 0) listView.scrollListBy(covered)
        }
    }

    /** The Settings screen inflates the first time it opens, so the cold start does not pay for its views. */
    private fun ensureSettings() {
        if (settingsScreen != null) return
        findViewById<ViewStub>(R.id.settings_stub).inflate()
        val root = findViewById<View>(R.id.settings)
        root.background = Lacquer()
        settingsView = root
        settingsScreen = SettingsScreen(
            root, settings, ::timingNow, ::lessMotionNow, serif, plain, bold, ::openTiming, ::openLine,
            ::artMayHaveChanged,
            { openProgressFile(FileAction.Save) },
            { openProgressFile(FileAction.Restore) },
        ).apply { allowPictures(art != null) }  // as the Play button: off until the songs are loaded
        findViewById<View>(R.id.settings_back).setOnClickListener { showSongs() }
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
        val root = findViewById<View>(R.id.line)
        lineView = root
        lineScreen = LineScreen(root, settings, serif, bold, ::showLine)
        findViewById<View>(R.id.line_back).setOnClickListener { show(Screen.Settings) }
    }

    /** The Statistics screen inflates the first time it opens, for the same reason as Settings. */
    private fun ensureStatistics() {
        if (statistics != null) return
        findViewById<ViewStub>(R.id.statistics_stub).inflate()
        val root = findViewById<View>(R.id.statistics)
        root.background = Lacquer()
        statisticsView = root
        statistics = StatisticsScreen(
            root, progress, ::bestRoundOf, { results.getInt(it, 0) }, ::roundText, ::spokenRound, serif, plain, bold,
            ::openSong,
        )
        findViewById<View>(R.id.statistics_back).setOnClickListener { showSongs() }
        root.setUpAbout(R.id.played_about, R.id.played_about_text)
        root.setUpAbout(R.id.hardest_about, R.id.hardest_about_text)
    }

    /** Fills the Statistics screen: the kept results at once, the plays once they are read. */
    private fun refreshStatistics() {
        val asked = SystemClock.uptimeMillis()
        statistics?.refresh()
        // After the plays still to be added, on the same thread
        playsWorker.execute {
            val totals = try {
                totalsOf(plays.read())
            } catch (e: IOException) {
                Log.e("MusiKeys", "The plays could not be read", e)
                runOnUiThread { say(R.string.statistics_unreadable) }
                return@execute
            }
            runOnUiThread {
                statistics?.show(totals)
                Log.i("MusiKeys", "statistics in ${SystemClock.uptimeMillis() - asked} ms")
            }
        }
    }

    /** Adds this round to the file of every play, off the main thread. A round with no tile hit is no play. */
    private fun keepPlay(reason: Reason, hits: Int, total: Int, speed: Int) {
        if (hits == 0) return
        val id = song.id
        val number = round
        val ms = Native.playedMs()
        playsWorker.execute {
            val at = OffsetDateTime.now().truncatedTo(ChronoUnit.SECONDS)
                .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            try {
                plays.add(Play(at, id, speed, number, hits, total, ms, reason))
            } catch (e: IOException) {
                Log.e("MusiKeys", "This play was not kept", e)
            }
        }
    }

    /** The great-job screen inflates the first time a whole song is played. */
    private fun ensureGreat() {
        if (greatScreen != null) return
        findViewById<ViewStub>(R.id.great_stub).inflate()
        greatScreen = findViewById(R.id.great)
        findViewById<TextView>(R.id.great_title).typeface = serif
        for (id in listOf(R.id.great_more, R.id.quit)) findViewById<TextView>(id).typeface = bold
        findViewById<StarsView>(R.id.great_stars).size = 58 * resources.displayMetrics.density
        findViewById<View>(R.id.great_press).apply {
            accessibilityDelegate = AsButton
            setOnClickListener { continueFaster() }
        }
        findViewById<View>(R.id.quit).setOnClickListener { if (greatShownLongEnough()) showEnd() }
    }

    /** A finger still tapping the last tiles must not press what comes over them. */
    private fun greatShownLongEnough() = SystemClock.uptimeMillis() - greatSince >= GREAT_WAIT_MS

    /** Over the field after a whole song; the result is stored by now. */
    private fun showGreat() {
        ensureGreat()
        greatSince = SystemClock.uptimeMillis()
        val words = getString(if (roundSpeed.fasterNext(Native.top())) R.string.press_faster else R.string.press_on)
        findViewById<TextView>(R.id.great_more).text = words
        findViewById<View>(R.id.great_press).contentDescription = "${getString(R.string.great_job)} $words"
        val stars = findViewById<StarsView>(R.id.great_stars)
        stars.count = 3
        greatScreen?.scrollTo(0, 0)
        show(Screen.Great)
        if (lessMotionNow()) return
        stars.pop()
        findViewById<View>(R.id.great_title).apply {
            scaleX = .5f
            scaleY = .5f
            animate().scaleX(1f).scaleY(1f).setStartDelay(100).setDuration(450)
                .setInterpolator(OvershootInterpolator())
        }
    }

    /** The next round of the same song, faster; it waits for a tap on its first tile. */
    private fun continueFaster() {
        if (screen != Screen.Great || !greatShownLongEnough()) return
        round += 1
        if (startRound()) return
        round -= 1
        showEnd()
    }

    /** Puts the red line at the chosen height. The pictures stay: only their places move. */
    private fun showLine() {
        val shown = art ?: return
        Native.setLine(shown.lineY(settings.lineHeight.share))
    }

    /** Opens the Timing screen with the sound ready; says why when it cannot be had. */
    private fun openTiming() {
        ensureTiming()
        if (!takeSound()) return
        // As in `startRound`: from this screen, only a drawing that could not be built again refuses
        if (!Native.startTiming(timingNow())) {
            giveSoundBack()
            say(R.string.no_drawing)
            return
        }
        timingScreen?.refresh()
        show(Screen.Timing)
    }

    /** Opens the red line height screen. It asks for no sound, so other music plays on. */
    private fun openLine() {
        ensureLine()
        lineScreen?.refresh()
        if (!Native.startFalling()) {
            say(R.string.no_drawing)
            return
        }
        show(Screen.Line)
    }

    /** Shows one screen, with what belongs to it. */
    private fun show(next: Screen) {
        completeMenuTransition()
        // The Statistics and Settings screens inflate on first use
        if (next == Screen.Statistics) ensureStatistics()
        if (next == Screen.Settings) ensureSettings()
        val previous = screen
        // Leaving the Timing screen stops its notes
        if (screen == Screen.Timing && next != Screen.Timing) {
            Native.stopTiming()
            giveSoundBack()
        }
        if (screen == Screen.Line && next != Screen.Line) Native.stopTiming()
        val changed = screen != next
        screen = next
        // A search keeps its query on Songs, but not an open keyboard on another screen
        if (next != Screen.Songs && ::songsSearch.isInitialized) songsSearch.hideKeyboard()
        // Listening stops when the player goes elsewhere
        if (next != Screen.Songs) earn.stopListening()
        if (next == Screen.Settings) {
            pushOutput()
            settingsScreen?.refresh()
        }
        if (next == Screen.Statistics) refreshStatistics()
        val fadeMenu = changed && !lessMotionNow() && isMenuScreen(previous) && isMenuScreen(next)
        songs.visibility = visibleIf(next == Screen.Songs || (fadeMenu && previous == Screen.Songs))
        statisticsView?.visibility = visibleIf(next == Screen.Statistics || (fadeMenu && previous == Screen.Statistics))
        settingsView?.visibility = visibleIf(next == Screen.Settings || (fadeMenu && previous == Screen.Settings))
        timingScreenView?.visibility = visibleIf(next == Screen.Timing)
        lineView?.visibility = visibleIf(next == Screen.Line)
        ask.visibility = visibleIf(next == Screen.Ask)
        end.visibility = visibleIf(next == Screen.End || (fadeMenu && previous == Screen.End))
        greatScreen?.visibility = visibleIf(next == Screen.Great)
        move(next, changed, viewFor(previous), fadeMenu)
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
        updateBackRegistration()
    }

    /** Back goes towards the songs, but an active search on Songs gets the first two presses. */
    private fun updateBackRegistration() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val needed = screen != Screen.Songs || rowOpen || searching
        if (backRegistered == needed) return
        backRegistered = needed
        val callback = backCallback as OnBackInvokedCallback
        if (backRegistered) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        } else {
            onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback)
        }
    }

    private fun viewFor(screen: Screen): View? = when (screen) {
        Screen.Songs -> songs
        Screen.Statistics -> statisticsView
        Screen.Settings -> settingsView
        Screen.Timing -> timingScreenView
        Screen.Line -> lineView
        Screen.Ask -> ask
        Screen.Great -> greatScreen
        Screen.End -> end
        Screen.Playing, Screen.Stopping -> null
    }

    private fun isMenuScreen(screen: Screen) =
        screen == Screen.Songs || screen == Screen.Statistics || screen == Screen.Settings || screen == Screen.End

    /** The animations of a screen that comes up: it fades in, and its buttons give a little when pressed. */
    private fun move(next: Screen, changed: Boolean, oldView: View?, fadeMenu: Boolean) {
        val view = viewFor(next) ?: return
        val moves = !lessMotionNow()
        view.giveOnPress(moves)
        // A list takes its header in only once it is laid out
        if (next == Screen.Songs) {
            songsHeader.giveOnPress(moves)
        }
        view.animate().cancel()
        view.alpha = 1f
        if (!moves || !changed) return
        if (fadeMenu && oldView != null) {
            startMenuTransition(oldView, view)
        } else {
            view.alpha = 0f
            view.animate().alpha(1f).setStartDelay(0).setDuration(150)
        }
    }

    /** The old opaque menu stays whole under the new one; no frame exposes the game field between them. */
    private fun startMenuTransition(old: View, next: View) {
        menuTransition = MenuTransition(old, next, (old as ViewGroup).descendantFocusability)
        old.alpha = 1f
        old.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        (old as ViewGroup).descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        next.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        next.z = 1f  // also when XML puts the returning Songs below the screen it replaces
        next.alpha = 0f
        next.animate().alpha(1f).setDuration(150).withEndAction(::completeMenuTransition).start()
    }

    private fun completeMenuTransition() {
        val transition = menuTransition ?: return
        menuTransition = null
        transition.next.animate().cancel()
        transition.old.visibility = View.GONE
        transition.old.alpha = 1f
        transition.old.z = 0f
        transition.old.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        (transition.old as ViewGroup).descendantFocusability = transition.oldFocusability
        transition.next.z = 0f
        transition.next.alpha = 1f
    }

    /** A short handoff takes no touches, so a tap cannot press the old screen through the fading new one. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (menuTransition != null || rowAnimating) return true
        return super.dispatchTouchEvent(event)
    }

    private fun back() {
        if (screen == Screen.Songs && searching && songsSearch.back()) return
        if (screen == Screen.Songs && rowOpen) {
            setRowOpen(false)
            return
        }
        when (screen) {
            Screen.Playing -> stopSong()
            Screen.Stopping, Screen.Great -> showEnd()
            Screen.Timing, Screen.Line -> show(Screen.Settings)
            else -> showSongs()
        }
    }

    /** Shows Songs with the row closed, or open for the end screen's Choose button. A returning search stays. */
    private fun showSongs(rowOpen: Boolean = false) {
        if (rowOpen && searching) songsSearch.close()
        earnScreen.animate().cancel()
        rowAnimating = false
        val count = progress.count()
        this.rowOpen = rowOpen && count.rowOpenings != null
        if (rowOpen) {
            savedListPosition = 0
            savedListTop = 0
        }
        earn.clear()
        fillSongs(count)
        show(Screen.Songs)
        if (this.rowOpen) pickListView.setSelection(0)
        placeRow(animate = false)
        updateBackRegistration()
    }

    private fun fillSongs(count: Count = progress.count()) {
        songsCount = count
        // Filter before SongOrder, so the order, groups and headings are those of the results
        val query = if (::songsSearch.isInitialized) songsSearch.query else ""
        val (open, locked) = Song.all.partition { progress.isOpen(it) }
        val matchingOpen = if (query.isEmpty()) open else SongSearch.filter(open, query)
        val matchingLocked = if (query.isEmpty()) locked else SongSearch.filter(locked, query)
        val entries = SongOrder.songs(
            matchingOpen,
            if (searching) matchingLocked else emptyList(),
            settings.songSort,
            settings.groupByDifficulty,
            stars = progress::starsOf,
        )
        if (searching) {
            songList.show(entries)
            searchSongs = entries.mapNotNull { (it as? Entry.Row)?.song }
            val picked = earn.picked
            if (picked != null && picked !in searchSongs) earn.stopListening()
            songsSearch.setResultCount(SongOrder.countSongs(entries))
            songsSearch.keepFocus()
        } else {
            searchSongs = emptyList()
            if (rowOpen) lockedList().show(lockedEntries()) else songList.show(entries)
        }
        showCount(count)
        updateRowLabel()
        updatePageVisibility()
        earn.refreshPanel(animate = false)
        updateListInsets()
    }

    /** What stands above the list: the stars towards the next song, or all songs unlocked. */
    private fun showCount(count: Count) {
        songsHeader.findViewById<View>(R.id.count_row).visibility = visibleIf(count !is Count.ToOpen)
        val stars = songsHeader.findViewById<StarsView>(R.id.count_stars)
        stars.visibility = visibleIf(count is Count.Stars)
        if (count is Count.Stars) {
            stars.count = count.towardsNext
            songsHeader.findViewById<TextView>(R.id.count_text).text =
                getString(R.string.stars_of_three, count.towardsNext)
        }
        if (count == Count.AllOpen) {
            songsHeader.findViewById<TextView>(R.id.count_text).text = getString(R.string.all_open)
        }
        if (count is Count.ToOpen) {
            songsHeader.findViewById<View>(R.id.stars_text).visibility = View.GONE
            songsHeader.findViewById<View>(R.id.stars_about).stateDescription = getString(R.string.hidden)
        }
    }

    private fun updateRowLabel() {
        val openings = songsCount.rowOpenings ?: return
        earn.title.text = if (openings == 0) {
            getString(R.string.songs_to_earn)
        } else {
            resources.getQuantityString(R.plurals.unlock_available, openings, openings)
        }
        earn.header.contentDescription = earn.title.text
        earn.header.stateDescription = getString(if (rowOpen) R.string.expanded else R.string.collapsed)
        findViewById<View>(R.id.earn_open_search).visibility = visibleIf(rowOpen)
    }

    /** Only the active list is visible and reachable in the steady state; both draw during the slide. */
    private fun updatePageVisibility() {
        val available = songsCount.rowOpenings != null
        earnScreen.visibility = visibleIf(!searching && available)
        songListView.visibility = visibleIf(searching || !rowOpen || rowAnimating)
        pickListView.visibility = visibleIf(!searching && available && (rowOpen || rowAnimating))
        val songsHidden = !searching && (rowOpen || rowAnimating)
        val lockedHidden = searching || !rowOpen || rowAnimating
        songListView.importantForAccessibility =
            if (songsHidden) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_YES
        pickListView.importantForAccessibility =
            if (lockedHidden) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_YES
        songListView.descendantFocusability =
            if (songsHidden) ViewGroup.FOCUS_BLOCK_DESCENDANTS else ViewGroup.FOCUS_BEFORE_DESCENDANTS
        pickListView.descendantFocusability =
            if (lockedHidden) ViewGroup.FOCUS_BLOCK_DESCENDANTS else ViewGroup.FOCUS_BEFORE_DESCENDANTS
    }

    private fun setRowOpen(open: Boolean, animate: Boolean = true) {
        if (open) {
            savedListPosition = songListView.firstVisiblePosition
            savedListTop = songListView.getChildAt(0)?.top ?: 0
        }
        earnScreen.animate().cancel()
        rowAnimating = false
        rowOpen = open
        earn.clear()
        fillSongs()
        if (open) pickListView.setSelection(0)
        placeRow(animate, restoreScroll = !open)
        updateBackRegistration()
    }

    /** Slides the whole locked page, so its header and the songs under it move together. */
    private fun placeRow(animate: Boolean, restoreScroll: Boolean = false) {
        if (searching || songsCount.rowOpenings == null) {
            earnScreen.animate().cancel()
            rowAnimating = false
            updatePageVisibility()
            return
        }
        val headerHeight = rowHeaderHeight()
        if (songs.height == 0 || headerHeight == 0) {
            if (screen == Screen.Songs) earnScreen.post { placeRow(false, restoreScroll) }
            return
        }
        val target = if (rowOpen) 0f else (songs.height - headerHeight).toFloat()
        val chevron = findViewById<View>(R.id.earn_chevron)
        val rule = findViewById<View>(R.id.earn_rule)
        // The rule marks the row's top edge while closed and the header's bottom edge when open.
        val ruleTarget = if (rowOpen) (headerHeight - rule.measuredHeight).toFloat() else 0f
        earnScreen.animate().cancel()
        chevron.animate().cancel()
        rule.animate().cancel()
        if (!animate || lessMotionNow()) {
            earnScreen.translationY = target
            chevron.rotation = if (rowOpen) 90f else -90f
            rule.translationY = ruleTarget
            rowAnimating = false
            updatePageVisibility()
            afterRowMove(restoreScroll)
            return
        }
        rowAnimating = true
        updatePageVisibility()
        earnScreen.animate().translationY(target).setDuration(150).withEndAction {
            rowAnimating = false
            updatePageVisibility()
            afterRowMove(restoreScroll)
        }.start()
        chevron.animate().rotation(if (rowOpen) 90f else -90f).setDuration(150).start()
        rule.animate().translationY(ruleTarget).setDuration(150).start()
    }

    private fun afterRowMove(restoreScroll: Boolean) {
        if (rowOpen && earn.picked == null) {
            pickListView.post {
                if (rowOpen && earn.picked == null) pickListView.setSelectionFromTop(0, 0)
            }
        }
        if (restoreScroll && !rowOpen && !searching) {
            songListView.postOnAnimation {
                songListView.post {
                    if (!rowOpen && !searching) {
                        val child = songListView.getChildAt(savedListPosition - songListView.firstVisiblePosition)
                        // A laid-out list can ignore a new selection; an attached row keeps its exact offset here.
                        if (child != null) {
                            songListView.scrollListBy(child.top - savedListTop)
                        } else {
                            songListView.setSelectionFromTop(savedListPosition, savedListTop)
                        }
                    }
                }
            }
        }
        updateListInsets()
        updateBackRegistration()
    }

    /** A locked song tapped in Statistics: the row opens with it picked and playing. */
    private fun showSongsToEarn(picked: Song) {
        showSongs(rowOpen = true)
        earn.pickAndListen(picked)
        lockedList().scrollTo(picked)
    }

    /** Opens the screen before [next]. */
    private fun choose(next: Song) {
        val started = SystemClock.uptimeMillis()
        song = next
        field.contentDescription = next.title
        ask.accessibilityPaneTitle = next.title
        round = 1
        drawTopBars()
        findViewById<View>(R.id.ask_speed_up).visibility = visibleIf(settings.speedUp)
        val speed = settings.speedOf(next.id)
        findViewById<TextView>(R.id.ask_speed).apply {
            text = getString(R.string.song_speed_is, getString(speed.word))
            visibility = visibleIf(speed != SongSpeed.Normal)
        }
        Native.choose(Song.files.indexOf(next.id), settings.holdLongNotes)
        show(Screen.Ask)
        Log.i("MusiKeys", "chose ${next.id} in ${SystemClock.uptimeMillis() - started} ms")
    }

    /** The top bar's title: the song's, from round 2 on the round. */
    private fun topTitle() = if (round > 1) getString(R.string.round_title, round) else song.title

    /** Draws the two pictures that hold the title again, for the song or round now. */
    private fun drawTopBars() {
        val title = topTitle()
        val (waiting, playing) = art?.topBars(title) ?: return
        barTitle = title
        Native.setTopBars(waiting, playing)
        waiting.recycle()
        playing.recycle()
    }

    override fun onResume() {
        super.onResume()
        // Opened here so the first note is not late; `takeSound` says so when it could not be
        Native.openSound()
        pushOutput()
        // The phone's "Remove animations" may have changed while the app was away: the switch and the pictures
        if (screen == Screen.Settings) settingsScreen?.refresh()
        artMayHaveChanged()
    }

    override fun onPause() {
        stopSong()
        earn.stopListening()
        // Leaving the Timing screen stops its notes, and the red line screen goes back the same way
        if (screen == Screen.Timing || screen == Screen.Line) show(Screen.Settings)
        // Leaving the app shows the end screen at once, so it is there on return
        if (ending != null) showEnd()
        // After dropouts while listening or on the Timing screen too; an equal value is not written again
        settings.bufferBursts = Native.bursts()
        super.onPause()
    }

    override fun onStop() {
        // Here, not in onPause: the notes of a stopped song fade out before the stream closes
        Native.closeSound()
        super.onStop()
    }

    override fun onDestroy() {
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
        worker.shutdown()
        playsWorker.shutdown()  // only refuses new work: the plays still to be added are written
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

    /** Play and what shows the pictures: off until the pictures are there. */
    private fun allowPlaying(allowed: Boolean) {
        playButton.isEnabled = allowed
        findViewById<View>(R.id.again).isEnabled = allowed
        settingsScreen?.allowPictures(allowed)
    }

    /** Redraws the pictures when the size or the less motion setting changed, or the drawing was dropped. */
    private fun rebuildArt(width: Int, height: Int) {
        val animations = !lessMotionNow()
        // The pictures stay right when the surface comes back at the same size, as after leaving the app
        val wanted = Triple(width, height, animations)
        if (wanted == drawnFor) return
        drawnFor = wanted
        val labels = listOf(
            R.string.missed, R.string.too_early, R.string.too_late, R.string.wrong_column, R.string.stopped,
            R.string.let_go,
        ).map { getString(it) }
        val next = GameArt(this, width, height, animations, labels, serif, bold)
        val title = topTitle()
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

    /** Redraws the pictures when less motion changed or the drawing was dropped. */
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
        barTitle = drawnTitle
        if (topTitle() != drawnTitle) drawTopBars()
        showLine()
        placeAgain()  // the end screen may be open when the size changes
        allowPlaying(true)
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
            val index = event.actionIndex
            when (action) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN ->
                    if (screen == Screen.Playing && event.getY(index) >= (art?.hudHeight ?: 0f)) {
                        val column = (event.getX(index) * 4 / view.width).toInt().coerceIn(0, 3)
                        ended(Native.tap(column, event.getPointerId(index), timeOf(event)))
                    }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> lift(event, index)
                // Android took the touches away: as if every finger lifted
                MotionEvent.ACTION_CANCEL -> for (finger in 0 until event.pointerCount) lift(event, finger)
            }
            true
        }
    }

    private fun lift(event: MotionEvent, index: Int) {
        if (screen == Screen.Playing) ended(Native.lift(event.getPointerId(index), timeOf(event)))
    }

    private fun timeOf(event: MotionEvent) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        event.eventTimeNanos
    } else {
        event.eventTime * 1_000_000
    }

    /** Play and "Play again": round 1. */
    private fun play() {
        round = 1
        openingsBefore = progress.openings
        startRound()
    }

    /** Starts the song at the speed of this round; false when the sound cannot be had or nothing can be drawn. */
    private fun startRound(): Boolean {
        if (art == null || !takeSound()) return false
        val speed = RoundSpeed.of(settings.speedOf(song.id).percent, round, settings.speedUp, Native.top())
        if (topTitle() != barTitle) drawTopBars()
        val bluetooth = settings.automatic(outputBluetooth)
        // With the pictures there, only a drawing that could not be built again refuses
        if (!Native.play(speed.start, speed.end, timingNow(), bluetooth)) {
            giveSoundBack()
            return say(R.string.no_drawing)
        }
        roundSpeed = speed
        ending = null
        field.removeCallbacks(showEndLater)
        show(Screen.Playing)
        return true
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

    private fun say(text: Int): Boolean = say(getString(text))

    private fun say(text: CharSequence): Boolean {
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
        if (screen == Screen.Songs && !rowOpen && !searching) {
            super.onBackPressed()
        } else {
            back()
        }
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

    /**
     * Called on the draw thread when the drawing was dropped, with its pictures. A song stops, as when the sound
     * output changes, and the pictures are drawn again; until they are there, Play is off as at the start.
     */
    fun onDrawingLost() {
        runOnUiThread {
            stopSong()
            art = null
            drawnFor = null
            allowPlaying(false)
            artMayHaveChanged()
        }
    }

    /** Handles what [Native.tap], [Native.lift] and [Native.stop] return. */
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
        val speed = settings.speedOf(song.id).percent
        keepPlay(reason, hits, total, speed)
        val bestRound = bestRound(bestRoundOf(song.id), round, speed)
        if (round > 1) {
            val kept = results.edit().putInt("round_${song.id}", bestRound.round)
            bestRound.speed?.let { kept.putInt("round_speed_${song.id}", it) }
            kept.apply()
        }
        ending = Ending(reason, result, starsInRound(round, hits, total), round, bestRound)
        Log.i("MusiKeys", Native.stats())
        settings.bufferBursts = Native.bursts()  // here too: the app can be ended before `onPause`

        // After a mistake all stands still for a second; a whole song goes on at once
        if (reason == Reason.Finished) {
            showGreat()
        } else {
            field.postDelayed(showEndLater, 1000)
        }
    }

    private fun title(reason: Reason) = when (reason) {
        Reason.Missed -> R.string.end_missed
        Reason.TooEarly -> R.string.end_too_early
        Reason.TooLate -> R.string.end_too_late
        Reason.WrongColumn -> R.string.wrong_column
        Reason.LetGo -> R.string.let_go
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
        // From round 2 on the round stands under the percentage, with the best one in place of the best percentage
        val later = shown.round > 1
        findViewById<TextView>(R.id.round).apply {
            text = getString(R.string.round_title, shown.round)
            visibility = visibleIf(later)
        }
        findViewById<TextView>(R.id.best).apply {
            text = when {
                later -> shown.bestRound.speed
                    ?.let { getString(R.string.best_round_at, shown.bestRound.round, speedWord(it)) }
                    ?: getString(R.string.best_round, shown.bestRound.round)
                shown.outcome.isNewBest -> getString(R.string.new_best)
                else -> getString(R.string.best, shown.outcome.best)
            }
            contentDescription = if (later) spokenRound(shown.bestRound) else null
            setTextColor(getColor(if (later) R.color.quiet else R.color.ink))
        }
        findViewById<TextView>(R.id.tune).text = song.title
        findViewById<ChoicesView>(R.id.end_speed_choices).mark(settings.speedOf(song.id).ordinal)
        findViewById<View>(R.id.speed_only).visibility = View.INVISIBLE
        showAfter(shown.reason, progress.after(openingsBefore), later)
        // TalkBack reads this when the screen appears, so it says why the song stopped before anything else
        end.accessibilityPaneTitle = getString(title(shown.reason))
        end.scrollTo(0, 0)
        placeAgain()
        show(Screen.End)
        if (!lessMotionNow()) {
            findViewById<StarsView>(R.id.stars).pop()
            findViewById<GrandPianoView>(R.id.grand).fillUp()
        }
    }

    /** The title and line at the end: why the song stopped, or the song the stars can now open. */
    private fun showAfter(reason: Reason, after: After, threeStars: Boolean) {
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
                if (reason == Reason.Finished || threeStars) R.string.line_finished else R.string.line_stopped,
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
        const val STATE_FILE_ACTION = "file_action"
        const val SAVE_FILE_REQUEST = 4101
        const val OPEN_FILE_REQUEST = 4102

        /** How long the great-job screen ignores presses: the last taps of the song must not press it. */
        const val GREAT_WAIT_MS = 500L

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
