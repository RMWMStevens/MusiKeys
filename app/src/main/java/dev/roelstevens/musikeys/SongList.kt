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
 * a screen full of them. A non-null [header] stands in the layout and moves into the list here, so look its views
 * up first. A fixed header stays outside and passes null.
 * Headings are set in [headingFace] ("Locked") and [levelFace] (Easy, Medium, Hard).
 * [dress] sets up a new row, and [bind] fills it for a song, also a row that held another song before. A row
 * shows the rectangles of its level, unless the list is in groups: then the headings do.
 */
class SongList(
    private val list: ListView,
    header: View?,
    private val dress: (View) -> Unit,
    private val bind: (View, Song) -> Unit,
    private val headingFace: (TextView) -> Unit,
    private val levelFace: (TextView) -> Unit,
) : BaseAdapter() {
    private val inflater = LayoutInflater.from(list.context)
    private var entries = listOf<Entry>()
    private var grouped = false

    init {
        if (header != null) {
            (header.parent as ViewGroup).removeView(header)
            // The layout's own kind: a list that has not shown the header yet, scrolled far down, crashes on it
            header.layoutParams = AbsListView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            list.addHeaderView(header, null, false)
        }
        list.itemsCanFocus = true  // a keyboard or switch user reaches each row
        list.adapter = this
    }

    fun show(entries: List<Entry>) {
        this.entries = entries
        grouped = entries.any { it is Entry.Group }
        notifyDataSetChanged()
    }

    /** Brings [song] into view: the top of the screen for one of the first songs. */
    fun scrollTo(song: Song) {
        val at = entries.indexOf(Entry.Row(song))
        if (at < FIRST_IN_VIEW) list.setSelection(0)
        // A share of the screen: a list that was never shown has no height yet
        else list.setSelectionFromTop(at + list.headerViewsCount, list.resources.displayMetrics.heightPixels / 4)
    }

    /** The rows made now, each with its song. */
    fun rows(): List<Pair<View, Song>> = (0 until list.childCount).mapNotNull { index ->
        val row = (list.getChildAt(index) as? ViewGroup)?.getChildAt(0)
        (row?.tag as? Song)?.let { row to it }
    }

    override fun getCount() = entries.size
    override fun getItem(position: Int) = entries[position]
    override fun getItemId(position: Int) = position.toLong()
    override fun getViewTypeCount() = 3
    override fun getItemViewType(position: Int) = when (entries[position]) {
        is Entry.Row -> 0
        Entry.Locked -> 1
        is Entry.Group -> 2
    }

    // No lines around the headings
    override fun areAllItemsEnabled() = false
    override fun isEnabled(position: Int) = entries[position] is Entry.Row

    override fun getView(position: Int, old: View?, parent: ViewGroup): View = when (val entry = entries[position]) {
        is Entry.Row -> row(entry.song, old as ViewGroup?, parent)
        Entry.Locked -> old ?: (inflater.inflate(R.layout.heading, parent, false) as TextView).also {
            headingFace(it)
            notDisabled(it)
        }
        is Entry.Group -> group(entry.level, old, parent)
    }

    private fun row(song: Song, old: ViewGroup?, parent: ViewGroup): View {
        val item = old
            ?: (inflater.inflate(R.layout.list_row, parent, false) as ViewGroup).also { dress(it.getChildAt(0)) }
        val row = item.getChildAt(0)
        row.tag = song
        row.findViewById<TextView>(R.id.row_title).text = song.title
        row.findViewById<TextView>(R.id.row_composer).text = song.composer
        row.findViewById<LevelView>(R.id.row_level).apply {
            level = song.level
            visibility = visibleIf(!grouped)
        }
        bind(row, song)
        return item
    }

    private fun group(level: Level, old: View?, parent: ViewGroup): View {
        val heading = old
            ?: inflater.inflate(R.layout.level_heading, parent, false).also {
                levelFace(it.findViewById(R.id.level_word))
                notDisabled(it)
            }
        val word = heading.resources.getString(level.word)
        heading.findViewById<LevelView>(R.id.level_marks).level = level
        heading.findViewById<TextView>(R.id.level_word).text = word
        heading.contentDescription = word
        return heading
    }

    /** Else TalkBack says "disabled" of a heading. */
    private fun notDisabled(heading: View) {
        heading.accessibilityDelegate = View.AccessibilityDelegate()
    }

    private companion object {
        const val FIRST_IN_VIEW = 4
    }
}

/** What TalkBack says after the title of [song]: its level while [row] shows it, and the composer. */
fun spokenBy(row: View, song: Song): String {
    val marks = row.findViewById<View>(R.id.row_level)
    if (marks.visibility != View.VISIBLE) return song.composer
    return "${row.resources.getString(song.level.word)}, ${song.composer}"
}
