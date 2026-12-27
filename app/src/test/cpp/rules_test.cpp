// The game rules, song clock, mixer and song files, run as a normal program
#include <atomic>
#include <cmath>
#include <cstdio>
#include <filesystem>
#include <fstream>
#include <functional>
#include <map>
#include <mutex>
#include <set>
#include <sstream>
#include <thread>

#include "core/buffer.h"
#include "core/clock.h"
#include "core/game.h"
#include "core/java_thread.h"
#include "core/light.h"
#include "core/loudness.h"
#include "core/mixer.h"
#include "piano_files.h"

using namespace musikeys;

static std::atomic<int> failures = 0;
#define CHECK(condition)                                                   \
    do {                                                                   \
        if (!(condition)) {                                                \
            std::printf("FAIL %s:%d  %s\n", __FILE__, __LINE__, #condition); \
            ++failures;                                                    \
        }                                                                  \
    } while (false)
// The same, for the checks that run over every song
#define CHECK_SONG(condition, name)                                                          \
    do {                                                                                     \
        if (!(condition)) {                                                                  \
            std::printf("FAIL %s:%d  %s  (%s)\n", __FILE__, __LINE__, #condition, name); \
            ++failures;                                                                      \
        }                                                                                    \
    } while (false)

// The piano of the app, loaded once, and the level model over it, as loadAssets builds them
static const Piano& realPiano() {
    static const Piano piano = loadPiano(std::filesystem::path(ASSETS) / "piano");
    return piano;
}

static const Loudness& loudness() {
    static const Loudness model(realPiano());
    return model;
}

static Song loadSong(const std::string& name) {
    std::ifstream file(std::filesystem::path(ASSETS) / "songs" / (name + ".txt"), std::ios::binary);
    std::stringstream text;
    text << file.rdbuf();
    Song song = parseSong(text.str());
    song.gain = loudness().gainFor(song);  // as loadAssets does
    return song;
}

// What every song file must hold: length in seconds, tiles, and whether the pedal is on
struct Expected {
    const char* name;
    double length;
    size_t tiles;
    bool pedal;
};

static constexpr Expected kSongs[] = {
    {"ode_to_joy", 65.5, 94, false},
    {"minuet_in_g", 60.0, 126, false},
    {"prelude_in_c", 72.7, 116, true},
    {"fur_elise", 65.8, 200, true},
    {"gymnopedie_1", 82.9, 71, true},
    {"the_entertainer", 71.5, 175, false},
    {"mountain_king", 87.8, 241, false},
    {"rondo_alla_turca", 64.0, 235, false},
    {"clair_de_lune", 78.0, 87, true},
    {"prelude_in_c_every", 80.0, 230, true},
    {"rondo_alla_turca_every", 64.0, 142, false},
    {"lullaby", 80.0, 102, true},
    {"canon_in_d", 69.5, 115, false},
    {"traumerei", 80.8, 121, true},
    {"prelude_in_e_minor", 85.8, 75, true},
    {"waltz_in_a_flat", 72.8, 163, true},
    {"arabesque", 66.0, 138, false},
    {"pathetique_slow", 72.0, 130, true},
    {"raindrop_prelude", 75.7, 94, true},
    {"toccata_d_minor", 86.2, 72, false},
    {"maple_leaf_rag", 77.1, 159, false},
    {"arabesque_1", 69.8, 109, true},
    {"minute_waltz", 66.4, 149, false},
    {"fantaisie_impromptu", 74.0, 135, false},
    {"revolutionary_etude", 60.0, 113, false},
    {"easy_winners", 71.5, 211, false},
    {"elite_syncopations", 70.5, 203, false},
    {"minuet_in_g_minor", 60.0, 113, false},
    {"old_french_song", 58.6, 88, false},
    {"prelude_in_a", 48.0, 48, true},
    {"sonatina_in_c", 75.5, 222, false},
    {"abide_with_me", 50.5, 40, true},
    {"aida_triumphal_march", 50.2, 71, false},
    {"air_on_the_g_string", 80.0, 93, true},
    {"all_things_bright_and_beautiful", 57.0, 78, false},
    {"alle_meine_entchen", 46.2, 108, false},
    {"aloha_oe", 50.5, 68, true},
    {"alouette", 55.7, 136, false},
    {"amazing_grace", 69.5, 70, true},
    {"angels_we_have_heard_on_high", 80.6, 118, false},
    {"anitras_dance", 48.5, 130, false},
    {"aquarium", 53.3, 50, true},
    {"arirang", 72.0, 120, true},
    {"au_clair_de_la_lune", 71.1, 88, false},
    {"auld_lang_syne", 45.7, 56, false},
    {"aura_lee", 50.5, 88, true},
    {"ave_maria", 53.7, 68, true},
    {"away_in_a_manger", 62.6, 88, true},
    {"badinerie", 48.0, 114, false},
    {"barbara_allen", 60.0, 124, true},
    {"barcarolle", 66.4, 112, true},
    {"beautiful_dreamer", 53.3, 86, true},
    {"bethena", 60.0, 133, false},
    {"boccherini_minuet", 56.5, 144, false},
    {"bolero", 78.6, 128, true},
    {"bridal_chorus", 48.0, 54, true},
    {"camptown_races", 59.1, 138, false},
    {"can_can", 64.0, 192, false},
    {"carol_of_the_bells", 49.0, 109, false},
    {"clementine", 49.7, 92, false},
    {"consolation_no_3", 64.8, 55, true},
    {"coventry_carol", 61.4, 57, true},
    {"daar_was_laatst_een_meisje_loos", 49.1, 108, false},
    {"dance_of_the_knights", 72.0, 104, false},
    {"dark_eyes", 51.4, 83, false},
    {"deck_the_halls", 68.6, 136, false},
    {"ding_dong_merrily_on_high", 58.2, 96, false},
    {"drunken_sailor", 57.6, 162, false},
    {"early_one_morning", 57.6, 153, false},
    {"eine_kleine_nachtmusik", 64.5, 106, false},
    {"el_choclo", 75.3, 208, false},
    {"er_is_een_kindeke_geboren_op_aard", 48.0, 84, false},
    {"fantasia_in_d_minor", 76.0, 179, true},
    {"fifth_symphony", 54.3, 107, false},
    {"frere_jacques", 68.6, 128, false},
    {"funeral_march", 64.0, 60, true},
    {"funiculi_funicula", 78.2, 123, false},
    {"gnossienne_1", 82.1, 74, true},
    {"go_down_moses", 45.0, 51, true},
    {"god_rest_ye_merry_gentlemen", 74.8, 132, false},
    {"good_king_wenceslas", 68.0, 106, false},
    {"greensleeves", 71.1, 112, true},
    {"habanera", 53.8, 97, false},
    {"haenschen_klein", 57.6, 147, false},
    {"hallelujah_chorus", 74.3, 120, false},
    {"handel_sarabande", 72.0, 47, true},
    {"happy_birthday_to_you", 57.6, 84, false},
    {"happy_farmer", 80.0, 216, false},
    {"hark_the_herald_angels_sing", 85.7, 152, false},
    {"harlem_rag", 70.5, 171, false},
    {"hava_nagila", 51.7, 128, false},
    {"here_we_go_round_the_mulberry_bush", 53.3, 124, false},
    {"hickory_dickory_dock", 64.0, 120, false},
    {"hot_cross_buns", 48.0, 85, false},
    {"humoresque_no_7", 64.0, 115, false},
    {"humpty_dumpty", 68.6, 144, false},
    {"hungarian_dance_5", 48.9, 85, false},
    {"i_saw_three_ships", 51.4, 128, false},
    {"in_dulci_jubilo", 84.5, 112, false},
    {"invention_no_13", 52.5, 160, false},
    {"invention_no_4", 55.7, 146, false},
    {"invention_no_8", 66.7, 198, false},
    {"jack_and_jill", 66.7, 140, false},
    {"jesu_joy_of_mans_desiring", 45.0, 143, true},
    {"jingle_bells", 46.2, 118, false},
    {"jolly_old_saint_nicholas", 57.6, 144, false},
    {"joy_to_the_world", 71.2, 147, false},
    {"jupiter", 49.1, 84, true},
    {"kalinka", 48.5, 106, false},
    {"korobeiniki", 64.0, 148, false},
    {"kuckuck_kuckuck", 77.1, 104, false},
    {"la_cucaracha", 79.9, 200, false},
    {"la_donna_e_mobile", 64.8, 177, false},
    {"la_paloma", 83.8, 152, true},
    {"lang_zal_hij_leven", 50.4, 81, false},
    {"largo_al_factotum", 63.0, 158, false},
    {"lavenders_blue", 65.5, 120, false},
    {"little_bo_peep", 57.6, 140, false},
    {"loch_lomond", 46.4, 85, true},
    {"london_bridge_is_falling_down", 51.4, 72, false},
    {"londonderry_air", 53.3, 92, true},
    {"mary_had_a_little_lamb", 64.0, 104, false},
    {"meditation_thais", 47.1, 45, true},
    {"merck_toch_hoe_sterck", 60.0, 116, false},
    {"michael_row_the_boat_ashore", 57.6, 69, false},
    {"mo_li_hua", 64.0, 134, true},
    {"moment_musical_no_3", 87.0, 168, false},
    {"moonlight_sonata", 69.2, 64, true},
    {"morning_has_broken", 86.4, 80, true},
    {"morning_mood", 64.0, 176, true},
    {"musette_in_d", 49.1, 125, false},
    {"my_bonnie_lies_over_the_ocean", 76.8, 126, false},
    {"nearer_my_god_to_thee", 51.4, 44, true},
    {"new_world_largo", 60.0, 66, true},
    {"nobody_knows_the_trouble_ive_seen", 48.0, 93, true},
    {"nocturne_in_e_flat", 48.5, 75, true},
    {"nu_zijt_wellekome", 83.1, 102, false},
    {"o_christmas_tree", 47.7, 84, false},
    {"o_come_all_ye_faithful", 85.7, 124, false},
    {"o_du_lieber_augustin", 74.5, 178, false},
    {"o_holy_night", 81.7, 64, true},
    {"o_little_town_of_bethlehem", 85.3, 114, true},
    {"oh_susanna", 54.9, 146, false},
    {"old_macdonald_had_a_farm", 68.6, 118, false},
    {"oranges_and_lemons", 74.5, 140, false},
    {"pathetique_rondo", 85.2, 196, false},
    {"pavane", 46.8, 56, true},
    {"peter_and_the_wolf", 52.2, 105, false},
    {"piet_hein", 52.2, 130, false},
    {"pine_apple_rag", 70.9, 215, false},
    {"polly_put_the_kettle_on", 57.6, 153, false},
    {"pomp_and_circumstance", 57.1, 64, false},
    {"pop_goes_the_weasel", 60.0, 135, false},
    {"prelude_in_b_minor", 87.7, 128, true},
    {"queen_of_the_night", 67.0, 130, false},
    {"radetzky_march", 72.0, 179, false},
    {"red_river_valley", 57.6, 114, false},
    {"ride_of_the_valkyries", 45.0, 78, true},
    {"rock_of_ages", 72.0, 84, true},
    {"row_row_row_your_boat", 51.4, 108, false},
    {"sakura", 83.2, 100, true},
    {"santa_lucia", 72.0, 148, false},
    {"scarborough_fair", 57.6, 68, true},
    {"schubert_serenade", 72.0, 58, true},
    {"shell_be_coming_round_the_mountain", 66.3, 147, false},
    {"shenandoah", 48.8, 72, true},
    {"silent_night", 83.1, 92, true},
    {"simple_gifts", 76.8, 170, false},
    {"sing_a_song_of_sixpence", 71.1, 192, false},
    {"skip_to_my_lou", 55.3, 140, false},
    {"sobre_las_olas", 76.4, 120, false},
    {"solace", 70.5, 199, false},
    {"sonata_in_c_k545", 50.5, 96, false},
    {"spring", 73.4, 164, false},
    {"sugar_plum_fairy", 72.0, 181, false},
    {"sur_le_pont_d_avignon", 64.3, 198, false},
    {"surprise_symphony", 64.0, 108, false},
    {"swan_lake", 45.7, 70, false},
    {"swanee_river", 63.3, 82, true},
    {"swing_low_sweet_chariot", 64.0, 128, true},
    {"symphony_40", 46.1, 98, false},
    {"tarantella_napoletana", 72.0, 198, false},
    {"the_blue_bells_of_scotland", 62.6, 148, false},
    {"the_blue_danube", 68.3, 146, false},
    {"the_farmer_in_the_dell", 55.4, 96, false},
    {"the_first_noel", 84.7, 146, false},
    {"the_holly_and_the_ivy", 80.0, 177, false},
    {"the_irish_washerwoman", 50.5, 188, false},
    {"the_muffin_man", 68.6, 124, false},
    {"the_swan", 50.9, 59, true},
    {"the_trout", 63.2, 124, false},
    {"the_twelve_days_of_christmas", 63.8, 151, false},
    {"three_blind_mice", 48.0, 94, false},
    {"toreador_song", 46.2, 76, false},
    {"trepak", 51.4, 192, false},
    {"trumpet_tune", 80.0, 118, false},
    {"twinkle_twinkle", 83.1, 126, false},
    {"up_on_the_housetop", 68.6, 132, false},
    {"va_pensiero", 63.5, 76, true},
    {"venetian_boat_song", 84.8, 127, true},
    {"volga_boatmen", 54.0, 76, false},
    {"waltz_of_the_flowers", 57.6, 108, false},
    {"waltzing_matilda", 66.2, 164, false},
    {"water_music_hornpipe", 49.7, 106, false},
    {"we_three_kings", 80.0, 124, false},
    {"wedding_day_at_troldhaugen", 45.6, 113, true},
    {"wedding_march", 46.7, 64, false},
    {"what_a_friend_we_have_in_jesus", 46.8, 60, true},
    {"when_johnny_comes_marching_home", 49.7, 112, false},
    {"when_the_saints_go_marching_in", 53.3, 94, false},
    {"while_shepherds_watched_their_flocks", 80.0, 130, false},
    {"wild_horseman", 56.6, 97, false},
    {"wilhelmus", 49.2, 62, false},
    {"william_tell", 48.0, 180, false},
    {"yankee_doodle", 51.4, 165, false},
    {"zie_de_maan_schijnt_door_de_bomen", 49.7, 116, false},
};

// Runs `check` for every song of the table on all processors: the checks below render or replay each one
static void forEverySong(const std::function<void(const Expected&)>& check) {
    std::atomic<size_t> next{0};
    std::vector<std::thread> workers;
    for (unsigned i = 0; i < std::max(1u, std::thread::hardware_concurrency()); ++i) {
        workers.emplace_back([&] {
            for (size_t song; (song = next++) < std::size(kSongs);) check(kSongs[song]);
        });
    }
    for (std::thread& worker : workers) worker.join();
}

// The table names every song file, and no other
static void songTable_everySongFile_isListed() {
    std::set<std::string> files, listed;
    for (const auto& file : std::filesystem::directory_iterator(std::filesystem::path(ASSETS) / "songs")) {
        files.insert(file.path().stem().string());
    }
    for (const Expected& expected : kSongs) listed.insert(expected.name);
    CHECK(files == listed);
    CHECK(listed.size() == std::size(kSongs));
}

// Tiles at 0 s (column 0), 1 s (column 2) and 1.25 s (column 2)
static Song small() {
    return parseSong("# test\n0 0.5 60 1\n1 0.25 62 3\n1.25 0.25 64 3\n0 0.25 40 L\n");
}

static void parseSong_songText_givesTilesAndNotesThatPlayByThemselves() {
    const Song song = small();
    CHECK(song.tiles.size() == 3);
    CHECK(song.left.size() == 1);
    CHECK(song.tiles[1].column == 2);
    CHECK(song.pedal && song.gain == 0.6f);
    CHECK(parseSong("0 1 60 5").tiles.empty());
    CHECK(parseSong("0 1 sixty 1").tiles.empty());
    CHECK(parseSong("pedal maybe\n0 1 60 1").tiles.empty());
    CHECK(parseSong("gain 0.4\n0 1 60 1").tiles.empty());  // the level is not in the file
    CHECK(parseSong("0 1\n60 1 62 1\n").tiles.empty());    // a short line takes nothing from the next
    CHECK(parseSong("0 1 60.5 1\n").tiles.empty());
    CHECK(parseSong("pedal off\r\n\r\n# x\r\n0 1 60 1\r\n").tiles.size() == 1);

    const Song quiet = parseSong("pedal off\n0 1 60 1");
    CHECK(!quiet.pedal);
}

static void parseSong_notesAtOnce_areOneTile() {
    const Song song = parseSong("0 0.3 60 2\n0 2 72 2\n0 0.3 64 2\n0.5 3 65 3\n2 3 67 4\n");
    CHECK(song.tiles.size() == 3);
    CHECK(song.tiles[0].notes.size() == 3);
    CHECK(song.tiles[0].pitch == 72);
    CHECK(song.tiles[0].length == 0.5);             // up to the next tile
    CHECK(song.tiles[1].length == kMaxTileLength);  // and never longer
    CHECK(song.tiles[2].length == kMaxTileLength);
    CHECK(parseSong("0 1 60 1\n0 1 64 2\n").tiles.empty());  // two tiles at once
}

static void tap_inTime_hitsTheTile() {
    const Song song = small();
    Game game;
    CHECK(game.reset(&song));
    CHECK(game.tap(0, 0) == 0);
    CHECK(game.tap(2, 1.119) == 1);
    CHECK(std::fabs(game.hitTime(1) - 1.119) < 1e-6);
    CHECK(game.tap(2, 1.25) == 2);
    game.update(1.25 + Game::kTail - 0.01);
    CHECK(game.state().reason == Reason::None);
    game.update(1.25 + Game::kTail + 0.01);
    CHECK(game.state().reason == Reason::Finished);
    CHECK(game.state().next == 3);
}

// The first tile starts the song: until its tap nothing can go wrong, and then the tap's time is the tile's
static void tap_onTheFirstTile_startsAtAnyTime() {
    const Song song = small();
    for (const double at : {-100.0, 0.0, 100.0}) {
        Game game;
        game.reset(&song);
        game.update(100);
        CHECK(game.tap(1, at) == -1);
        CHECK(game.tap(2, at) == -1);
        CHECK(game.state().reason == Reason::None);
        CHECK(game.state().next == 0);
        CHECK(game.tap(0, at) == 0);
        CHECK(game.hitTime(0) == 0);
    }
    Game game;
    game.reset(&song);
    CHECK(game.stop());  // leaving before the first tap still ends the song
    CHECK(game.state().reason == Reason::Stopped);
    CHECK(game.tap(0, 0) == -1);
}

static Reason afterTap(int column, double time) {
    const Song song = small();
    Game game;
    game.reset(&song);
    game.tap(0, 0);
    CHECK(game.tap(column, time) == -1);
    CHECK(game.state().wrong == 1);
    return game.state().reason;
}

static void tap_mistake_endsTheSong() {
    CHECK(afterTap(2, 0.79) == Reason::TooEarly);
    CHECK(afterTap(2, 0.05) == Reason::TooEarly);  // a second tap on the same column
    CHECK(afterTap(1, 1.0) == Reason::WrongColumn);
    CHECK(afterTap(0, 0.05) == Reason::WrongColumn);
    CHECK(afterTap(2, 1.13) == Reason::TooLate);
    CHECK(afterTap(1, 1.13) == Reason::Missed);  // the tile was missed, whatever was tapped after it

    const Song song = small();
    Game game;
    game.reset(&song);
    game.tap(0, 0);
    game.update(1.0 + Game::kLate + Game::kGrace - 0.001);  // a tap made in time may still arrive
    CHECK(game.state().reason == Reason::None);
    game.update(1.0 + Game::kLate + Game::kGrace + 0.001);
    CHECK(game.state().reason == Reason::Missed);
    CHECK(game.state().wrong == 1);
    CHECK(game.tap(2, 1.1) == -1);  // the first decision stands
    CHECK(game.state().reason == Reason::Missed);
}

static void stop_duringASong_keepsTheResult() {
    const Song song = small();
    Game game;
    game.reset(&song);
    game.tap(0, 0);
    CHECK(game.stop());
    CHECK(game.state().reason == Reason::Stopped);
    CHECK(game.state().next == 1);
    CHECK(!game.stop());
    CHECK(game.tap(2, 1.0) == -1);  // it never goes on by itself
    game.update(10);
    CHECK(game.state().reason == Reason::Stopped);

    game.reset(&song);
    game.tap(0, 0);
    game.tap(2, 1);
    game.tap(2, 1.25);
    CHECK(game.stop());  // every tile was hit: leaving while the last note rings is a finished song
    CHECK(game.state().reason == Reason::Finished);
    CHECK(!game.reset(nullptr));
}

static void percentFor_almostAll_isRoundedDown() {
    CHECK(percentFor(185, 186) == 99);
    CHECK(percentFor(186, 186) == 100);
}

static void observe_driftingSoundChip_isFollowed() {
    constexpr int rate = 48000;
    constexpr int64_t second = 1'000'000'000;
    constexpr int64_t frameNs = second / 120;
    constexpr int64_t startNs = 5 * second;
    // The sound chip runs 100 parts in a million fast
    constexpr double real = rate * 1.0001;
    SongClock clock;
    clock.start(SongClock::originFrom(0, startNs, 0, rate), startNs);
    double previous = -1;
    for (int64_t now = startNs; now < startNs + 65 * second; now += frameNs) {
        if ((now - startNs) % (30 * frameNs) == 0) {
            const auto frame = static_cast<int64_t>(static_cast<double>(now - startNs) / 1e9 * real);
            clock.observe(SongClock::originFrom(frame, now, 0, rate));
        }
        clock.advance(now);
        CHECK(clock.at(now) >= previous);
        previous = clock.at(now);
    }
    const int64_t end = startNs + 65 * second;
    clock.advance(end);
    const double sound = static_cast<double>(end - startNs) / 1e9 * real / rate;
    CHECK(std::fabs(clock.at(end) - sound) < 1.0 / 120);

    // A jump of 50 ms is eased in, and song time never steps back
    SongClock jump;
    jump.start(0, 0);
    double last = 0;
    jump.observe(50'000'000);
    for (int64_t now = frameNs; now < 4 * second; now += frameNs) {
        jump.advance(now);
        CHECK(jump.at(now) > last);
        last = jump.at(now);
    }
    CHECK(std::fabs(jump.at(4 * second) - 3.95) < 0.001);
}

// A piano of one click, recorded at the mixer's own rate: each note is heard at the frame it starts
static Piano click() {
    Sample sample;
    sample.rate = 1000;
    sample.pitch = 60;
    sample.data = {16000, 0, 0, 0};
    Piano piano;
    piano.samples.push_back(sample);
    return piano;
}

static void render_atEverySpeed_notesThatPlayByThemselvesStartAtTheirFrame() {
    const Song song = loadSong("fur_elise");
    constexpr int rate = 1000, buffer = 96;
    constexpr int64_t startFrame = 250;
    const Piano piano = click();
    double last = 0;
    for (const Note& note : song.left) last = std::max(last, note.start);
    for (const double speed : {0.6, 1.0, 1.5}) {
        Mixer mixer;
        mixer.prepare(&piano, rate);
        mixer.startSong(&song, startFrame, speed);
        std::vector<float> out;
        std::vector<float> block(buffer);
        for (int64_t frame = 0; frame < startFrame + static_cast<int64_t>((last + 2) / speed * rate); frame += buffer) {
            mixer.render(block.data(), buffer, frame);
            out.insert(out.end(), block.begin(), block.end());
        }
        std::set<int64_t> expected, heard;
        for (const Note& note : song.left) expected.insert(startFrame + std::llround(note.start * rate / speed));
        // Pitch shifting stretches the click over a few frames: count where each sound begins
        for (size_t i = 0; i < out.size(); ++i) {
            if (out[i] != 0 && (i == 0 || out[i - 1] == 0)) heard.insert(static_cast<int64_t>(i));
        }
        CHECK(expected.size() > 80);
        for (const int64_t frame : expected) CHECK(heard.count(frame) == 1);
    }
}

static SongTile tileOf(std::vector<int> pitches) {
    SongTile tile{0, 0.25, 0, 0, {}};
    for (const int pitch : pitches) tile.notes.push_back({0, 0.25, pitch});
    return tile;
}

static void render_tapThenStop_soundsAndFades() {
    Piano piano;
    Sample sample;
    sample.rate = 1000;
    sample.pitch = 60;
    sample.data.assign(20000, 8000);
    piano.samples.push_back(sample);
    Mixer mixer;
    mixer.prepare(&piano, 1000);
    std::vector<float> block(100);
    const SongTile one = tileOf({60});
    mixer.tap(one, 42);
    mixer.render(block.data(), 100, 500);
    CHECK(block[0] != 0);
    Started started{};
    CHECK(mixer.popStarted(started));
    CHECK(started.frame == 500 && started.tapNs == 42);
    mixer.stop();
    mixer.render(block.data(), 100, 600);
    CHECK(block[0] > block[50] && block[50] > 0);  // it fades
    mixer.render(block.data(), 100, 700);
    CHECK(block[99] == 0);
    for (int i = 0; i < 100; ++i) mixer.tap(one, 0);
    mixer.render(block.data(), 100, 800);
    for (const float value : block) CHECK(std::fabs(value) < 1);
}

static void render_tapOnAChord_playsEveryNote() {
    const Piano piano = click();
    Mixer mixer;
    mixer.prepare(&piano, 1000);
    std::vector<float> block(96);
    const SongTile chord = tileOf({60, 64, 67});
    mixer.tap(chord, 7);
    mixer.render(block.data(), 96, 0);
    CHECK(block[0] > 2 * 0.6f * 16000 / 32768);  // three notes at once, not one
    Started started{};
    CHECK(mixer.popStarted(started));
    CHECK(!mixer.popStarted(started));  // one tap, one delay measured
}

// Listening: no tap and no game, and every note of the song sounds at its own time
static void render_songAlone_playsTilesAtTheirFrameAndEnds() {
    const Piano piano = click();
    const Song song = small();
    Mixer mixer;
    mixer.prepare(&piano, 1000);
    CHECK(!mixer.listening());
    mixer.startSong(&song, 250, 1.0, SongMode::Listen);
    CHECK(mixer.listening());
    std::vector<float> out;
    std::vector<float> block(96);
    for (int64_t frame = 0; frame < 3000; frame += 96) {
        mixer.render(block.data(), 96, frame);
        out.insert(out.end(), block.begin(), block.end());
        if (frame + 96 <= 1500) CHECK(mixer.listening());  // the last note is still to come
    }
    for (const size_t frame : {250, 1250, 1500}) CHECK(out[frame - 1] == 0 && out[frame] != 0);
    for (size_t i = 0; i < 250; ++i) CHECK(out[i] == 0);
    CHECK(!mixer.listening());

    mixer.startSong(&song, 3200, 1.0, SongMode::Listen);
    mixer.stop();
    CHECK(!mixer.listening());
    mixer.startSong(&song, 3200);  // a game
    CHECK(!mixer.listening());
}

static void render_mistake_playsNoneOfTheTile() {
    const Piano piano = click();
    Mixer mixer;
    mixer.prepare(&piano, 1000);
    const Song song = small();
    Game game;
    game.reset(&song);
    // As the app does: only a tile that was hit goes to the mixer
    game.tap(0, 0);
    const int tile = game.tap(3, 1.0);
    if (tile >= 0) mixer.tap(song.tiles[static_cast<size_t>(tile)], 7);
    std::vector<float> block(96);
    mixer.render(block.data(), 96, 0);
    for (const float value : block) CHECK(value == 0);
}

// Every song file is what the design says, and never asks for impossible taps
static void parseSong_everySong_asksNoImpossibleTap() {
    for (const Expected& expected : kSongs) {
        const char* name = expected.name;
        const Song song = loadSong(name);
        CHECK_SONG(song.tiles.size() == expected.tiles, name);
        CHECK_SONG(song.pedal == expected.pedal, name);
        if (song.tiles.empty()) continue;
        double last = 0;
        for (const Note& note : song.left) last = std::max(last, note.start);
        // The song ends kTail after the last tile, or later while a long one is held: nothing starts later
        const SongTile& back = song.tiles.back();
        const double held = back.isLong ? back.full + Game::kRingOut : 0;
        CHECK_SONG(last <= back.start + std::max(Game::kTail, held) + 1e-4, name);
        // As long as the table says: up to where the last note ends
        double end = 0;
        for (const Note& note : song.left) end = std::max(end, note.start + note.length);
        for (const SongTile& tile : song.tiles) {
            for (const Note& note : tile.notes) end = std::max(end, note.start + note.length);
        }
        CHECK_SONG(std::fabs(end - expected.length) < 1, name);
        for (const SongTile& tile : song.tiles) {
            CHECK_SONG(tile.length > 0 && tile.length <= kMaxTileLength, name);
        }
        for (size_t i = 1; i < song.tiles.size(); ++i) {
            const SongTile& before = song.tiles[i - 1];
            const SongTile& tile = song.tiles[i];
            CHECK_SONG(tile.start - before.start >= 0.25 - 1e-9, name);
            CHECK_SONG(tile.start - before.start <= 4, name);
            CHECK_SONG(tile.pitch == before.pitch || tile.column != before.column, name);
            CHECK_SONG(before.start + before.length <= tile.start + 1e-9, name);
        }
    }
}

// The whole song through the mixer at every speed, every tile tapped on time: the limiter rarely bends the
// sound, and no note is cut off to make room
static void render_everySong_atEverySpeed_staysClean() {
    const Piano& piano = realPiano();
    CHECK(piano.samples.size() == 26);
    if (piano.samples.empty()) return;
    constexpr int rate = 48000, block = 96;
    forEverySong([&](const Expected& expected) {
        const Song song = loadSong(expected.name);
        if (song.tiles.empty()) return;  // the test above fails on it
        double last = song.tiles.back().start;
        for (const Note& note : song.left) last = std::max(last, note.start);
        for (const double speed : std::set<double>{0.6, 1.0, 1.5, song.top}) {
            Mixer mixer;
            mixer.prepare(&piano, rate);
            mixer.startSong(&song, 0, speed);
            std::vector<float> part(block);
            size_t bent = 0, total = 0, tile = 0;
            int most = 0;
            for (int64_t frame = 0; frame < static_cast<int64_t>((last + 4) / speed * rate); frame += block) {
                while (tile < song.tiles.size() &&
                       std::llround(song.tiles[tile].start * rate / speed) < frame + block) {
                    mixer.autoTap(song.tiles[tile++]);
                }
                mixer.render(part.data(), block, frame);
                most = std::max(most, mixer.sounding());
                for (const float value : part) bent += std::fabs(value) > 0.7f;
                total += block;
            }
            const double share = 100.0 * static_cast<double>(bent) / static_cast<double>(total);
            std::printf("%-24s %3.0f%% %.2f%% of the samples bent, at most %d notes\n", expected.name, speed * 100,
                        share, most);
            CHECK_SONG(share <= 0.5, expected.name);
            CHECK_SONG(mixer.cutOff() == 0, expected.name);
        }
    });
}

// Every song renders at about the same loudness at 100% speed, measured on the rendered audio: the whole
// song and its loudest 3 s each stay within 2 dB from the softest to the loudest song
static void render_everySong_equalLoudness_staysWithin2Db() {
    constexpr int rate = 48000, block = 96;
    const auto meanSquare = [](const float* data, size_t count) {
        double sum = 0;
        for (size_t i = 0; i < count; ++i) sum += static_cast<double>(data[i]) * data[i];
        return count ? sum / static_cast<double>(count) : 0.0;
    };
    std::vector<double> wholes, peaks;
    std::mutex both;
    forEverySong([&](const Expected& expected) {
        const Song song = loadSong(expected.name);
        if (song.tiles.empty()) return;
        const double end = loudness().soundingEnd(song);
        Mixer mixer;
        mixer.prepare(&realPiano(), rate);
        mixer.startSong(&song, 0, 1.0, SongMode::Automatic);
        std::vector<float> out;
        std::vector<float> part(block);
        const int64_t frames = std::llround(end * rate);
        for (int64_t frame = 0; frame < frames; frame += block) {
            mixer.render(part.data(), block, frame);
            out.insert(out.end(), part.begin(), part.end());
        }
        out.resize(static_cast<size_t>(frames));
        const double whole = 10.0 * std::log10(meanSquare(out.data(), out.size()) + 1e-12);
        const size_t window = std::min(static_cast<size_t>(kPeakSeconds * rate), out.size());
        const size_t step = static_cast<size_t>(kPeakStep * rate);
        double peak = 0;
        for (size_t start = 0; start + window <= out.size(); start += step)
            peak = std::max(peak, meanSquare(out.data() + start, window));
        const double peakDb = 10.0 * std::log10(peak + 1e-12);
        std::printf("%-24s gain %.3f  whole %6.2f dB  loudest 3 s %6.2f dB\n", expected.name, song.gain, whole,
                    peakDb);
        const std::lock_guard lock(both);
        wholes.push_back(whole);
        peaks.push_back(peakDb);
    });
    const auto spread = [](const std::vector<double>& values) {
        const auto [low, high] = std::minmax_element(values.begin(), values.end());
        return *high - *low;
    };
    const double wholeSpread = spread(wholes), peakSpread = spread(peaks);
    std::printf("whole-song spread %.2f dB, loudest 3 s spread %.2f dB (limit 2)\n", wholeSpread, peakSpread);
    CHECK(wholeSpread <= 2.0);
    CHECK(peakSpread <= 2.0);
}

static void soundStart_leadingSilence_isSkipped() {
    CHECK(soundStart({0, 0, 3, 1000, 5}) == 3);
    CHECK(soundStart({0, 0}) == 2);
}

// The piano files come in no fixed order, and a song's level follows the recording picked
static void nearest_twoRecordingsAsFar_picksTheLowerInAnyOrder() {
    for (const auto& [first, second] : {std::pair{35, 39}, std::pair{39, 35}}) {
        Piano piano;
        piano.samples = {{{}, 48000, first}, {{}, 48000, second}};
        CHECK(piano.nearest(37)->pitch == 35);
        CHECK(piano.nearest(38)->pitch == 39);
    }
}

// A recording cut into its sound at either end would click there
static void addSample_soundAtBothEnds_rampsFromAndToSilence() {
    Piano piano;
    const std::vector<int16_t> data(100, 8000);
    addSample(piano, 60, 1000, data.data(), data.size());
    const std::vector<int16_t>& kept = piano.samples.front().data;
    CHECK(kept.size() == 100);
    CHECK(kept.front() == 0 && kept.back() == 0);
    CHECK(kept[1] == 8000 && kept[79] == 8000);  // 1 ms in, 20 ms out
    CHECK(kept[90] > 0 && kept[90] < 8000);
    addSample(piano, 61, 48000, data.data(), 3);  // shorter than its ramps
    CHECK(piano.samples.back().data.size() == 3);
}

// At every speed a tap counts from 200 ms before its tile to 120 ms after it in real time, and not outside that
static void tap_atEverySpeed_counts200msEarlyTo120msLateReal() {
    const Song song = small();
    for (const double speed : {0.6, 1.0, 1.5}) {
        const double early = 0.2 * speed, late = 0.12 * speed;  // real seconds, in song seconds
        // The second tile, at 1 s in column 2: the first one takes a tap at any time
        const auto started = [&song, speed](Game& game) {
            CHECK(game.reset(&song, speed));
            CHECK(game.tap(0, 0) == 0);
        };
        Game insideEarly, insideLate, outsideEarly, outsideLate;
        started(insideEarly);
        CHECK(insideEarly.tap(2, 1 - early + 0.001) == 1);
        started(insideLate);
        CHECK(insideLate.tap(2, 1 + late - 0.001) == 1);
        started(outsideEarly);
        CHECK(outsideEarly.tap(2, 1 - early - 0.001) == -1);
        CHECK(outsideEarly.state().reason == Reason::TooEarly);
        started(outsideLate);
        CHECK(outsideLate.tap(2, 1 + late + 0.001) == -1);
        CHECK(outsideLate.state().reason == Reason::TooLate);
        // A missed tile is seen after the late window plus the grace, in real time too
        Game missed;
        started(missed);
        missed.update(1 + (Game::kLate + Game::kGrace) * speed - 0.001);
        CHECK(missed.state().reason == Reason::None);
        missed.update(1 + (Game::kLate + Game::kGrace) * speed + 0.001);
        CHECK(missed.state().reason == Reason::Missed);
    }
}

// Stars and the best result are the same at every speed: the same taps give the same hits
static void play_atEverySpeed_sameHitsAndStars() {
    const Song song = small();
    for (const double speed : {0.6, 1.0, 1.5}) {
        Game game;
        CHECK(game.reset(&song, speed));
        for (const SongTile& tile : song.tiles) CHECK(game.tap(tile.column, tile.start) >= 0);
        game.update(song.tiles.back().start + Game::kTail * speed + 0.01);
        CHECK(game.state().reason == Reason::Finished);
        CHECK(game.state().next == game.total());
        CHECK(percentFor(game.state().next, game.total()) == 100);
    }
}

// The timing offset moves the tiles and the check of the taps together, and never reaches the mixer:
// a note that plays by itself keeps its sound frame
static void clock_withAnOffset_movesTilesAndTapsButNotTheSound() {
    constexpr int64_t second = 1'000'000'000;
    const double speed = 1.5;
    const int64_t offset = 250'000'000;  // 250 ms: the sound comes later than the app thinks
    const Song song = parseSong("0 0.25 60 1\n1 0.25 60 1\n");
    SongClock clock;
    clock.start(5 * second, 5 * second, speed);
    // The app reads the clock at (now - offset): the tile touches the line offset later in real time
    const int64_t touchNs = 5 * second + offset + static_cast<int64_t>(1.0 / speed * second);
    CHECK(std::fabs(clock.at(touchNs - offset) - 1.0) < 1e-9);
    Game game;
    CHECK(game.reset(&song, speed));
    CHECK(game.tap(0, 0) == 0);
    CHECK(game.tap(0, clock.at(touchNs - offset)) == 1);
    // At the moment the tile would touch without the offset, the tap is too early by the offset
    Game early;
    CHECK(early.reset(&song, speed));
    CHECK(early.tap(0, 0) == 0);
    CHECK(early.tap(0, clock.at(touchNs - 2 * offset)) == -1);
    CHECK(early.state().reason == Reason::TooEarly);

    // The mixer never sees the offset: the tile's note starts at its own frame
    const Piano piano = click();
    constexpr int rate = 1000;
    const int64_t startFrame = 250;
    Mixer mixer;
    mixer.prepare(&piano, rate);
    mixer.startSong(&song, startFrame, speed, SongMode::Automatic);
    std::vector<float> out;
    std::vector<float> block(96);
    for (int64_t frame = 0; frame < startFrame + static_cast<int64_t>(2.0 / speed * rate); frame += 96) {
        mixer.render(block.data(), 96, frame);
        out.insert(out.end(), block.begin(), block.end());
    }
    const int64_t heard = startFrame + std::llround(1.0 * rate / speed);
    CHECK(out[heard - 1] == 0 && out[heard] != 0);
}

// A song that waits for its first tap: silent until then, and from the block that takes the tap every note
// keeps its time from that tap, at every speed, in Bluetooth mode too. The first note starts as every
// tapped note does
static void render_startedByATap_runsFromTheTapsBlock() {
    const Piano piano = click();
    constexpr int rate = 1000, buffer = 96;
    constexpr int64_t second = 1'000'000'000;
    // All at the pitch of the click, so each note is one frame of sound
    const Song song = parseSong("0.4 0.25 60 1\n1.4 0.25 60 3\n2.4 0.25 60 L\n");
    for (const double speed : {0.6, 1.0, 1.5}) {
        for (const SongMode mode : {SongMode::Play, SongMode::Automatic}) {
            Mixer mixer;
            mixer.prepare(&piano, rate);
            mixer.startSong(&song, Mixer::kAtFirstTap, speed, mode);
            std::vector<float> out;
            std::vector<float> block(buffer);
            const auto renderTo = [&](size_t frames) {
                while (out.size() < frames) {
                    mixer.render(block.data(), buffer, static_cast<int64_t>(out.size()));
                    out.insert(out.end(), block.begin(), block.end());
                }
            };
            renderTo(4800);
            CHECK(mixer.startFrame() == Mixer::kAtFirstTap);
            const auto tapped = static_cast<int64_t>(out.size());
            mixer.tap(song.tiles[0], 7);
            renderTo(out.size() + 4800);

            const int64_t start = mixer.startFrame();
            CHECK(start == tapped - std::llround(0.4 * rate / speed));
            std::vector<int64_t> heard;
            for (size_t i = 0; i < out.size(); ++i) {
                if (out[i] != 0) heard.push_back(static_cast<int64_t>(i));
            }
            std::vector<int64_t> expected{tapped};
            // Bluetooth mode plays the second tile by itself, and the first one not a second time
            if (mode == SongMode::Automatic) expected.push_back(start + std::llround(1.4 * rate / speed));
            expected.push_back(start + std::llround(2.4 * rate / speed));
            CHECK(heard == expected);
            CHECK(mode != SongMode::Automatic || out[static_cast<size_t>(tapped)] < 0.6f * 16000 / 32768 * 1.5f);
            Started started{};
            CHECK(mixer.popStarted(started) && started.frame == tapped);

            // The clock from that frame: the first tile is on the line as its note is heard, and the second
            // one reaches it exactly its own time later
            SongClock clock;
            const int64_t heardNs = 10 * second;
            clock.start(SongClock::originFrom(tapped, heardNs, start, rate), heardNs, speed);
            CHECK(std::fabs(clock.at(heardNs) - 0.4) < 1e-3);
            CHECK(std::fabs(clock.at(heardNs + std::llround(1.0 / speed * second)) - 1.4) < 1e-3);
        }
    }
    // Stopped before the first tap: the song never starts
    Mixer mixer;
    mixer.prepare(&piano, rate);
    mixer.startSong(&song, Mixer::kAtFirstTap);
    std::vector<float> block(buffer);
    mixer.render(block.data(), buffer, 0);
    mixer.stop();
    mixer.render(block.data(), buffer, buffer);
    mixer.tap(song.tiles[0], 7);
    mixer.render(block.data(), buffer, 2 * buffer);
    CHECK(mixer.startFrame() == Mixer::kAtFirstTap);
}

// A first tap still waiting when the stream closes does not start the next song
static void prepare_tapLeftOver_nextSongStillWaits() {
    const Piano piano = click();
    const Song song = small();
    Mixer mixer;
    mixer.prepare(&piano, 1000);
    std::vector<float> block(96);
    mixer.startSong(&song, Mixer::kAtFirstTap);
    mixer.render(block.data(), 96, 0);
    mixer.tap(song.tiles[0], 7);
    mixer.stop();
    mixer.prepare(&piano, 1000);
    mixer.startSong(&song, Mixer::kAtFirstTap);
    mixer.render(block.data(), 96, 0);
    CHECK(mixer.startFrame() == Mixer::kAtFirstTap);
}

// In Bluetooth mode the mixer plays every note, also the tiles', without a tap, and is not a listen
static void render_automatic_playsEveryNoteWithoutATap() {
    const Piano piano = click();
    const Song song = small();
    Mixer mixer;
    mixer.prepare(&piano, 1000);
    mixer.startSong(&song, 250, 1.0, SongMode::Automatic);
    CHECK(!mixer.listening());
    std::vector<float> out;
    std::vector<float> block(96);
    for (int64_t frame = 0; frame < 3000; frame += 96) {
        mixer.render(block.data(), 96, frame);
        out.insert(out.end(), block.begin(), block.end());
    }
    for (const size_t frame : {250, 1250, 1500}) CHECK(out[frame - 1] == 0 && out[frame] != 0);
    CHECK(!mixer.listening());
}

static void parseSong_longNoteAndTopSpeed_areKept() {
    const Song song = parseSong("top 150\n0 2 60 1\n3 0.999 62 3\n4 5 64 2\n4.5 0.25 64 2\n");
    CHECK(song.top == 1.5);
    CHECK(song.tiles.size() == 4);
    CHECK(song.tiles[0].isLong && song.tiles[0].full == 2 && song.tiles[0].length == kMaxTileLength);
    CHECK(!song.tiles[1].isLong);
    CHECK(!song.tiles[2].isLong && song.tiles[2].full == 0.5);  // it ends where the next tile starts
    CHECK(small().top == 2.0);
    CHECK(parseSong("top 99\n0 1 60 1").tiles.empty());
    CHECK(parseSong("top 201\n0 1 60 1").tiles.empty());

    // The long notes of the song files, and their top speeds
    const std::map<std::string, size_t> longNotes = {
        {"ode_to_joy", 10}, {"gymnopedie_1", 18}, {"clair_de_lune", 34}, {"traumerei", 29}, {"fur_elise", 7}};
    const std::map<int, const char*> slower = {
        {150, "fur_elise mountain_king rondo_alla_turca rondo_alla_turca_every early_one_morning easy_winners "
              "la_cucaracha la_donna_e_mobile o_du_lieber_augustin polly_put_the_kettle_on queen_of_the_night "
              "radetzky_march shell_be_coming_round_the_mountain shenandoah skip_to_my_lou sonatina_in_c spring "
              "sugar_plum_fairy trepak when_johnny_comes_marching_home william_tell fantasia_in_d_minor "
              "invention_no_13 moment_musical_no_3 pathetique_rondo joy_to_the_world"},
        {160, "arabesque maple_leaf_rag alouette camptown_races can_can el_choclo fifth_symphony haenschen_klein "
              "hava_nagila jolly_old_saint_nicholas piet_hein red_river_valley invention_no_8"},
        {170, "minute_waltz carol_of_the_bells lang_zal_hij_leven sing_a_song_of_sixpence the_blue_bells_of_scotland "
              "the_irish_washerwoman three_blind_mice waltzing_matilda nocturne_in_e_flat pine_apple_rag"},
        {180, "boccherini_minuet bolero hot_cross_buns la_paloma row_row_row_your_boat sur_le_pont_d_avignon "
              "the_twelve_days_of_christmas zie_de_maan_schijnt_door_de_bomen merck_toch_hoe_sterck"},
        {190, "alle_meine_entchen badinerie humoresque_no_7 jingle_bells largo_al_factotum lavenders_blue "
              "oh_susanna old_macdonald_had_a_farm simple_gifts toreador_song up_on_the_housetop "
              "yankee_doodle"}};
    std::map<std::string, double> tops;
    for (const auto& [percent, names] : slower) {
        std::istringstream words(names);
        for (std::string name; words >> name;) tops[name] = percent / 100.0;
    }
    for (const Expected& expected : kSongs) {
        const Song file = loadSong(expected.name);
        CHECK_SONG(file.top == (tops.count(expected.name) ? tops.at(expected.name) : 2.0), expected.name);
        size_t found = 0;
        for (size_t i = 0; i < file.tiles.size(); ++i) {
            const SongTile& tile = file.tiles[i];
            found += tile.isLong;
            CHECK_SONG(tile.length <= std::min(tile.full, kMaxTileLength), expected.name);
            if (i + 1 < file.tiles.size()) {
                CHECK_SONG(tile.start + tile.full <= file.tiles[i + 1].start + 1e-9, expected.name);
            }
        }
        if (longNotes.count(expected.name)) CHECK_SONG(found == longNotes.at(expected.name), expected.name);
    }
}

// A tile to hold from 1 s, or from 0.6 s when it is 1.5 times the song's median tile
static void parseSong_tileLongForItsSong_isOneToHold() {
    // Tiles of 0.3, 0.3, 0.3, 0.599 and 0.6 s: the usual one is 0.3 s
    const Song quick = parseSong("0 0.3 60 1\n1 0.3 62 2\n2 0.3 64 3\n3 0.599 65 4\n4 0.6 67 1\n");
    CHECK(!quick.tiles[0].isLong && !quick.tiles[3].isLong && quick.tiles[4].isLong);
    // Tiles of 0.5, 0.5, 0.5, 0.74 and 0.75 s: the usual one is 0.5 s
    const Song slow = parseSong("0 0.5 60 1\n1 0.5 62 2\n2 0.5 64 3\n3 0.74 65 4\n4 0.75 67 1\n");
    CHECK(!slow.tiles[3].isLong && slow.tiles[4].isLong);
    // Every tile 1 s: none is 1.5 times the usual one, all are to hold
    const Song even = parseSong("0 1 60 1\n2 1 62 2\n");
    CHECK(even.tiles[0].isLong && even.tiles[1].isLong);
    // With an even count the usual one is between the two in the middle: 0.3 and 0.5 give 0.4
    const Song between = parseSong("0 0.3 60 1\n1 0.3 62 2\n2 0.5 64 3\n3 0.6 65 4\n");
    CHECK(between.tiles[3].isLong && !between.tiles[2].isLong);
}

static void burstsToKeep_grownBuffer_isKeptFrom2To4() {
    CHECK(burstsToKeep(2, 384, 192) == 2);  // never grew
    CHECK(burstsToKeep(2, 576, 192) == 3);
    CHECK(burstsToKeep(2, 400, 192) == 3);  // a part of a burst counts
    CHECK(burstsToKeep(2, 1920, 192) == 4);
    CHECK(burstsToKeep(3, 384, 192) == 3);  // never back down
    CHECK(burstsToKeep(1, 0, 0) == 2 && burstsToKeep(9, 0, 0) == 4);
}

static void dropouts_first5_areNamedByTheirPlace() {
    Dropouts dropouts;
    dropouts.start(3);  // the stream's count before the song
    dropouts.see(3, 10);
    CHECK(dropouts.places().empty());
    dropouts.see(4, 12);
    dropouts.see(6, 40);
    dropouts.see(20, 90);
    CHECK(dropouts.places() == " at 12% 40% 40% 90% 90%");
    dropouts.start(20);
    CHECK(dropouts.places().empty());
}

// A long tile at 0 s, one at 2 s after a short one, and a long last one at 6 s
static Song held() {
    return parseSong("0 1.5 60 1\n2 2 62 3\n5 0.25 64 2\n6 2 65 4\n");
}

// At every speed a long tile counts once the finger stayed down until 0.3 s real before its end
static void lift_atEverySpeed_countsFrom300msBeforeTheEnd() {
    const Song song = held();
    for (const double speed : {0.8, 1.0, 1.25, 2.0}) {
        const double enough = 4 - Game::kLetGo * speed;  // the second tile ends at 4 s
        for (const double at : {enough - 0.001, enough + 0.001}) {
            Game game;
            CHECK(game.reset(&song, speed, true));
            CHECK(game.tap(0, 0, 3) == 0);
            CHECK(game.state().held && game.state().hits() == 0);
            CHECK(!game.lift(3, 1.5));  // held to its end
            CHECK(game.tap(2, 2, 7) == 1);
            CHECK(!game.lift(3, 2.5));  // another finger changes nothing
            CHECK(game.state().held && game.state().hits() == 1);
            const bool early = at < enough;
            CHECK(game.lift(7, at) == early);
            CHECK(game.state().reason == (early ? Reason::LetGo : Reason::None));
            CHECK(game.state().wrong == (early ? 1 : -1));
            CHECK(game.state().hits() == (early ? 1 : 2));
        }
    }
    // Off, one tap is enough
    Game game;
    CHECK(game.reset(&song));
    CHECK(game.tap(0, 0, 3) == 0);
    CHECK(!game.state().held && game.state().hits() == 1);
    CHECK(!game.lift(3, 0.1));
    CHECK(game.state().reason == Reason::None);
}

// Holding longer is never a mistake, the song waits for a last long note, and leaving during it does not
// finish the song
static void update_heldTiles_countAndEndTheSong() {
    const Song song = held();
    const auto playedToTheLast = [&song](Game& game) {
        CHECK(game.reset(&song, 1.0, true));
        CHECK(game.tap(0, 0, 0) == 0);
        game.update(1.5 - Game::kLetGo + 0.001);
        CHECK(game.state().held);  // a lift made in time may still arrive
        game.update(1.5 - Game::kLetGo + Game::kGrace + 0.001);
        CHECK(!game.state().held && game.state().hits() == 1);
        CHECK(game.tap(2, 2, 0) == 1);
        CHECK(game.tap(1, 5, 0) == 2);  // the finger that never lifted: the held tile was done
        CHECK(game.tap(3, 6, 0) == 3);
    };
    Game kept;
    playedToTheLast(kept);
    kept.update(8);
    CHECK(kept.state().reason == Reason::None);
    CHECK(kept.state().hits() == 4);
    kept.update(8 + Game::kRingOut + 0.001);
    CHECK(kept.state().reason == Reason::Finished);

    Game left;
    playedToTheLast(left);
    CHECK(left.stop());
    CHECK(left.state().reason == Reason::Stopped && left.state().hits() == 3);
    Game done;
    playedToTheLast(done);
    done.update(7.9);
    CHECK(done.stop());
    CHECK(done.state().reason == Reason::Finished && done.state().hits() == 4);
}

// With a timing offset the lift is judged on the same clock as the taps
static void lift_withAnOffset_usesTheSameClockAsATap() {
    constexpr int64_t second = 1'000'000'000, offset = 250'000'000;
    const Song song = held();
    SongClock clock;
    clock.start(5 * second, 5 * second);
    const int64_t releaseNs = 5 * second + offset + static_cast<int64_t>(1.201 * second);  // just in the last 0.3 s
    Game game;
    CHECK(game.reset(&song, {}, true));
    CHECK(game.tap(0, 0, 0) == 0);
    CHECK(!game.lift(0, clock.atWithOffset(releaseNs, offset)));
    CHECK(game.state().reason == Reason::None);
    // The offset counts: a release earlier by the offset is before the last 0.3 s
    Game early;
    CHECK(early.reset(&song, {}, true));
    CHECK(early.tap(0, 0, 0) == 0);
    CHECK(early.lift(0, clock.atWithOffset(releaseNs - offset, offset)));
    CHECK(early.state().reason == Reason::LetGo);
}

static void tempo_risingSpeed_runsEvenlyInRealTime() {
    const Tempo tempo(1.0, 1.15, 60);
    CHECK(tempo.speedAt(0) == 1.0);
    CHECK(tempo.speedAt(60) == 1.15 && tempo.speedAt(100) == 1.15);
    CHECK(tempo.songAt(-2) == -2);
    const double ramp = tempo.realAt(60);
    CHECK(std::fabs(ramp - 2 * 60 / 2.15) < 1e-9);
    for (double real = 0; real < ramp + 10; real += 0.5) {
        CHECK(std::fabs(tempo.realAt(tempo.songAt(real)) - real) < 1e-9);
        // The speed gains as much in each second
        const double speed = (tempo.songAt(real + 1e-4) - tempo.songAt(real - 1e-4)) / 2e-4;
        const double expected = real < ramp ? 1.0 + 0.15 * std::max(0.0, real) / ramp : 1.15;
        CHECK(std::fabs(speed - expected) < 1e-4);
    }
    CHECK(Tempo(1.0, 1.15, 0).speedAt(5) == 1.0);
}

// While the speed rises, a note that plays by itself starts within 1 frame of its place, and a tap counts
// within the same real time as at a steady speed
static void speedUp_notesAndTaps_staySynchronous() {
    const Piano piano = click();
    constexpr int rate = 1000;
    const Song song = parseSong("0 0.25 60 1\n10 0.25 60 3\n20 0.25 60 1\n30 0.25 60 3\n");
    const Tempo tempo(0.8, 0.95, 30);
    Mixer mixer;
    mixer.prepare(&piano, rate);
    mixer.startSong(&song, 100, tempo, SongMode::Automatic);
    std::vector<float> out;
    std::vector<float> block(96);
    for (int64_t frame = 0; frame < 40 * rate; frame += 96) {
        mixer.render(block.data(), 96, frame);
        out.insert(out.end(), block.begin(), block.end());
    }
    std::vector<int64_t> heard;
    for (size_t i = 0; i < out.size(); ++i) {
        if (out[i] != 0) heard.push_back(static_cast<int64_t>(i));
    }
    CHECK(heard.size() == song.tiles.size());
    for (size_t i = 0; i < heard.size() && i < song.tiles.size(); ++i) {
        const auto place = 100 + std::llround(tempo.realAt(song.tiles[i].start) * rate);
        CHECK(std::llabs(heard[i] - place) <= 1);
    }

    for (const double real : {-Game::kEarly - 0.001, -Game::kEarly + 0.001, Game::kLate - 0.001, Game::kLate + 0.001}) {
        Game game;
        CHECK(game.reset(&song, tempo));
        CHECK(game.tap(0, 0) == 0);
        const double at = tempo.songAt(tempo.realAt(10) + real);
        CHECK((game.tap(2, at) == 1) == (real > -Game::kEarly && real < Game::kLate));
    }
}

// A light over a colour, as the renderer blends it, and the step in relative luminance it makes
static double lightStep(uint32_t under, double alpha) {
    const auto luminance = [under](double share) {
        const auto linear = [under, share](int shift) {
            const double value = (share * (kLightRgb >> shift & 255) + (1 - share) * (under >> shift & 255)) / 255;
            return value <= 0.04045 ? value / 12.92 : std::pow((value + 0.055) / 1.055, 2.4);
        };
        return 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0);
    };
    return luminance(alpha) - luminance(0);
}

// The lights of a tap and of a held tile stay under the step in brightness that counts as a flash, over the
// red line and over the lightest and darkest of the field
static void lights_overTheField_stayUnderAFlash() {
    for (const uint32_t under : {0xA82844u, 0x6A1A2Cu, 0x252B29u, 0x090C0Bu}) {
        CHECK(lightStep(under, kSparkAlpha) < 0.1);
    }
    for (const uint32_t under : {0x252B29u, 0x090C0Bu}) CHECK(lightStep(under, kBeamAlpha) < 0.1);
    // Over a white tile the tap light darkens by more than 0.1. That is no flash: the darker side stays over 0.8
    CHECK(1 + lightStep(0xFFFFFFu, kSparkAlpha) >= 0.8);
}

// The flash count (WCAG 2.3.1) over a song at a speed, as the test below counts it. A flash is two opposite changes
// of relative luminance of at least 0.1, the darker under 0.8; the limit is 5.4 cm², here in dp of column
// height. Every tap is exactly in time; with `fades` off a hit tile does not fade (less motion).
struct FlashResult {
    int height;   // the most dp of column height flashing more than 3 times in the same second
    double most;  // the most flashes a second anywhere
};

static FlashResult flashes(const Song& song, int line, double speed, bool fades, bool hold) {
    constexpr int FPS = 60;
    constexpr double PIXELS = 464, GAP = 12, FADE = 0.55;
    constexpr int TOP = 128, BOTTOM = 844, POINT = 12;
    constexpr double DARK = 0.01, WHITE = 0.9;
    constexpr double GOLD = 0.6;  // a held tile, at its darkest
    constexpr int POINTS = (BOTTOM - TOP) / POINT + 1;  // range(TOP, BOTTOM, POINT) in Python
    struct Series {
        double extreme = DARK;
        int way = 0;
        std::vector<int> changes;
    };
    Series series[4][POINTS];
    double lit[POINTS];  // the background of a lit column at each point
    for (int point = 0; point < POINTS; ++point) {
        const auto y = static_cast<float>(TOP + point * POINT);
        lit[point] = DARK + lightStep(0x141A18, beamAlpha(y / BOTTOM));
    }
    const double end = song.tiles.back().start + 1;
    // Each column's tiles in song order, and the first that may still show: looking at all of them is slow
    std::vector<const SongTile*> inColumn[4];
    for (const SongTile& tile : song.tiles) inColumn[tile.column].push_back(&tile);
    size_t first[4] = {};
    for (int frame = static_cast<int>(-0.75 / speed * FPS); frame < static_cast<int>(end / speed * FPS); ++frame) {
        const double now = frame / static_cast<double>(FPS) * speed;
        for (int column = 0; column < 4; ++column) {
            // The tiles of this column near now, as (top, bottom, share that shows, colour), in song order
            struct Span {
                double top, bottom, share, white;
            };
            Span shown[32];
            int count = 0;
            bool beam = false;  // the column of a held tile is lit
            const std::vector<const SongTile*>& tiles = inColumn[column];
            size_t& live = first[column];
            while (live < tiles.size() &&
                   tiles[live]->start + std::max(tiles[live]->full, tiles[live]->length) <= now - 2) {
                ++live;
            }
            for (size_t i = live; i < tiles.size() && tiles[i]->start - now < 1.5; ++i) {
                const SongTile& tile = *tiles[i];
                const bool holds = hold && tile.isLong;
                const double length = holds ? tile.full : tile.length;
                if (!(tile.start + length - now > -2)) continue;
                const double bottom = line - (tile.start - now) * PIXELS;
                const double from = holds ? tile.start + length : tile.start;  // when it starts to fade
                const double alpha = fades && now > from ? std::max(0.0, 1 - (now - from) / FADE) : 1.0;
                const bool gold = holds && now >= tile.start;
                if (gold && fades && now < from) beam = true;
                if (count < 32) {
                    const double share = std::pow(alpha, 2.2);
                    shown[count++] = {bottom - length * PIXELS + GAP, bottom, share, gold ? GOLD : WHITE};
                }
            }
            // Tile by tile, a later one over an earlier one: only the points it covers
            double lights[POINTS];
            for (int point = 0; point < POINTS; ++point) lights[point] = beam ? lit[point] : DARK;
            for (int i = 0; i < count; ++i) {
                const auto from = static_cast<int>(std::max(0.0, std::ceil((shown[i].top - TOP) / POINT)));
                for (int point = from; point < POINTS && TOP + point * POINT < shown[i].bottom; ++point) {
                    const double ground = beam ? lit[point] : DARK;
                    lights[point] = ground + (shown[i].white - ground) * shown[i].share;
                }
            }
            for (int point = 0; point < POINTS; ++point) {
                const double light = lights[point];
                Series& s = series[column][point];
                const double difference = light - s.extreme;
                if ((std::fabs(difference) >= 0.1 && (light > s.extreme) != (s.way > 0)) ||
                    (s.way == 0 && difference >= 0.1)) {
                    const bool up = light > s.extreme;
                    s.changes.push_back(frame);
                    s.way = up ? 1 : -1;
                    s.extreme = light;
                } else if (s.way != 0 && difference * s.way > 0) {
                    s.extreme = light;
                }
            }
        }
    }
    FlashResult result{0, 0};
    std::map<int, int> frames;
    for (auto& column : series) {
        for (Series& s : column) {
            const std::vector<int>& times = s.changes;
            for (size_t i = 0; i < times.size(); ++i) {
                int within = 0;
                for (size_t j = i; j < times.size() && times[j] < times[i] + FPS; ++j) ++within;
                result.most = std::max(result.most, static_cast<double>(within));
            }
            std::set<int> seconds;
            for (size_t i = 0; i + 6 < times.size(); ++i) {
                if (times[i + 6] < times[i] + FPS) {  // 7 changes: more than 3 flashes
                    for (int frame = times[i + 6]; frame < times[i] + FPS; ++frame) seconds.insert(frame);
                }
            }
            for (const int frame : seconds) frames[frame] += POINT;
        }
    }
    for (const auto& [frame, height] : frames) result.height = std::max(result.height, height);
    result.most /= 2;
    return result;
}

struct SongFlashes {
    int worst;  // the most flashing height at any speed, line and setting
    int over;   // the lowest speed that passes the limit, 0 for none
};

static SongFlashes songFlashes(const Song& song, double limit) {
    // The red line on a screen 844 dp high at each height from Lowest to High, as `LineHeight` in Settings.kt
    constexpr int kLines[] = {667, 625, 580, 540, 490};
    bool anyLong = false;
    for (const SongTile& tile : song.tiles) anyLong = anyLong || tile.isLong;
    const int top = static_cast<int>(std::lround(song.top * 100));
    SongFlashes all{0, 0};
    for (const int line : kLines) {
        // Each 5%: the rounds and Speed-up also play at speeds between the steps of 10
        for (int percent = 60; percent <= top; percent += 5) {
            for (const bool fades : {true, false}) {
                for (const bool hold : {false, true}) {
                    if (hold && !anyLong) continue;  // the same screen
                    const FlashResult result = flashes(song, line, percent / 100.0, fades, hold);
                    all.worst = std::max(all.worst, result.height);
                    if (result.height > limit && (all.over == 0 || percent < all.over)) all.over = percent;
                }
            }
        }
    }
    return all;
}

// No song flashes more than 3 times a second over more than 5.4 cm² (WCAG 2.3.1), at any speed up to its top,
// with the red line at each of its heights, with long notes held and not
static void flashes_everySong_atEverySpeed_staysUnderTheLimit() {
    const double limit = 5.4 / (0.0163 * 0.0163) / 97.5;  // dp of column height on a phone 6.4 cm wide
    forEverySong([&](const Expected& expected) {
        const Song song = loadSong(expected.name);
        if (song.tiles.empty()) return;
        const SongFlashes result = songFlashes(song, limit);
        CHECK_SONG(result.over == 0, expected.name);
        std::printf("%-24s most flashing height %d dp (limit %.0f) up to %d%%\n", expected.name, result.worst, limit,
                    static_cast<int>(std::lround(song.top * 100)));
        if (result.over) std::printf("%-24s over the limit from %d%%\n", expected.name, result.over);
    });
}

// A right and a wrong finger at once: the tap and the stop wait for the same block, and the note must fade
static void render_tapAndStopInOneBlock_fadesTheNote() {
    Piano piano;
    Sample sample;
    sample.rate = 1000;
    sample.pitch = 60;
    sample.data.assign(20000, 8000);
    piano.samples.push_back(sample);
    Mixer mixer;
    mixer.prepare(&piano, 1000);
    const SongTile one = tileOf({60});
    mixer.tap(one, 42);
    mixer.stop();
    std::vector<float> block(100);
    mixer.render(block.data(), 100, 0);
    mixer.render(block.data(), 100, 100);
    CHECK(mixer.sounding() == 0);
}

// The Timing screen is left just as its next note is scheduled: nothing sounds. A start after a stop plays
static void render_startAndStopInOneBlock_keepsTheOrder() {
    Piano piano;
    Sample sample;
    sample.rate = 1000;
    sample.pitch = 60;
    sample.data.assign(20000, 8000);
    piano.samples.push_back(sample);
    Mixer mixer;
    mixer.prepare(&piano, 1000);
    Song song;
    song.tiles.push_back(tileOf({60}));
    std::vector<float> block(500);
    mixer.startSong(&song, 300, 1.0, SongMode::Automatic);
    mixer.stop();
    mixer.render(block.data(), 500, 0);
    CHECK(mixer.sounding() == 0);
    mixer.stop();
    mixer.startSong(&song, 800, 1.0, SongMode::Automatic);
    mixer.render(block.data(), 500, 500);
    CHECK(mixer.sounding() == 1);
}

// A measurement is taken at once while song time stays below `stillUntil`, else it eases in
static void snap_belowStillUntil_takesTheMeasurementAtOnce() {
    constexpr int64_t second = 1'000'000'000, delay = 200'000'000;
    constexpr double still = 0;  // the first tile's time: the tiles stand until then
    const int64_t origin = 5 * second;
    SongClock clock;
    clock.start(origin, 3 * second);  // song time -2 now, as the tiles stand still
    clock.observe(origin + delay);
    clock.snap(3 * second + second / 2, still);
    CHECK(std::fabs(clock.at(origin + delay)) < 1e-9);

    // Once the tiles move, a measurement only eases in
    clock.observe(origin + 2 * delay);
    clock.snap(origin + delay, still);
    CHECK(std::fabs(clock.at(origin + delay)) < 1e-9);

    // A measurement that would put the tiles past the still point eases in too
    SongClock early;
    early.start(origin, 3 * second);
    early.observe(origin - 2 * second);
    early.snap(3 * second + second / 2, still);
    CHECK(std::fabs(early.at(origin)) < 1e-9);
}

static void positionPlausible_positionThatCannotBeRight_isRefused() {
    constexpr int rate = 48000;
    constexpr int64_t now = 100'000'000'000;
    // A position `seconds` behind the 60 s of sound handed over, stamped 5 ms ago
    const auto behind = [](double seconds) {
        constexpr int64_t written = 60 * rate, age = 5'000'000;
        const auto position = written - static_cast<int64_t>((seconds + age / 1e9) * rate);
        return soundBehindMs(position, now - age, now, written, rate);
    };
    CHECK(std::fabs(behind(0.008) - 8) < 0.1);
    CHECK(positionPlausible(behind(0.008)));
    CHECK(positionPlausible(behind(0.5)));  // Bluetooth
    CHECK(!positionPlausible(behind(60)));  // counted from 0 again
    CHECK(!positionPlausible(behind(1.1)));
    CHECK(positionPlausible(behind(-0.05)));
    CHECK(!positionPlausible(behind(-0.2)));
}

// Two songs in a row on the rules and the clock, joined as in app.cpp: from `wrongFrom` s into the first, every
// position counts 60 s too low. The tiles must keep moving with the music, and a tap in time must count
static void tiles_withWrongPositions_keepMovingWithTheMusic() {
    constexpr int rate = 48000;
    constexpr int64_t ms = 1'000'000, second = 1000 * ms, frame = 8 * ms, delay = 10 * ms;
    const Song song = loadSong("ride_of_the_valkyries");
    const double first = song.tiles.front().start;
    static Game game;
    for (const double wrongFrom : {0.0, 4.0}) {
        const int64_t streamStart = 1000 * second;
        int64_t now = streamStart + 60 * second;
        const int64_t wrongAt = now + std::llround(wrongFrom * 1e9);
        const auto written = [&](int64_t at) { return (at - streamStart) * rate / second; };
        for (int round = 0; round < 2; ++round) {
            game.reset(&song, {}, false);
            CHECK(game.tap(song.tiles.front().column, first) == 0);
            const int64_t tapAt = now;
            const int64_t startFrame = written(tapAt);
            // What Audio::timestamp gives: nothing for a position that cannot be right
            const auto origin = [&](int64_t at, int64_t& out) {
                const int64_t position = written(at - delay) - (at >= wrongAt ? 60 * rate : 0);
                if (!positionPlausible(soundBehindMs(position, at, at, written(at), rate))) return false;
                out = SongClock::originFrom(position, at, startFrame, rate);
                return true;
            };
            SongClock clock;
            int64_t start = SongClock::originFrom(written(tapAt), tapAt, startFrame, rate);
            bool timed = origin(tapAt, start);
            clock.start(start, tapAt);
            double previous = first;
            for (; now < tapAt + 10 * second; now += frame) {
                const bool untimed = !timed;
                int64_t measured = 0;
                if ((now - tapAt) % (256 * ms) == 0 && origin(now, measured)) {
                    clock.observe(measured);
                    timed = true;
                }
                clock.snap(now, untimed ? 1e9 : first);
                clock.advance(now);
                const double shown = std::max(first, clock.at(now));
                CHECK(shown >= previous);
                // With the music: not behind it by more than the speaker's delay and a frame
                CHECK(std::fabs(shown - std::max(first, static_cast<double>(now - tapAt) / 1e9)) < 0.02);
                previous = shown;
            }
            const SongTile& next = song.tiles[1];
            CHECK(game.tap(next.column, clock.at(tapAt + std::llround(next.start * 1e9))) == 1);
        }
    }
}

struct FakeEnv {};
// Stands in for the Java machine: counts what a thread does
struct FakeVm {
    bool attached = false;
    int attaches = 0, detaches = 0;
    FakeEnv env;
    int GetEnv(void** out, int) {
        if (!attached) return -2;  // JNI_EDETACHED
        *out = &env;
        return 0;
    }
    int AttachCurrentThread(FakeEnv** out, void*) {
        attached = true;
        ++attaches;
        *out = &env;
        return 0;
    }
    int DetachCurrentThread() {
        attached = false;
        ++detaches;
        return 0;
    }
};

static void withJavaThread_unattachedThread_isDetachedAfterTheCall() {
    int calls = 0;
    FakeVm fresh;
    withJavaThread<FakeEnv>(fresh, 1, [&](FakeEnv*) { ++calls; });
    CHECK(fresh.attaches == 1 && fresh.detaches == 1 && !fresh.attached);

    FakeVm own;  // a thread Java already knows stays attached
    own.attached = true;
    withJavaThread<FakeEnv>(own, 1, [&](FakeEnv*) { ++calls; });
    CHECK(own.attaches == 0 && own.detaches == 0 && own.attached);
    CHECK(calls == 2);
}

int main() {
    render_tapAndStopInOneBlock_fadesTheNote();
    render_startAndStopInOneBlock_keepsTheOrder();
    snap_belowStillUntil_takesTheMeasurementAtOnce();
    positionPlausible_positionThatCannotBeRight_isRefused();
    tiles_withWrongPositions_keepMovingWithTheMusic();
    withJavaThread_unattachedThread_isDetachedAfterTheCall();
    parseSong_songText_givesTilesAndNotesThatPlayByThemselves();
    parseSong_notesAtOnce_areOneTile();
    tap_inTime_hitsTheTile();
    tap_onTheFirstTile_startsAtAnyTime();
    prepare_tapLeftOver_nextSongStillWaits();
    render_startedByATap_runsFromTheTapsBlock();
    tap_mistake_endsTheSong();
    stop_duringASong_keepsTheResult();
    percentFor_almostAll_isRoundedDown();
    observe_driftingSoundChip_isFollowed();
    render_atEverySpeed_notesThatPlayByThemselvesStartAtTheirFrame();
    render_tapThenStop_soundsAndFades();
    render_tapOnAChord_playsEveryNote();
    render_songAlone_playsTilesAtTheirFrameAndEnds();
    render_mistake_playsNoneOfTheTile();
    songTable_everySongFile_isListed();
    parseSong_everySong_asksNoImpossibleTap();
    render_everySong_atEverySpeed_staysClean();
    render_everySong_equalLoudness_staysWithin2Db();
    soundStart_leadingSilence_isSkipped();
    nearest_twoRecordingsAsFar_picksTheLowerInAnyOrder();
    tap_atEverySpeed_counts200msEarlyTo120msLateReal();
    addSample_soundAtBothEnds_rampsFromAndToSilence();
    play_atEverySpeed_sameHitsAndStars();
    clock_withAnOffset_movesTilesAndTapsButNotTheSound();
    render_automatic_playsEveryNoteWithoutATap();
    flashes_everySong_atEverySpeed_staysUnderTheLimit();
    parseSong_longNoteAndTopSpeed_areKept();
    parseSong_tileLongForItsSong_isOneToHold();
    burstsToKeep_grownBuffer_isKeptFrom2To4();
    dropouts_first5_areNamedByTheirPlace();
    lift_atEverySpeed_countsFrom300msBeforeTheEnd();
    update_heldTiles_countAndEndTheSong();
    lift_withAnOffset_usesTheSameClockAsATap();
    tempo_risingSpeed_runsEvenlyInRealTime();
    speedUp_notesAndTaps_staySynchronous();
    lights_overTheField_stayUnderAFlash();
    std::printf(failures ? "%d checks failed\n" : "All checks passed\n", failures.load());
    return failures ? 1 : 0;
}
