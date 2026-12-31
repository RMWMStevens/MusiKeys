package dev.roelstevens.musikeys

import java.text.Normalizer
import java.util.Locale

/** Finds songs by the starts of words in their titles and composers. */
object SongSearch {
    /** The songs that match [query]. A blank query leaves the list unchanged. */
    fun filter(songs: List<Song>, query: String): List<Song> {
        val terms = terms(query)
        if (terms.isEmpty()) return songs
        return songs.filter { song -> matches(song, terms) }
    }

    fun matches(song: Song, query: String): Boolean {
        val terms = terms(query)
        return terms.isEmpty() || matches(song, terms)
    }

    private fun matches(song: Song, terms: List<String>) = terms.all { term ->
        song.searchWords.any { word -> word.startsWith(term) }
    }

    /** Words in [texts], with both the parts and the joined form of punctuation inside a word. */
    internal fun words(vararg texts: String): Set<String> = texts.flatMap { text ->
        normalized(text).split(Regex("\\s+")).flatMap { token ->
            val parts = token.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
            if (parts.isEmpty()) emptyList() else parts + parts.joinToString("")
        }
    }.toSet()

    private fun terms(query: String) = normalized(query)
        .split(Regex("[^\\p{L}\\p{N}]+"))
        .filter { it.isNotEmpty() }

    private fun normalized(text: String) = Normalizer.normalize(
        text.lowercase(Locale.ROOT),
        Normalizer.Form.NFD,
    ).filterNot { it.isCombiningMark() }

    private fun Char.isCombiningMark() = when (Character.getType(this)) {
        Character.NON_SPACING_MARK.toInt(), Character.COMBINING_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt() -> true
        else -> false
    }
}
