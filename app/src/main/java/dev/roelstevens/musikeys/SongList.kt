package dev.roelstevens.musikeys

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.TextView

/**
 * The songs of one screen in [list], which makes only the rows in view: hundreds of songs then cost no more than
 * a screen full of them. [header] is what stands above the songs: it stands in the layout and moves into the
 * list here. So look its views up first, and after this in [header] itself.
 * A null among the songs is the "To earn" heading, set in [headingFace].
 * [dress] sets up a new row, and [bind] fills it for a song, also a row that held another song before.
 */
class SongList(
    private val list: ListView,
    header: View,
    private val dress: (View) -> Unit,
    private val bind: (View, Song) -> Unit,
    private val headingFace: (TextView) -> Unit = {},
) : BaseAdapter() {
    private val inflater = LayoutInflater.from(list.context)
    private var songs = listOf<Song?>()

    init {
        (header.parent as ViewGroup).removeView(header)
        // The layout's own kind: a list that has not shown the header yet, scrolled far down, crashes on it
        header.layoutParams = AbsListView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        list.addHeaderView(header, null, false)
        list.itemsCanFocus = true  // a keyboard or switch user reaches each row
        list.adapter = this
    }

    fun show(entries: List<Song?>) {
        songs = entries
        notifyDataSetChanged()
    }

    /** Brings [song] into view: the top of the screen for one of the first songs. */
    fun scrollTo(song: Song) {
        val at = songs.indexOf(song)
        if (at < FIRST_IN_VIEW) list.setSelection(0)
        // A share of the screen: a list that was never shown has no height yet
        else list.setSelectionFromTop(at + list.headerViewsCount, list.resources.displayMetrics.heightPixels / 4)
    }

    /** The rows made now, each with its song. */
    fun rows(): List<Pair<View, Song>> = (0 until list.childCount).mapNotNull { index ->
        val row = (list.getChildAt(index) as? ViewGroup)?.getChildAt(0)
        (row?.tag as? Song)?.let { row to it }
    }

    override fun getCount() = songs.size
    override fun getItem(position: Int) = songs[position]
    override fun getItemId(position: Int) = position.toLong()
    override fun getViewTypeCount() = 2
    override fun getItemViewType(position: Int) = if (songs[position] == null) 1 else 0

    // No lines around the heading
    override fun areAllItemsEnabled() = false
    override fun isEnabled(position: Int) = songs[position] != null

    override fun getView(position: Int, old: View?, parent: ViewGroup): View {
        val song = songs[position]
        if (song == null) {
            if (old != null) return old
            val heading = inflater.inflate(R.layout.heading, parent, false) as TextView
            headingFace(heading)
            heading.accessibilityDelegate = View.AccessibilityDelegate()  // else TalkBack says "disabled"
            return heading
        }
        val item = old as ViewGroup?
            ?: (inflater.inflate(R.layout.list_row, parent, false) as ViewGroup).also { dress(it.getChildAt(0)) }
        val row = item.getChildAt(0)
        row.tag = song
        row.findViewById<TextView>(R.id.row_title).text = song.title
        row.findViewById<TextView>(R.id.row_composer).text = song.composer
        bind(row, song)
        return item
    }

    private companion object {
        const val FIRST_IN_VIEW = 4
    }
}
