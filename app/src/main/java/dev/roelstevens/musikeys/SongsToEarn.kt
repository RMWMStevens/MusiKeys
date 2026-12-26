package dev.roelstevens.musikeys

import android.app.Activity
import android.graphics.Typeface
import android.text.SpannableString
import android.text.style.ImageSpan
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView

/**
 * The screen with the songs to earn: pick one, listen to all of it, and open it when the stars allow.
 * [takeSound] makes the sound ready and says so when it cannot be had; [onOpen] shows the song just opened.
 */
class SongsToEarn(
    private val activity: Activity,
    private val progress: Progress,
    private val dressRow: (View) -> Unit,
    private val takeSound: () -> Boolean,
    private val giveSoundBack: () -> Unit,
    private val onOpen: (Song) -> Unit,
    private val speedPercent: () -> Int,
) {
    private val screen: View = activity.findViewById(R.id.earn)
    private val title: TextView = activity.findViewById(R.id.earn_title)
    private val need: TextView = activity.findViewById(R.id.need)
    private val listenButton: Button = activity.findViewById(R.id.listen)
    private val openButton: Button = activity.findViewById(R.id.open_song)

    /** What scrolls along above the songs. */
    val header: View = activity.findViewById(R.id.earn_header)

    // Made when the screen is first shown: by then every view above the songs has been looked up
    private val list by lazy { SongList(activity.findViewById(R.id.pick_list), header, ::dress, ::bind) }

    private lateinit var picked: Song
    private var listening = false

    // The song ends by itself, or the sound device goes away: C++ knows, so it is asked
    private val watch = object : Runnable {
        override fun run() {
            if (!Native.listening()) stopListening() else listenButton.postDelayed(this, 200)
        }
    }

    /** Call once the songs and the piano are loaded. */
    fun allowListening() {
        listenButton.isEnabled = true
    }

    init {
        listenButton.setOnClickListener { if (listening) stopListening() else listen() }
        openButton.setOnClickListener {
            stopListening()
            if (progress.open(picked)) onOpen(picked)
        }
        listenButton.isEnabled = false
        showListen()
    }

    fun setFaces(serif: Typeface, plain: Typeface, bold: Typeface) {
        title.typeface = serif
        need.typeface = plain
        listenButton.typeface = bold
        openButton.typeface = bold
    }

    private fun dress(row: View) {
        dressRow(row)
        row.setBackgroundResource(R.drawable.row_pick)
        // A little lower than in the song list, so more of them show above the buttons
        row.minimumHeight = (62 * activity.resources.displayMetrics.density).toInt()
        row.findViewById<View>(R.id.row_stars).visibility = View.GONE
        row.findViewById<View>(R.id.row_check).visibility = View.VISIBLE
        row.findViewById<TextView>(R.id.row_title).setTextColor(activity.getColorStateList(R.color.pick_title))
        row.findViewById<TextView>(R.id.row_composer).setTextColor(activity.getColorStateList(R.color.pick_composer))
    }

    private fun bind(row: View, song: Song) {
        row.contentDescription = activity.getString(R.string.pick_row, song.title, song.composer)
        row.setOnClickListener { if (song != picked) pick(song) }
        mark(row, song)
    }

    /** Shows whether [row] holds the picked song. Activated, not selected: a list takes "selected" away. */
    private fun mark(row: View, song: Song) {
        row.isActivated = song == picked
        row.stateDescription = if (song == picked) activity.getString(R.string.picked) else null
    }

    /** Fills the screen with [song] picked. */
    fun show(song: Song) {
        list.show(progress.locked)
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
        for ((row, entry) in list.rows()) mark(row, entry)
    }

    private fun listen() {
        if (!takeSound()) return
        if (!Native.listen(Song.files.indexOf(picked.id), speedPercent())) return giveSoundBack()
        listening = true
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        showListen()
        listenButton.postDelayed(watch, 200)
    }

    fun stopListening() {
        if (!listening) return
        listening = false
        listenButton.removeCallbacks(watch)
        Native.stopListening()
        giveSoundBack()
        activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        showListen()
    }

    /** The button with its sign before the word, both in the middle. */
    private fun showListen() {
        val word = activity.getString(if (listening) R.string.stop_listening else R.string.listen)
        val sign = activity.getDrawable(if (listening) R.drawable.icon_stop else R.drawable.icon_play)!!
        val size = (listenButton.textSize * 1.1f).toInt()
        sign.setBounds(0, 0, size, size)
        listenButton.text = SpannableString("i  $word").apply {
            setSpan(ImageSpan(sign, ImageSpan.ALIGN_CENTER), 0, 1, 0)
        }
        listenButton.contentDescription = word
    }
}
