package dev.roelstevens.musikeys

import android.app.Activity
import android.graphics.Typeface
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView

/**
 * The screen with the locked songs: a tap picks one and plays all of it, and it is unlocked when the stars allow.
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
    private val entries: () -> List<Entry>,  // the locked songs in the order asked for
) {
    private lateinit var headingFace: Typeface
    private val screen: View = activity.findViewById(R.id.earn)
    private val title: TextView = activity.findViewById(R.id.earn_title)
    private val need: TextView = activity.findViewById(R.id.need)
    private val openButton: Button = activity.findViewById(R.id.open_song)

    /** What scrolls along above the songs. */
    val header: View = activity.findViewById(R.id.earn_header)

    // Made when the screen is first shown: by then every view above the songs has been looked up
    private val list by lazy {
        // No "Locked" heading here, so no face for it
        SongList(activity.findViewById(R.id.pick_list), header, ::dress, ::bind, {}) { it.typeface = headingFace }
    }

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

    init {
        openButton.setOnClickListener {
            stopListening()
            if (progress.open(picked)) onOpen(picked)
        }
    }

    fun setFaces(serif: Typeface, plain: Typeface, bold: Typeface) {
        title.typeface = serif
        need.typeface = plain
        openButton.typeface = bold
        headingFace = bold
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
        val chosen = song == picked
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

    /** Fills the screen with [song] picked. */
    fun show(song: Song) {
        list.show(entries())
        val opening = progress.openings > 0
        title.setText(if (opening) R.string.open_one_song else R.string.songs_to_earn)
        screen.accessibilityPaneTitle = title.text
        need.visibility = if (opening) View.GONE else View.VISIBLE
        need.text = activity.resources.getQuantityString(R.plurals.more_stars, progress.needed, progress.needed)
        openButton.visibility = if (opening) View.VISIBLE else View.GONE
        pick(song)
        list.scrollTo(song)  // the picked song can stand far down
    }

    private fun pick(song: Song) {
        stopListening()
        picked = song
        markRows()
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
    }

    fun stopListening() {
        if (!playing) return
        waiting = false
        if (listening) {
            listening = false
            screen.removeCallbacks(watch)
            Native.stopListening()
            giveSoundBack()
            activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        markRows()
    }
}
