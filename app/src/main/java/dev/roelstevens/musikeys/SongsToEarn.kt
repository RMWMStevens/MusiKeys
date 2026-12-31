package dev.roelstevens.musikeys

import android.app.Activity
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView

/**
 * The screen with the locked songs: a tap picks one and plays all of it. Unlock opens the picked one, when the
 * stars allow.
 * [takeSound] makes the sound ready and says so when it cannot be had; [onOpen] shows the song just unlocked.
 */
class SongsToEarn(
    private val activity: Activity,
    private val progress: Progress,
    private val dressRow: (View) -> Unit,
    private val takeSound: () -> Boolean,
    private val giveSoundBack: () -> Unit,
    private val onOpen: (Song) -> Unit,
    private val speedPercent: () -> Int,
    private val entries: (String) -> List<Entry>,  // the locked songs matching the query, in the order asked for
) {
    private lateinit var headingFace: Typeface
    private val screen: View = activity.findViewById(R.id.earn)
    private val title: TextView = activity.findViewById(R.id.earn_title)
    private val need: TextView = activity.findViewById(R.id.need)
    private val openButton: Button = activity.findViewById(R.id.open_song)
    private val bottom: View = activity.findViewById(R.id.earn_bottom)

    /** What scrolls along above the songs. */
    val header: View = activity.findViewById(R.id.earn_header)

    private val songListView: ListView = activity.findViewById(R.id.pick_list)
    private val listBottom = songListView.paddingBottom
    private var imeBottom = 0
    private var resultSongs = listOf<Song>()

    // Made when the screen is first shown: by then every view above the songs has been looked up
    private val list by lazy {
        // No "Locked" heading here, so no face for it
        SongList(songListView, header, ::dress, ::bind, {}) { it.typeface = headingFace }
    }

    private lateinit var plainFace: Typeface
    private lateinit var search: SearchBar
    private val searching get() = ::search.isInitialized && search.isOpen
    private val keyboardVisible get() = ::search.isInitialized && search.keyboardVisible

    private lateinit var picked: Song
    private var ready = false
    private var waiting = false  // to play, until the songs are loaded
    private var listening = false

    private val playing get() = listening || waiting

    // The song ends by itself, or the sound device goes away: C++ knows, so it is asked
    private val watch = object : Runnable {
        override fun run() {
            if (!Native.listening()) stopListening() else screen.postDelayed(this, 200)
        }
    }

    /** Call once the songs and the piano are loaded: a song tapped before that plays now. */
    fun allowListening() {
        ready = true
        if (waiting) listen()
    }

    /** Inflates the search field when this screen is first shown, not at the app's cold start. */
    private fun ensureSearch() {
        if (::search.isInitialized) return
        val searchHeader = activity.findViewById<ViewStub>(R.id.earn_search_stub).inflate()
        search = SearchBar(
            activity = activity,
            header = searchHeader,
            back = searchHeader.findViewById(R.id.search_back),
            input = searchHeader.findViewById(R.id.search_input),
            clear = searchHeader.findViewById(R.id.search_clear),
            count = searchHeader.findViewById(R.id.search_count),
            onQuery = { refresh() },
            onOpenChange = { setSearchOpen(it) },
            onKeyboardChange = {
                updateListInsets()
                updateUnlock()
            },
        )
        search.setFaces(plainFace)
    }

    init {
        openButton.setOnClickListener {
            if (!::picked.isInitialized) return@setOnClickListener
            stopListening()
            if (::search.isInitialized) search.close()
            if (progress.open(picked)) onOpen(picked)
        }
        activity.findViewById<View>(R.id.earn_open_search).setOnClickListener {
            ensureSearch()
            search.open()
        }
    }

    fun setFaces(serif: Typeface, plain: Typeface, bold: Typeface) {
        title.typeface = serif
        need.typeface = plain
        openButton.typeface = bold
        headingFace = bold
        plainFace = plain
        if (::search.isInitialized) search.setFaces(plain)
    }

    fun hideSearchKeyboard() {
        if (::search.isInitialized) search.hideKeyboard()
    }

    fun searchBack() = if (::search.isInitialized) search.back() else false

    fun setKeyboardVisible(visible: Boolean, bottom: Int) {
        imeBottom = if (visible) bottom else 0
        if (::search.isInitialized) search.setKeyboardVisible(visible)
        updateListInsets()
        updateUnlock()
    }

    private fun setSearchOpen(open: Boolean) {
        header.visibility = visibleIf(!open)
        // ListView treats a header height of 0 as wrap_content; 1 px keeps the hidden header out of scroll corrections
        header.layoutParams.height = if (open) 1 else ViewGroup.LayoutParams.WRAP_CONTENT
        header.requestLayout()
        songListView.clipToPadding = open
        songListView.requestLayout()
        updateListInsets()
        refresh()
        if (!open && ::picked.isInitialized) {
            list.scrollTo(picked)
        }
    }

    private fun updateListInsets() {
        val top = if (searching) search.contentHeight else 0
        val bottom = listBottom + if (keyboardVisible) imeBottom else 0
        songListView.setPadding(songListView.paddingLeft, top, songListView.paddingRight, bottom)
    }

    private fun refresh() {
        val shown = entries(search.query)
        list.show(shown)
        resultSongs = shown.mapNotNull { (it as? Entry.Row)?.song }
        search.setResultCount(resultSongs.size)
        updateListInsets()
        if (::picked.isInitialized && picked !in resultSongs && playing) stopListening()
        markRows()
        updateUnlock()
        search.keepFocus()
        if (search.isOpen) scrollToSearchTop()
    }

    /** Puts the first result below the fixed field; the list adds its top padding to a y of zero itself. */
    private fun scrollToSearchTop() {
        songListView.post {
            if (searching) songListView.setSelectionFromTop(songListView.headerViewsCount, 0)
        }
    }

    private fun updateUnlock() {
        bottom.visibility = visibleIf(!keyboardVisible)
        if (!::picked.isInitialized) {
            openButton.visibility = View.GONE
            return
        }
        openButton.visibility = visibleIf(
            progress.openings > 0 && !keyboardVisible && picked in resultSongs,
        )
    }

    private fun dress(row: View) {
        dressRow(row)
        row.setBackgroundResource(R.drawable.row_pick)
        // A little lower than in the song list, so more of them show above the button
        row.minimumHeight = (62 * activity.resources.displayMetrics.density).toInt()
        row.findViewById<View>(R.id.row_result).visibility = View.GONE
        row.findViewById<View>(R.id.row_sign).visibility = View.VISIBLE
        row.findViewById<TextView>(R.id.row_title).setTextColor(activity.getColorStateList(R.color.pick_title))
        row.findViewById<TextView>(R.id.row_composer).setTextColor(activity.getColorStateList(R.color.pick_composer))
    }

    private fun bind(row: View, song: Song) {
        row.contentDescription = activity.getString(R.string.pick_row, song.title, spokenBy(row, song))
        row.setOnClickListener {
            search.hideKeyboard()
            if (song == picked && listening) {
                stopListening()
            } else {
                pick(song)
                listen()
            }
        }
        mark(row, song)
    }

    /**
     * Shows whether [row] holds the picked song, and whether that one plays. Activated, not selected: a list takes
     * "selected" away.
     */
    private fun mark(row: View, song: Song) {
        val chosen = ::picked.isInitialized && song == picked
        row.isActivated = chosen
        // Not while it only waits for the songs to load: it plays nothing yet, and never when that fails
        row.findViewById<ImageView>(R.id.row_sign)
            .setImageResource(if (chosen && listening) R.drawable.icon_stop else R.drawable.icon_play)
        row.stateDescription = when {
            !chosen -> null
            listening -> activity.getString(R.string.picked_playing)
            else -> activity.getString(R.string.picked)
        }
    }

    private fun markRows() {
        for ((row, song) in list.rows()) mark(row, song)
    }

    /** Fills the screen with [song] picked. A new show closes any earlier search. */
    fun show(song: Song) {
        ensureSearch()
        search.close()
        refresh()
        val opening = progress.openings > 0
        title.setText(if (opening) R.string.open_one_song else R.string.songs_to_earn)
        screen.accessibilityPaneTitle = title.text
        need.visibility = visibleIf(!opening)
        need.text = activity.resources.getQuantityString(R.plurals.more_stars, progress.needed, progress.needed)
        pick(song)
        list.scrollTo(song)  // the picked song can stand far down
        updateUnlock()
    }

    private fun pick(song: Song) {
        stopListening()
        picked = song
        markRows()
        updateUnlock()
    }

    /** Plays the picked song, now or once the songs are loaded. */
    fun listen() {
        waiting = !ready
        if (ready && takeSound()) {
            if (Native.listen(Song.files.indexOf(picked.id), speedPercent())) {
                listening = true
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                screen.postDelayed(watch, 200)
            } else {
                giveSoundBack()
            }
        }
        markRows()
        updateUnlock()
    }

    fun stopListening() {
        if (!playing) {
            updateUnlock()
            return
        }
        waiting = false
        if (listening) {
            listening = false
            screen.removeCallbacks(watch)
            Native.stopListening()
            giveSoundBack()
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        markRows()
        updateUnlock()
    }
}
