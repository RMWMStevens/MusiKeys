package dev.roelstevens.musikeys

/**
 * A song of the list. [id] names its file in assets/songs, its best result and whether it was opened: a later
 * version keeps it. A song [toEarn] is locked until the player opens it with stars.
 */
data class Song(
    val id: String,
    val title: String,
    val composer: String,
    val hasEveryNote: Boolean = false,
    val toEarn: Boolean = false,
) {
    /** The song file: with "Tap every note" on, the slower one where the song has it. */
    fun file(everyNote: Boolean) = if (everyNote && hasEveryNote) id + EVERY_NOTE else id

    companion object {
        private const val EVERY_NOTE = "_every"

        /** Every song in the order of the list: the ones open from the start, then the ones to earn. */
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
            Song("lullaby", "Lullaby", "Brahms", toEarn = true),
            Song("canon_in_d", "Canon in D", "Pachelbel", toEarn = true),
            Song("traumerei", "Träumerei", "Schumann", toEarn = true),
            Song("prelude_in_e_minor", "Prelude in E minor", "Chopin", toEarn = true),
            Song("waltz_in_a_flat", "Waltz in A-flat", "Brahms", toEarn = true),
            Song("arabesque", "Arabesque", "Burgmüller", toEarn = true),
            Song("pathetique_slow", "Pathétique Sonata, slow part", "Beethoven", toEarn = true),
            Song("raindrop_prelude", "Raindrop Prelude", "Chopin", toEarn = true),
            Song("toccata_d_minor", "Toccata in D minor", "Bach", toEarn = true),
            Song("maple_leaf_rag", "Maple Leaf Rag", "Joplin", toEarn = true),
            Song("arabesque_1", "Arabesque No. 1", "Debussy", toEarn = true),
            Song("minute_waltz", "Minute Waltz", "Chopin", toEarn = true),
            // The zero-width space lets the end screen break the name after its hyphen, not inside a word
            Song("fantaisie_impromptu", "Fantaisie-\u200BImpromptu", "Chopin", toEarn = true),
            Song("revolutionary_etude", "Revolutionary Étude", "Chopin", toEarn = true),
        )

        /** Every song file, in the order the C++ part loads them: it is told which one by its place here. */
        val files = all.map { it.id } + all.filter { it.hasEveryNote }.map { it.id + EVERY_NOTE }
    }
}
