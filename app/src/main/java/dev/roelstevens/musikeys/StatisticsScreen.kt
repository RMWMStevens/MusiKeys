package dev.roelstevens.musikeys

import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView

/**
 * The Statistics screen in [root]. [refresh] fills what follows from the kept results, at once; [show] fills
 * what follows from the plays, once they are read. [open] opens a song, as a tap in the song list does.
 */
class StatisticsScreen(
    private val root: View,
    private val progress: Progress,
    private val bestRound: (id: String) -> BestRound,
    private val percent: (id: String) -> Int,
    private val roundText: (BestRound) -> String,
    private val spokenRound: (BestRound) -> String,
    private val asButton: View.AccessibilityDelegate,
    private val serif: Typeface,
    private val plain: Typeface,
    private val bold: Typeface,
    private val open: (Song) -> Unit,
) {
    private val context = root.context
    private val resources = context.resources

    init {
        val faces = mapOf(
            serif to listOf(
                R.id.statistics_title, R.id.best_heading, R.id.totals_heading, R.id.played_heading,
                R.id.hardest_heading, R.id.far_heading,
            ),
            plain to listOf(
                R.id.best_none, R.id.played_about_text, R.id.played_none, R.id.hardest_about_text, R.id.hardest_none,
            ),
        )
        for ((face, ids) in faces) for (id in ids) root.findViewById<TextView>(id).typeface = face
    }

    /** Brings the screen to its top and fills it from the kept results. */
    fun refresh() {
        root.scrollTo(0, 0)
        showBest()
        showFar()
    }

    private fun showBest() {
        val best = bestSongs(Song.all.map { SongBest(it, bestRound(it.id), percent(it.id)) })
        find<View>(R.id.best_none).visibility = visibleIf(best.isEmpty())
        fill(R.id.best_list, best) { list, entry ->
            val (song, round, result) = entry
            val value = if (round.round == 1) resources.getString(R.string.percent, result) else roundText(round)
            val spoken = if (round.round == 1) value else spokenRound(round)
            val layout = if (list.childCount == 0) R.layout.stat_best else R.layout.stat_song
            songRow(list, layout, song, value, spoken)
        }
    }

    private fun showFar() {
        val songs = Song.all
        val unlocked = songs.filter(progress::isOpen)
        val far = listOf(
            R.string.stars to of(progress.stars, songs.size * 3),
            R.string.songs_unlocked to of(unlocked.size, songs.size),
        )
        fill(R.id.far_totals, far) { list, (name, value) -> total(list, name, value) }
        val counts = songsByStars(unlocked, progress::starsOf)
        val most = counts.max().coerceAtLeast(1)
        fill(R.id.bars, counts) { list, count ->
            val stars = 3 - list.childCount
            inflate(R.layout.stat_bar, list).apply {
                findViewById<StarsView>(R.id.bar_stars).apply {
                    size = 18 * resources.displayMetrics.density
                    this.count = stars
                }
                findViewById<ProgressBar>(R.id.bar).apply {
                    max = most
                    progress = count
                }
                findViewById<TextView>(R.id.bar_count).apply {
                    typeface = bold
                    text = grouped(count)
                }
                contentDescription =
                    resources.getQuantityString(R.plurals.songs_with_stars, count, stars, grouped(count))
            }
        }
    }

    /** Fills the totals, the most played and the hardest songs. */
    fun show(totals: Totals) {
        val values = listOf(
            R.string.time_played to timePlayed(totals.ms),
            R.string.plays to grouped(totals.plays),
            R.string.songs_played_whole to grouped(totals.whole),
            R.string.tiles_tapped to grouped(totals.tiles),
            R.string.longest_run to
                resources.getQuantityString(R.plurals.run_tiles, totals.run.tiles, grouped(totals.run.tiles)),
        )
        fill(R.id.totals, values) { list, (name, value) ->
            total(list, name, value, totals.run.song?.title.takeIf { name == R.string.longest_run })
        }

        find<View>(R.id.played_none).visibility = visibleIf(totals.mostPlayed.isEmpty())
        fill(R.id.played_list, totals.mostPlayed) { list, (song, times) ->
            val value = resources.getString(R.string.times_short, grouped(times))
            val spoken = resources.getQuantityString(R.plurals.times, times, grouped(times))
            songRow(list, R.layout.stat_song, song, value, spoken)
        }

        find<View>(R.id.hardest_none).visibility = visibleIf(totals.hardest.isEmpty())
        fill(R.id.hardest_list, totals.hardest) { list, (song, share) ->
            val value = resources.getString(R.string.percent, share)
            songRow(list, R.layout.stat_song, song, value, value)
        }
        find<View>(R.id.from_plays).visibility = View.VISIBLE
    }

    private fun of(have: Int, all: Int) = resources.getString(R.string.of_all, grouped(have), grouped(all))

    private fun songRow(list: ViewGroup, layout: Int, song: Song, value: String, spoken: String): View =
        inflate(layout, list).apply {
            findViewById<TextView>(R.id.stat_title).apply {
                typeface = serif
                text = song.title
            }
            findViewById<TextView>(R.id.stat_composer).apply {
                typeface = plain
                text = song.composer
            }
            findViewById<TextView>(R.id.stat_value).apply {
                typeface = if (layout == R.layout.stat_best) serif else bold
                text = value
            }
            contentDescription = resources.getString(R.string.stat_row, song.title, song.composer, spoken)
            accessibilityDelegate = asButton
            setOnClickListener { open(song) }
        }

    private fun total(list: ViewGroup, name: Int, value: String, under: String? = null): View =
        inflate(R.layout.stat_total, list).apply {
            findViewById<TextView>(R.id.total_name).apply {
                typeface = plain
                setText(name)
            }
            findViewById<TextView>(R.id.total_value).apply {
                typeface = bold
                text = value
            }
            findViewById<TextView>(R.id.total_under).apply {
                typeface = plain
                text = under
                visibility = visibleIf(under != null)
            }
        }

    /** Puts a row for each of [items] in the list [id], in place of the ones there. */
    private fun <T> fill(id: Int, items: List<T>, row: (ViewGroup, T) -> View) {
        val list = find<ViewGroup>(id)
        list.removeAllViews()
        for (item in items) list.addView(row(list, item))
    }

    private fun inflate(layout: Int, list: ViewGroup): View =
        LayoutInflater.from(context).inflate(layout, list, false)

    private fun <T : View> find(id: Int): T = root.findViewById(id)
}
