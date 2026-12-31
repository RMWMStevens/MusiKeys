package dev.roelstevens.musikeys

import android.app.Activity
import android.graphics.Typeface
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView

/**
 * The picked locked song, its play/stop rows and the Unlock panel. MainActivity decides when the panel may show.
 * [takeSound] makes the sound ready and says so when it cannot be had; [onOpen] shows the song just unlocked.
 */
class SongsToEarn(
    private val activity: Activity,
    private val progress: Progress,
    private val takeSound: () -> Boolean,
    private val giveSoundBack: () -> Unit,
    private val onOpen: (Song) -> Unit,
    private val speedPercent: () -> Int,
    private val panelAllowed: () -> Boolean,
    private val onChange: () -> Unit,
    private val onPanelChange: () -> Unit,
    private val lessMotion: () -> Boolean,
) {
    private val screen: View = activity.findViewById(R.id.songs)
    val title: TextView = activity.findViewById(R.id.earn_title)
    val header: View = activity.findViewById(R.id.earn_header)
    val bottom: View = activity.findViewById(R.id.earn_bottom)
    private val need: TextView = activity.findViewById(R.id.need)
    private val openButton: Button = activity.findViewById(R.id.open_song)

    var picked: Song? = null
        private set
    private var ready = false
    private var waiting = false  // to play, until the songs are loaded
    private var listening = false

    val playing get() = listening || waiting
    val panelVisible get() = bottom.visibility == View.VISIBLE

    // The song ends by itself, or the sound device goes away: C++ knows, so it is asked
    private val watch = object : Runnable {
        override fun run() {
            if (!Native.listening()) stopListening() else screen.postDelayed(this, 200)
        }
    }

    init {
        openButton.setOnClickListener {
            val song = picked ?: return@setOnClickListener
            stopListening()
            if (progress.open(song)) onOpen(song)
        }
    }

    fun setFaces(serif: Typeface, plain: Typeface, bold: Typeface) {
        title.typeface = serif
        need.typeface = plain
        openButton.typeface = bold
    }

    /** Call once the songs and the piano are loaded: a song tapped before that plays now. */
    fun allowListening() {
        ready = true
        if (waiting) listen()
    }

    /** Styles a locked row. The same binding is used in the open row and in search results. */
    fun bindRow(row: View, song: Song, beforeToggle: () -> Unit) {
        row.setBackgroundResource(R.drawable.row_pick)
        row.minimumHeight = (68 * activity.resources.displayMetrics.density).toInt()
        row.findViewById<View>(R.id.row_result).visibility = View.GONE
        row.findViewById<View>(R.id.row_lock).visibility = View.GONE
        row.findViewById<View>(R.id.row_sign).visibility = View.VISIBLE
        row.findViewById<TextView>(R.id.row_title).setTextColor(activity.getColorStateList(R.color.pick_title))
        row.findViewById<TextView>(R.id.row_composer).setTextColor(activity.getColorStateList(R.color.pick_composer))
        row.contentDescription = activity.getString(R.string.pick_row, song.title, spokenBy(row, song))
        row.setOnClickListener {
            beforeToggle()
            toggle(song)
        }
        mark(row, song)
    }

    /** Shows whether [row] holds the picked song, and whether that one plays. */
    fun mark(row: View, song: Song) {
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

    /** A second tap on the playing song stops it but keeps it picked. */
    fun toggle(song: Song) {
        if (song == picked && playing) {
            stopListening()
        } else {
            pick(song)
            listen()
        }
    }

    fun pickAndListen(song: Song) {
        pick(song)
        listen()
    }

    private fun pick(song: Song) {
        stopListening()
        picked = song
        refreshPanel()
        onChange()
    }

    /** Plays the picked song, now or once the songs are loaded. */
    fun listen() {
        val song = picked ?: return
        waiting = !ready
        if (ready && takeSound()) {
            if (Native.listen(Song.files.indexOf(song.id), speedPercent())) {
                listening = true
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                screen.postDelayed(watch, 200)
            } else {
                giveSoundBack()
            }
        }
        onChange()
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
        onChange()
    }

    /** Forgets the pick and hides the panel. */
    fun clear(animate: Boolean = true) {
        stopListening()
        picked = null
        refreshPanel(animate)
        onChange()
    }

    /** Shows Unlock or the stars still needed, only while MainActivity allows the panel. */
    fun refreshPanel(animate: Boolean = true) {
        val show = picked != null && panelAllowed()
        val wasVisible = panelVisible
        bottom.animate().cancel()
        if (show) {
            val opening = progress.openings > 0
            openButton.visibility = visibleIf(opening)
            need.visibility = visibleIf(!opening)
            need.text = activity.resources.getQuantityString(R.plurals.more_stars, progress.needed, progress.needed)
            if (!wasVisible) {
                bottom.visibility = View.VISIBLE
                bottom.translationY = bottom.height.toFloat()
                bottom.post {
                    if (picked == null || !panelAllowed()) return@post
                    val height = bottom.height
                    if (animate && !lessMotion() && height > 0) {
                        bottom.translationY = height.toFloat()
                        bottom.animate().translationY(0f).setDuration(150)
                            .withEndAction { onPanelChange() }.start()
                    } else {
                        bottom.translationY = 0f
                        onPanelChange()
                    }
                }
            } else {
                bottom.translationY = 0f
            }
        } else if (wasVisible) {
            if (animate && !lessMotion() && bottom.height > 0) {
                bottom.animate().translationY(bottom.height.toFloat()).setDuration(150).withEndAction {
                    if (picked == null || !panelAllowed()) {
                        bottom.visibility = View.GONE
                        bottom.translationY = 0f
                        onPanelChange()
                    }
                }.start()
            } else {
                bottom.visibility = View.GONE
                bottom.translationY = 0f
            }
        } else {
            bottom.visibility = View.GONE
            bottom.translationY = 0f
        }
        onPanelChange()
    }
}
