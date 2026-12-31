package dev.roelstevens.musikeys

import java.text.Normalizer

/** How hard a song is: the number of its filled rectangles is its place here, from 1. */
enum class Level(val word: Int) {
    Easy(R.string.level_easy),
    Medium(R.string.level_medium),
    Hard(R.string.level_hard),
}

/**
 * A song of the list. [id] names its file in assets/songs, its best result and whether it was opened: a later
 * version keeps it. A song [toEarn] is locked until the player opens it with stars.
 */
data class Song(
    val id: String,
    val title: String,
    val composer: String,
    val toEarn: Boolean = false,
) {
    /**
     * By the tiles in the song's busiest 10 seconds at Normal speed: up to 20 Easy, up to 30 Medium, more Hard.
     * It stands here, so the app reads no song file for it; a test compares it with the file.
     */
    val level get() = when (id) {
        in EASY -> Level.Easy
        in HARD -> Level.Hard
        else -> Level.Medium
    }

    /** The title without accents, case and punctuation, to sort by. */
    val sortKey by lazy {
        Normalizer.normalize(title.lowercase(), Normalizer.Form.NFD).filter { it.isLetterOrDigit() || it == ' ' }
    }

    /** The words search looks at, built only when a search first needs them. */
    internal val searchWords by lazy { SongSearch.words(title, composer) }

    fun matches(query: String) = SongSearch.matches(this, query)

    companion object {
        /** Every song: the ones open from the start, then the ones to earn. The screens sort them with `SongOrder`. */
        val all = listOf(
            Song("ode_to_joy", "Ode to Joy", "Beethoven"),
            Song("minuet_in_g", "Minuet in G", "Petzold"),
            Song("prelude_in_c", "Prelude in C", "Bach"),
            Song("fur_elise", "Für Elise", "Beethoven"),
            Song("gymnopedie_1", "Gymnopédie No. 1", "Satie"),
            Song("the_entertainer", "The Entertainer", "Joplin"),
            Song("mountain_king", "In the Hall of the Mountain King", "Grieg"),
            Song("rondo_alla_turca", "Rondo alla Turca", "Mozart"),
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
            // The rest by title, which mixes easy and hard ones
            Song("abide_with_me", "Abide with Me", "Monk", toEarn = true),
            Song("air_on_the_g_string", "Air on the G String", "Bach", toEarn = true),
            Song("al_die_willen_te_kaapren_varen", "Al die willen te kaap'ren varen", "Traditional", toEarn = true),
            Song("all_things_bright_and_beautiful", "All Things Bright and Beautiful", "Monk", toEarn = true),
            Song("alle_meine_entchen", "Alle meine Entchen", "Traditional", toEarn = true),
            Song("aloha_oe", "Aloha 'Oe", "Liliuokalani", toEarn = true),
            Song("alouette", "Alouette", "Traditional", toEarn = true),
            Song("amazing_grace", "Amazing Grace", "Traditional", toEarn = true),
            Song("angels_we_have_heard_on_high", "Angels We Have Heard on High", "Traditional", toEarn = true),
            Song("anitras_dance", "Anitra's Dance", "Grieg", toEarn = true),
            Song("aquarium", "Aquarium", "Saint-Saëns", toEarn = true),
            Song("arirang", "Arirang", "Traditional", toEarn = true),
            Song("a_roving", "A-Roving", "Traditional", toEarn = true),
            Song("au_clair_de_la_lune", "Au clair de la lune", "Traditional", toEarn = true),
            Song("auld_lang_syne", "Auld Lang Syne", "Traditional", toEarn = true),
            Song("aura_lee", "Aura Lee", "Poulton", toEarn = true),
            Song("ave_maria", "Ave Maria", "Schubert", toEarn = true),
            Song("away_in_a_manger", "Away in a Manger", "Murray", toEarn = true),
            Song("badinerie", "Badinerie", "Bach", toEarn = true),
            Song("barbara_allen", "Barbara Allen", "Traditional", toEarn = true),
            Song("barcarolle", "Barcarolle", "Offenbach", toEarn = true),
            Song("beautiful_dreamer", "Beautiful Dreamer", "Foster", toEarn = true),
            Song("bethena", "Bethena", "Joplin", toEarn = true),
            Song("blow_the_man_down", "Blow the Man Down", "Traditional", toEarn = true),
            Song("bolero", "Boléro", "Ravel", toEarn = true),
            Song("bridal_chorus", "Bridal Chorus", "Wagner", toEarn = true),
            Song("camptown_races", "Camptown Races", "Foster", toEarn = true),
            Song("can_can", "Can-can", "Offenbach", toEarn = true),
            Song("carol_of_the_bells", "Carol of the Bells", "Leontovych", toEarn = true),
            Song("clementine", "Clementine", "Traditional", toEarn = true),
            Song("consolation_no_3", "Consolation No. 3", "Liszt", toEarn = true),
            Song("coventry_carol", "Coventry Carol", "Traditional", toEarn = true),
            Song("daar_was_laatst_een_meisje_loos", "Daar was laatst een meisje loos", "Traditional", toEarn = true),
            Song("dance_of_the_knights", "Dance of the Knights", "Prokofiev", toEarn = true),
            Song("sugar_plum_fairy", "Dance of the Sugar Plum Fairy", "Tchaikovsky", toEarn = true),
            Song("dark_eyes", "Dark Eyes", "Hermann", toEarn = true),
            Song("piet_hein", "De Zilvervloot (Piet Hein)", "Viotta", toEarn = true),
            Song("deck_the_halls", "Deck the Halls", "Traditional", toEarn = true),
            Song("ding_dong_merrily_on_high", "Ding Dong Merrily on High", "Traditional", toEarn = true),
            Song("drunken_sailor", "Drunken Sailor", "Traditional", toEarn = true),
            Song("early_one_morning", "Early One Morning", "Traditional", toEarn = true),
            Song("eine_kleine_nachtmusik", "Eine kleine Nachtmusik", "Mozart", toEarn = true),
            Song("el_choclo", "El Choclo", "Villoldo", toEarn = true),
            Song("elite_syncopations", "Elite Syncopations", "Joplin", toEarn = true),
            Song("er_is_een_kindeke_geboren_op_aard", "Er is een kindeke geboren op aard", "Traditional", toEarn = true),
            Song("fantasia_in_d_minor", "Fantasia in D minor", "Mozart", toEarn = true),
            Song("fifth_symphony", "Fifth Symphony, opening", "Beethoven", toEarn = true),
            Song("frere_jacques", "Frère Jacques", "Traditional", toEarn = true),
            Song("funeral_march", "Funeral March", "Chopin", toEarn = true),
            Song("funiculi_funicula", "Funiculì, funiculà", "Denza", toEarn = true),
            Song("gnossienne_1", "Gnossienne No. 1", "Satie", toEarn = true),
            Song("go_down_moses", "Go Down, Moses", "Traditional", toEarn = true),
            Song("god_rest_ye_merry_gentlemen", "God Rest Ye Merry, Gentlemen", "Traditional", toEarn = true),
            Song("good_king_wenceslas", "Good King Wenceslas", "Traditional", toEarn = true),
            Song("greensleeves", "Greensleeves", "Traditional", toEarn = true),
            Song("habanera", "Habanera", "Bizet", toEarn = true),
            Song("hallelujah_chorus", "Hallelujah Chorus", "Handel", toEarn = true),
            Song("haenschen_klein", "Hänschen klein", "Traditional", toEarn = true),
            Song("happy_birthday_to_you", "Happy Birthday to You", "M. and P. Hill", toEarn = true),
            Song("hark_the_herald_angels_sing", "Hark! The Herald Angels Sing", "Mendelssohn", toEarn = true),
            Song("haul_away_joe", "Haul Away Joe", "Traditional", toEarn = true),
            Song("hava_nagila", "Hava Nagila", "Traditional", toEarn = true),
            Song("here_we_go_round_the_mulberry_bush", "Here We Go Round the Mulberry Bush", "Traditional", toEarn = true),
            Song("hickory_dickory_dock", "Hickory Dickory Dock", "Traditional", toEarn = true),
            Song("water_music_hornpipe", "Hornpipe from Water Music", "Handel", toEarn = true),
            Song("hot_cross_buns", "Hot Cross Buns", "Traditional", toEarn = true),
            Song("humoresque_no_7", "Humoresque No. 7", "Dvořák", toEarn = true),
            Song("humpty_dumpty", "Humpty Dumpty", "Elliott", toEarn = true),
            Song("hungarian_dance_5", "Hungarian Dance No. 5", "Brahms", toEarn = true),
            Song("i_saw_three_ships", "I Saw Three Ships", "Traditional", toEarn = true),
            Song("in_dulci_jubilo", "In dulci jubilo", "Traditional", toEarn = true),
            Song("invention_no_13", "Invention in A minor", "Bach", toEarn = true),
            Song("invention_no_4", "Invention in D minor", "Bach", toEarn = true),
            Song("invention_no_8", "Invention in F", "Bach", toEarn = true),
            Song("jack_and_jill", "Jack and Jill", "Elliott", toEarn = true),
            Song("mo_li_hua", "Jasmine Flower (Mo Li Hua)", "Traditional", toEarn = true),
            Song("jesu_joy_of_mans_desiring", "Jesu, Joy of Man's Desiring", "Bach", toEarn = true),
            Song("jingle_bells", "Jingle Bells", "Pierpont", toEarn = true),
            Song("jolly_old_saint_nicholas", "Jolly Old Saint Nicholas", "Traditional", toEarn = true),
            Song("joy_to_the_world", "Joy to the World", "Mason", toEarn = true),
            Song("jupiter", "Jupiter", "Holst", toEarn = true),
            Song("kalinka", "Kalinka", "Larionov", toEarn = true),
            Song("korobeiniki", "Korobeiniki", "Traditional", toEarn = true),
            Song("kuckuck_kuckuck", "Kuckuck, Kuckuck", "Traditional", toEarn = true),
            Song("la_cucaracha", "La Cucaracha", "Traditional", toEarn = true),
            Song("la_donna_e_mobile", "La donna è mobile", "Verdi", toEarn = true),
            Song("la_paloma", "La Paloma", "Iradier", toEarn = true),
            Song("lang_zal_hij_leven", "Lang zal hij leven", "Traditional", toEarn = true),
            Song("largo_al_factotum", "Largo al factotum", "Rossini", toEarn = true),
            Song("lavenders_blue", "Lavender's Blue", "Traditional", toEarn = true),
            Song("leave_her_johnny", "Leave Her, Johnny", "Traditional", toEarn = true),
            Song("little_bo_peep", "Little Bo-Peep", "Elliott", toEarn = true),
            Song("loch_lomond", "Loch Lomond", "Traditional", toEarn = true),
            Song("london_bridge_is_falling_down", "London Bridge Is Falling Down", "Traditional", toEarn = true),
            Song("londonderry_air", "Londonderry Air (Danny Boy)", "Traditional", toEarn = true),
            Song("mary_had_a_little_lamb", "Mary Had a Little Lamb", "Traditional", toEarn = true),
            Song("meditation_thais", "Meditation from Thaïs", "Massenet", toEarn = true),
            Song("merck_toch_hoe_sterck", "Merck toch hoe sterck", "Traditional", toEarn = true),
            Song("michael_row_the_boat_ashore", "Michael, Row the Boat Ashore", "Traditional", toEarn = true),
            Song("boccherini_minuet", "Minuet", "Boccherini", toEarn = true),
            Song("minuet_in_g_minor", "Minuet in G minor", "Petzold", toEarn = true),
            Song("moment_musical_no_3", "Moment musical No. 3", "Schubert", toEarn = true),
            Song("moonlight_sonata", "Moonlight Sonata", "Beethoven", toEarn = true),
            Song("morning_has_broken", "Morning Has Broken", "Traditional", toEarn = true),
            Song("morning_mood", "Morning Mood", "Grieg", toEarn = true),
            Song("musette_in_d", "Musette in D", "Anonymous", toEarn = true),
            Song("my_bonnie_lies_over_the_ocean", "My Bonnie Lies over the Ocean", "Traditional", toEarn = true),
            Song("nearer_my_god_to_thee", "Nearer, My God, to Thee", "Mason", toEarn = true),
            Song("new_world_largo", "New World Symphony, Largo", "Dvořák", toEarn = true),
            Song("nobody_knows_the_trouble_ive_seen", "Nobody Knows the Trouble I've Seen", "Traditional", toEarn = true),
            Song("nocturne_in_e_flat", "Nocturne in E-flat", "Chopin", toEarn = true),
            Song("nu_zijt_wellekome", "Nu zijt wellekome", "Traditional", toEarn = true),
            Song("o_christmas_tree", "O Christmas Tree", "Traditional", toEarn = true),
            Song("o_come_all_ye_faithful", "O Come, All Ye Faithful", "Wade", toEarn = true),
            Song("o_du_lieber_augustin", "O du lieber Augustin", "Traditional", toEarn = true),
            Song("o_holy_night", "O Holy Night", "Adam", toEarn = true),
            Song("o_little_town_of_bethlehem", "O Little Town of Bethlehem", "Redner", toEarn = true),
            Song("oh_susanna", "Oh! Susanna", "Foster", toEarn = true),
            Song("old_french_song", "Old French Song", "Tchaikovsky", toEarn = true),
            Song("old_macdonald_had_a_farm", "Old MacDonald Had a Farm", "Traditional", toEarn = true),
            Song("oranges_and_lemons", "Oranges and Lemons", "Traditional", toEarn = true),
            Song("sobre_las_olas", "Over the Waves", "Rosas", toEarn = true),
            Song("pathetique_rondo", "Pathétique Sonata, rondo", "Beethoven", toEarn = true),
            Song("pavane", "Pavane", "Fauré", toEarn = true),
            Song("peter_and_the_wolf", "Peter and the Wolf", "Prokofiev", toEarn = true),
            Song("pine_apple_rag", "Pine Apple Rag", "Joplin", toEarn = true),
            Song("polly_put_the_kettle_on", "Polly Put the Kettle On", "Traditional", toEarn = true),
            Song("pomp_and_circumstance", "Pomp and Circumstance", "Elgar", toEarn = true),
            Song("pop_goes_the_weasel", "Pop Goes the Weasel", "Traditional", toEarn = true),
            Song("prelude_in_a", "Prelude in A", "Chopin", toEarn = true),
            Song("prelude_in_b_minor", "Prelude in B minor", "Chopin", toEarn = true),
            Song("queen_of_the_night", "Queen of the Night", "Mozart", toEarn = true),
            Song("radetzky_march", "Radetzky March", "J. Strauss I", toEarn = true),
            Song("red_river_valley", "Red River Valley", "Traditional", toEarn = true),
            Song("ride_of_the_valkyries", "Ride of the Valkyries", "Wagner", toEarn = true),
            Song("rock_of_ages", "Rock of Ages", "Hastings", toEarn = true),
            Song("roll_the_old_chariot", "Roll the Old Chariot", "Traditional", toEarn = true),
            Song("row_row_row_your_boat", "Row, Row, Row Your Boat", "Lyte", toEarn = true),
            Song("sakura", "Sakura", "Traditional", toEarn = true),
            Song("santa_lucia", "Santa Lucia", "Cottrau", toEarn = true),
            Song("santy_anna", "Santy Anna", "Traditional", toEarn = true),
            Song("handel_sarabande", "Sarabande", "Handel", toEarn = true),
            Song("scarborough_fair", "Scarborough Fair", "Traditional", toEarn = true),
            Song("schubert_serenade", "Serenade", "Schubert", toEarn = true),
            Song("shell_be_coming_round_the_mountain", "She'll Be Coming Round the Mountain", "Traditional", toEarn = true),
            Song("shenandoah", "Shenandoah", "Traditional", toEarn = true),
            Song("silent_night", "Silent Night", "Gruber", toEarn = true),
            Song("simple_gifts", "Simple Gifts", "Brackett", toEarn = true),
            Song("sing_a_song_of_sixpence", "Sing a Song of Sixpence", "Traditional", toEarn = true),
            Song("skip_to_my_lou", "Skip to My Lou", "Traditional", toEarn = true),
            Song("sloop_john_b", "Sloop John B", "Traditional", toEarn = true),
            Song("solace", "Solace", "Joplin", toEarn = true),
            Song("sonata_in_c_k545", "Sonata in C (K. 545)", "Mozart", toEarn = true),
            Song("sonatina_in_c", "Sonatina Op. 36 No. 1", "Clementi", toEarn = true),
            Song("volga_boatmen", "Song of the Volga Boatmen", "Traditional", toEarn = true),
            Song("spanish_ladies", "Spanish Ladies", "Traditional", toEarn = true),
            Song("spring", "Spring, The Four Seasons", "Vivaldi", toEarn = true),
            Song("sur_le_pont_d_avignon", "Sur le pont d'Avignon", "Traditional", toEarn = true),
            Song("surprise_symphony", "Surprise Symphony", "Haydn", toEarn = true),
            Song("swan_lake", "Swan Lake", "Tchaikovsky", toEarn = true),
            Song("swanee_river", "Swanee River (Old Folks at Home)", "Foster", toEarn = true),
            Song("swing_low_sweet_chariot", "Swing Low, Sweet Chariot", "Traditional", toEarn = true),
            Song("symphony_40", "Symphony No. 40", "Mozart", toEarn = true),
            Song("tarantella_napoletana", "Tarantella Napoletana", "Traditional", toEarn = true),
            Song("the_blue_bells_of_scotland", "The Blue Bells of Scotland", "Traditional", toEarn = true),
            Song("the_blue_danube", "The Blue Danube", "J. Strauss II", toEarn = true),
            Song("easy_winners", "The Easy Winners", "Joplin", toEarn = true),
            Song("the_farmer_in_the_dell", "The Farmer in the Dell", "Traditional", toEarn = true),
            Song("the_first_noel", "The First Noel", "Traditional", toEarn = true),
            Song("happy_farmer", "The Happy Farmer", "Schumann", toEarn = true),
            Song("harlem_rag", "The Harlem Rag", "Turpin", toEarn = true),
            Song("the_holly_and_the_ivy", "The Holly and the Ivy", "Traditional", toEarn = true),
            Song("the_irish_washerwoman", "The Irish Washerwoman", "Traditional", toEarn = true),
            Song("the_muffin_man", "The Muffin Man", "Traditional", toEarn = true),
            Song("the_swan", "The Swan", "Saint-Saëns", toEarn = true),
            Song("the_trout", "The Trout", "Schubert", toEarn = true),
            Song("the_twelve_days_of_christmas", "The Twelve Days of Christmas", "Traditional", toEarn = true),
            Song("wild_horseman", "The Wild Horseman", "Schumann", toEarn = true),
            Song("three_blind_mice", "Three Blind Mice", "Traditional", toEarn = true),
            Song("toreador_song", "Toreador Song", "Bizet", toEarn = true),
            Song("trepak", "Trepak", "Tchaikovsky", toEarn = true),
            Song("aida_triumphal_march", "Triumphal March from Aida", "Verdi", toEarn = true),
            Song("trumpet_tune", "Trumpet Tune", "Purcell", toEarn = true),
            Song("twinkle_twinkle", "Twinkle, Twinkle, Little Star", "Traditional", toEarn = true),
            Song("up_on_the_housetop", "Up on the Housetop", "Hanby", toEarn = true),
            Song("va_pensiero", "Va, pensiero", "Verdi", toEarn = true),
            Song("venetian_boat_song", "Venetian Boat Song", "Mendelssohn", toEarn = true),
            Song("waltz_of_the_flowers", "Waltz of the Flowers", "Tchaikovsky", toEarn = true),
            Song("waltzing_matilda", "Waltzing Matilda", "Cowan", toEarn = true),
            Song("we_three_kings", "We Three Kings", "Hopkins", toEarn = true),
            Song("wedding_day_at_troldhaugen", "Wedding Day at Troldhaugen", "Grieg", toEarn = true),
            Song("wedding_march", "Wedding March", "Mendelssohn", toEarn = true),
            Song("what_a_friend_we_have_in_jesus", "What a Friend We Have in Jesus", "Converse", toEarn = true),
            Song("when_johnny_comes_marching_home", "When Johnny Comes Marching Home", "Gilmore", toEarn = true),
            Song("when_the_saints_go_marching_in", "When the Saints Go Marching In", "Traditional", toEarn = true),
            Song("while_shepherds_watched_their_flocks", "While Shepherds Watched Their Flocks", "Handel", toEarn = true),
            Song("whisky_johnny", "Whisky Johnny", "Traditional", toEarn = true),
            Song("wilhelmus", "Wilhelmus", "Traditional", toEarn = true),
            Song("william_tell", "William Tell finale", "Rossini", toEarn = true),
            Song("yankee_doodle", "Yankee Doodle", "Traditional", toEarn = true),
            Song("zie_de_maan_schijnt_door_de_bomen", "Zie de maan schijnt door de bomen", "Viotta", toEarn = true),
        )

        /** Every song file, in the order the C++ part loads them: it is told which one by its place here. */
        val files = all.map { it.id }

        private val EASY = """
            abide_with_me air_on_the_g_string all_things_bright_and_beautiful aloha_oe amazing_grace aquarium
            au_clair_de_la_lune auld_lang_syne away_in_a_manger beautiful_dreamer bridal_chorus clair_de_lune
            clementine coventry_carol dark_eyes er_is_een_kindeke_geboren_op_aard funeral_march gnossienne_1
            go_down_moses god_rest_ye_merry_gentlemen good_king_wenceslas gymnopedie_1 handel_sarabande
            happy_birthday_to_you hark_the_herald_angels_sing haul_away_joe hot_cross_buns in_dulci_jubilo
            kuckuck_kuckuck london_bridge_is_falling_down lullaby mary_had_a_little_lamb meditation_thais
            michael_row_the_boat_ashore moonlight_sonata morning_has_broken nearer_my_god_to_thee
            new_world_largo nu_zijt_wellekome o_come_all_ye_faithful o_holy_night o_little_town_of_bethlehem
            ode_to_joy old_french_song pavane pomp_and_circumstance prelude_in_a prelude_in_b_minor
            ride_of_the_valkyries rock_of_ages sakura scarborough_fair schubert_serenade shenandoah silent_night
            sobre_las_olas surprise_symphony swan_lake swanee_river the_first_noel the_muffin_man the_swan
            toreador_song twinkle_twinkle va_pensiero volga_boatmen we_three_kings
            what_a_friend_we_have_in_jesus when_the_saints_go_marching_in whisky_johnny wilhelmus
        """.trim().split(Regex("\\s+")).toSet()
        private val HARD = """
            anitras_dance arabesque arabesque_1 badinerie blow_the_man_down boccherini_minuet bolero can_can
            canon_in_d carol_of_the_bells ding_dong_merrily_on_high drunken_sailor easy_winners eine_kleine_nachtmusik
            el_choclo elite_syncopations fantaisie_impromptu fantasia_in_d_minor fur_elise hava_nagila
            invention_no_13 invention_no_4 invention_no_8 jesu_joy_of_mans_desiring joy_to_the_world
            maple_leaf_rag minute_waltz moment_musical_no_3 morning_mood mountain_king musette_in_d oh_susanna
            pathetique_rondo piet_hein pine_apple_rag prelude_in_c queen_of_the_night revolutionary_etude
            rondo_alla_turca santa_lucia skip_to_my_lou solace sonata_in_c_k545 sonatina_in_c spanish_ladies spring
            sur_le_pont_d_avignon symphony_40 the_irish_washerwoman three_blind_mice toccata_d_minor trepak
            waltz_in_a_flat wild_horseman william_tell yankee_doodle
        """.trim().split(Regex("\\s+")).toSet()
    }
}
