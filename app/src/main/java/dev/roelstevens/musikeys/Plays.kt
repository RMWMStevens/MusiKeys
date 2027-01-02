package dev.roelstevens.musikeys

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Locale

/**
 * One round that was played: when it ended (date and time with offset), the song and its speed in percent, the
 * round, the tiles hit of the song's tiles, the ms from the first tile hit and why it stopped.
 */
data class Play(
    val at: String,
    val song: String,
    val speed: Int,
    val round: Int,
    val hits: Int,
    val total: Int,
    val ms: Long,
    val reason: Reason,
) {
    val whole get() = reason == Reason.Finished

    /** Its line in `plays.txt`. The reason comes last, so a line cut off anywhere reads as no play. */
    fun line() = listOf(at, song, speed, round, hits, total, ms, reason.name).joinToString("\t")

    companion object {
        /** The play of one line, or null for a damaged or half-written one. */
        fun of(line: String): Play? {
            val parts = line.split('\t')
            if (parts.size != 8) return null
            val play = Play(
                at = parts[0].ifEmpty { return null },
                song = parts[1].ifEmpty { return null },
                speed = parts[2].toIntOrNull() ?: return null,
                round = parts[3].toIntOrNull() ?: return null,
                hits = parts[4].toIntOrNull() ?: return null,
                total = parts[5].toIntOrNull() ?: return null,
                ms = parts[6].toLongOrNull() ?: return null,
                reason = Reason.entries.find { it.name == parts[7] } ?: return null,
            )
            return play.takeIf { it.round >= 1 && it.total > 0 && it.hits in 0..it.total && it.ms >= 0 }
        }
    }
}

/** The file of every round played: lines are only added to it, never rewritten. */
class Plays(private val file: File) {
    /** Adds the lines at the end; after a half-written line they start on a line of their own. */
    fun add(vararg plays: Play) {
        val cutOff = file.length() > 0 && RandomAccessFile(file, "r").use {
            it.seek(it.length() - 1)
            it.read() != '\n'.code
        }
        file.appendText(plays.joinToString("", prefix = if (cutOff) "\n" else "") { it.line() + "\n" })
    }

    /** Reads the plays, refusing a file over [maxBytes] before allocating its lines. */
    fun read(maxBytes: Long = Long.MAX_VALUE): List<Play> {
        if (file.length() > maxBytes) throw IOException("The plays file exceeds $maxBytes bytes")
        return if (file.exists()) {
            file.useLines { lines -> lines.mapNotNull(Play::of).toList() }
        } else {
            emptyList()
        }
    }

    companion object {
        const val NAME = "plays.txt"
    }
}

/** A song of a list on the Statistics screen, with its number. */
data class Counted(val song: Song, val value: Int)

/** The longest run of tiles without a mistake; [song] is null when the app has that song no longer. */
data class Run(val tiles: Int, val song: Song?)

/** What the plays say. [plays] counts the rounds from 10% of the song, [whole] the rounds played to the end. */
data class Totals(
    val ms: Long,
    val tiles: Long,
    val plays: Int,
    val whole: Int,
    val run: Run,
    val mostPlayed: List<Counted>,
    val hardest: List<Counted>,
)

private const val MOST_PLAYED = 5
private const val HARDEST = 3
private const val TRIES_TO_BE_HARD = 3

/** A round counts as played from a tenth of the song. */
private val Play.counts get() = hits * 10L >= total

/**
 * The totals of [plays], in the order they were played. A song that is not in [songs] counts in the totals, not
 * in the lists. Songs with the same number stand A to Z.
 */
fun totalsOf(plays: List<Play>, songs: List<Song> = Song.all): Totals {
    val byId = songs.associateBy { it.id }

    // A round adds to the run of the one before it: the same song, one round lower and played whole
    var before: Play? = null
    var tiles = 0
    var longest = Run(0, null)
    for (play in plays) {
        val goesOn = before?.let { it.whole && it.song == play.song && it.round == play.round - 1 } == true
        tiles = if (goesOn) tiles + play.hits else play.hits
        if (tiles > longest.tiles) longest = Run(tiles, byId[play.song])
        before = play
    }

    val mostPlayed = plays.filter { it.counts }.groupingBy { it.song }.eachCount()
        .mapNotNull { (id, times) -> byId[id]?.let { Counted(it, times) } }
        .sortedWith(compareByDescending<Counted> { it.value }.thenBy { it.song.sortKey })
        .take(MOST_PLAYED)
    // Round 1 only: a later round would make a song you know well look hard. Nor the ones you stopped yourself
    val tries = plays.filter { it.round == 1 && it.reason != Reason.Stopped }
    val hardest = tries.groupBy { it.song }
        .mapNotNull { (id, its) ->
            val song = byId[id]?.takeIf { its.size >= TRIES_TO_BE_HARD } ?: return@mapNotNull null
            // To a millionth: the same average from other shares can differ in the last digits
            song to Math.round(its.sumOf { it.hits * 100.0 / it.total } / its.size * 1e6) / 1e6
        }
        .sortedWith(compareBy<Pair<Song, Double>> { it.second }.thenBy { it.first.sortKey })
        .take(HARDEST)
        .map { (song, percent) -> Counted(song, percent.toInt()) }

    return Totals(
        ms = plays.sumOf { it.ms },
        tiles = plays.sumOf { it.hits.toLong() },
        plays = plays.count { it.counts },
        whole = plays.count { it.whole },
        run = longest,
        mostPlayed = mostPlayed,
        hardest = hardest,
    )
}

/** The best result kept of a song: the best round, and the best percentage. */
data class SongBest(val song: Song, val round: BestRound, val percent: Int)

/**
 * The 3 best songs of those with a result: the furthest round, then the faster speed (none known goes last),
 * then the best percentage, then A to Z.
 */
fun bestSongs(results: List<SongBest>): List<SongBest> = results
    .filter { it.percent > 0 }
    .sortedWith(
        compareByDescending<SongBest> { it.round.round }
            .thenByDescending { it.round.speed ?: 0 }
            .thenByDescending { it.percent }
            .thenBy { it.song.sortKey },
    )
    .take(3)

/** How many of [songs] have 3, 2, 1 and 0 stars, in that order. */
fun songsByStars(songs: List<Song>, stars: (Song) -> Int): List<Int> =
    songs.groupingBy(stars).eachCount().let { counts -> (3 downTo 0).map { counts[it] ?: 0 } }

/** A number with a comma for thousands, on every phone: the app's texts are English. */
fun grouped(number: Long): String = String.format(Locale.US, "%,d", number)

fun grouped(number: Int) = grouped(number.toLong())

/** "1 h 48 min", under an hour "48 min". */
fun timePlayed(ms: Long): String {
    val minutes = ms / 60_000
    val hours = minutes / 60
    return if (hours == 0L) "$minutes min" else "${grouped(hours)} h ${minutes % 60} min"
}
