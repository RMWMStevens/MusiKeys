package dev.roelstevens.musikeys

/** A song of the list. [id] names its file in assets/songs and its best result, which a later version keeps. */
data class Song(val id: String, val title: String, val composer: String, val hasEveryNote: Boolean = false) {
    /** The song file: with "Tap every note" on, the slower one where the song has it. */
    fun file(everyNote: Boolean) = if (everyNote && hasEveryNote) id + EVERY_NOTE else id

    companion object {
        private const val EVERY_NOTE = "_every"

        /** The songs open from the start, in the order of the list. */
        val all = listOf(
            Song("ode_to_joy", "Ode to Joy", "Beethoven"),
            Song("minuet_in_g", "Minuet in G", "Petzold"),
            Song("prelude_in_c", "Prelude in C", "Bach", hasEveryNote = true),
            Song("fur_elise", "Für Elise", "Beethoven"),
            Song("gymnopedie_1", "Gymnopédie No. 1", "Satie"),
            Song("the_entertainer", "The Entertainer", "Joplin"),
            Song("mountain_king", "In the Hall of the Mountain King", "Grieg"),
            Song("rondo_alla_turca", "Rondo alla Turca", "Mozart", hasEveryNote = true),
            Song("clair_de_lune", "Clair de lune", "Debussy"),
        )

        /** Every song file, in the order the C++ part loads them: it is told which one by its place here. */
        val files = all.map { it.id } + all.filter { it.hasEveryNote }.map { it.id + EVERY_NOTE }
    }
}
