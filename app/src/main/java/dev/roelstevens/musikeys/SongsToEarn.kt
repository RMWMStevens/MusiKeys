package dev.roelstevens.musikeys

import android.app.Activity
import android.graphics.Typeface
import android.media.AudioManager
import android.text.SpannableString
import android.text.style.ImageSpan
import android.view.View
import android.view.ViewGroup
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
    private val addRow: (ViewGroup, Song) -> View,
    private val takeSound: () -> Boolean,
    private val giveSoundBack: () -> Unit,
    private val onOpen: (Song) -> Unit,
) {
    private val screen: View = activity.findViewById(R.id.earn)
    private val title: TextView = activity.findViewById(R.id.earn_title)
    private val need: TextView = activity.findViewById(R.id.need)
    private val listenButton: Button = activity.findViewById(R.id.listen)
    private val openButton: Button = activity.findViewById(R.id.open_song)

    // Made when the screen is first shown, so the app does not start slower for them
    private val rows by lazy {
        val list = activity.findViewById<ViewGroup>(R.id.pick_list)
        Song.all.filter { it.toEarn }.map { song -> song to addRow(list, song).also { dress(it, song) } }
    }

    private lateinit var picked: Song
    private var listening = false

    // The song ends by itself, or the sound device goes away: C++ knows, so it is asked
    private val watch = object : Runnable {
        override fun run() {
            if (!Native.listening()) stopListening() else listenButton.postDelayed(this, 200)
        }
    }

    /** Set once the songs and the piano are loaded. */
    var ready = false
        set(value) {
            field = value
            listenButton.isEnabled = value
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

    private fun dress(row: View, song: Song) {
        row.setBackgroundResource(R.drawable.row_pick)
        // A little lower than in the song list, so all of them fit above the buttons
        row.minimumHeight = (62 * activity.resources.displayMetrics.density).toInt()
        row.findViewById<View>(R.id.row_stars).visibility = View.GONE
        row.findViewById<View>(R.id.row_check).visibility = View.VISIBLE
        row.findViewById<TextView>(R.id.row_title).setTextColor(activity.getColorStateList(R.color.pick_title))
        row.findViewById<TextView>(R.id.row_composer).setTextColor(activity.getColorStateList(R.color.pick_composer))
        row.contentDescription = activity.getString(R.string.pick_row, song.title, song.composer)
        row.setOnClickListener { if (song != picked) pick(song) }
    }

    /** Fills the screen with [song] picked. */
    fun show(song: Song) {
        for ((entry, row) in rows) row.visibility = if (progress.isOpen(entry)) View.GONE else View.VISIBLE
        val opening = progress.openings > 0
        title.setText(if (opening) R.string.open_one_song else R.string.songs_to_earn)
        screen.accessibilityPaneTitle = title.text
        need.visibility = if (opening) View.GONE else View.VISIBLE
        need.text = activity.resources.getQuantityString(R.plurals.more_stars, progress.needed, progress.needed)
        openButton.visibility = if (opening) View.VISIBLE else View.GONE
        pick(song)
    }

    private fun pick(song: Song) {
        stopListening()
        picked = song
        for ((entry, row) in rows) row.isSelected = entry == song
    }

    private fun listen() {
        if (!ready || !takeSound()) return
        if (!Native.listen(Song.files.indexOf(picked.id))) return giveSoundBack()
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
