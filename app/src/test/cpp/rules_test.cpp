// The game rules, song clock, mixer and song files, run as a normal program
#include <cmath>
#include <cstdio>
#include <filesystem>
#include <fstream>
#include <set>
#include <sstream>

#include "core/clock.h"
#include "core/game.h"
#include "core/mixer.h"
#include "piano_files.h"

using namespace musikeys;

static int failures = 0;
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

static Song loadSong(const std::string& name) {
    std::ifstream file(std::filesystem::path(ASSETS) / "songs" / (name + ".txt"), std::ios::binary);
    std::stringstream text;
    text << file.rdbuf();
    return parseSong(text.str());
}

// What every song file must hold: length in seconds, tiles, and whether the pedal is on
struct Expected {
    const char* name;
    double length;
    size_t tiles;
    bool pedal;
    float gain;
};

static constexpr Expected kSongs[] = {
    {"ode_to_joy", 65.5, 94, false, 0.4f},
    {"minuet_in_g", 60.0, 126, false, 0.55f},
    {"prelude_in_c", 72.7, 115, true, 0.6f},
    {"fur_elise", 65.0, 186, true, 0.6f},
    {"gymnopedie_1", 82.9, 70, true, 0.5f},
    {"the_entertainer", 71.2, 170, false, 0.35f},
    {"mountain_king", 87.9, 241, false, 0.45f},
    {"rondo_alla_turca", 64.0, 235, false, 0.35f},
    {"clair_de_lune", 78.0, 86, true, 0.5f},
    {"prelude_in_c_every", 80.0, 229, true, 0.6f},
    {"rondo_alla_turca_every", 64.0, 142, false, 0.35f},
    {"lullaby", 80.0, 102, true, 0.45f},
    {"canon_in_d", 69.5, 115, false, 0.4f},
    {"traumerei", 80.8, 121, true, 0.4f},
    {"prelude_in_e_minor", 85.8, 74, true, 0.35f},
    {"waltz_in_a_flat", 72.8, 163, true, 0.3f},
};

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
    CHECK(parseSong("gain 2\n0 1 60 1").tiles.empty());

    const Song quiet = parseSong("pedal off\ngain 0.4\n0 1 60 1");
    CHECK(!quiet.pedal && quiet.gain == 0.4f);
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
    CHECK(game.tap(0, -0.9) == -1);  // before the tiles move: ignored
    CHECK(game.state().reason == Reason::None);
    CHECK(game.tap(0, -0.119) == 0);
    CHECK(std::fabs(game.hitTime(0) + 0.119) < 1e-6);
    CHECK(game.tap(2, 1.119) == 1);
    CHECK(game.tap(2, 1.25) == 2);
    game.update(1.25 + Game::kTail - 0.01);
    CHECK(game.state().reason == Reason::None);
    game.update(1.25 + Game::kTail + 0.01);
    CHECK(game.state().reason == Reason::Finished);
    CHECK(game.state().next == 3);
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
    CHECK(afterTap(2, 0.87) == Reason::TooEarly);
    CHECK(afterTap(2, 0.05) == Reason::TooEarly);  // a second tap on the same column
    CHECK(afterTap(1, 1.0) == Reason::WrongColumn);
    CHECK(afterTap(0, 0.05) == Reason::WrongColumn);
    CHECK(afterTap(2, 1.13) == Reason::TooLate);
    CHECK(afterTap(1, 1.13) == Reason::Missed);  // the tile was missed, whatever was tapped after it

    const Song song = small();
    Game game;
    game.reset(&song);
    game.update(Game::kWindow + Game::kGrace - 0.001);  // a tap made in time may still arrive
    CHECK(game.state().reason == Reason::None);
    game.update(Game::kWindow + Game::kGrace + 0.001);
    CHECK(game.state().reason == Reason::Missed);
    CHECK(game.state().wrong == 0);
    CHECK(game.tap(0, 0.1) == -1);  // the first decision stands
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

static void render_notesThatPlayByThemselves_startAtTheirFrame() {
    const Song song = loadSong("fur_elise");
    constexpr int rate = 1000, buffer = 96;
    constexpr int64_t startFrame = 250;
    const Piano piano = click();
    Mixer mixer;
    mixer.prepare(&piano, rate);
    mixer.startSong(&song, startFrame);
    std::vector<float> out;
    std::vector<float> block(buffer);
    for (int64_t frame = 0; frame < startFrame + 70 * rate; frame += buffer) {
        mixer.render(block.data(), buffer, frame);
        out.insert(out.end(), block.begin(), block.end());
    }
    std::set<int64_t> expected, heard;
    for (const Note& note : song.left) expected.insert(startFrame + std::llround(note.start * rate));
    // Pitch shifting stretches the click over a few frames: count where each sound begins
    for (size_t i = 0; i < out.size(); ++i) {
        if (out[i] != 0 && (i == 0 || out[i - 1] == 0)) heard.insert(static_cast<int64_t>(i));
    }
    CHECK(expected.size() > 100);
    for (const int64_t frame : expected) CHECK(heard.count(frame) == 1);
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
    mixer.startSong(&song, 250, true);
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

    mixer.startSong(&song, 3200, true);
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
    const int tile = game.tap(3, 0);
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
        CHECK_SONG(song.gain == expected.gain, name);
        if (song.tiles.empty()) continue;
        double last = 0;
        for (const Note& note : song.left) last = std::max(last, note.start);
        // The song ends kTail after the last tile: nothing starts later
        CHECK_SONG(last <= song.tiles.back().start + Game::kTail, name);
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

// The whole song through the mixer, every tile tapped on time: the limiter rarely bends the sound, and no
// note is cut off to make room
static void render_everySong_staysClean() {
    const Piano piano = loadPiano(std::filesystem::path(ASSETS) / "piano");
    CHECK(piano.samples.size() == 26);
    if (piano.samples.empty()) return;
    constexpr int rate = 48000, block = 96;
    for (const Expected& expected : kSongs) {
        const Song song = loadSong(expected.name);
        if (song.tiles.empty()) continue;
        Mixer mixer;
        mixer.prepare(&piano, rate);
        mixer.startSong(&song, 0);
        std::vector<float> part(block);
        size_t bent = 0, total = 0, tile = 0;
        int most = 0;
        double last = song.tiles.back().start;
        for (const Note& note : song.left) last = std::max(last, note.start);
        for (int64_t frame = 0; frame < static_cast<int64_t>((last + 4) * rate); frame += block) {
            while (tile < song.tiles.size() && std::llround(song.tiles[tile].start * rate) < frame + block) {
                mixer.autoTap(song.tiles[tile++]);
            }
            mixer.render(part.data(), block, frame);
            most = std::max(most, mixer.sounding());
            for (const float value : part) bent += std::fabs(value) > 0.7f;
            total += block;
        }
        const double share = 100.0 * static_cast<double>(bent) / static_cast<double>(total);
        std::printf("%-24s %.2f%% of the samples bent, at most %d notes\n", expected.name, share, most);
        CHECK_SONG(share <= 0.5, expected.name);
        CHECK_SONG(mixer.cutOff() == 0, expected.name);
    }
}

static void soundStart_leadingSilence_isSkipped() {
    CHECK(soundStart({0, 0, 3, 1000, 5}) == 3);
    CHECK(soundStart({0, 0}) == 2);
}

int main() {
    parseSong_songText_givesTilesAndNotesThatPlayByThemselves();
    parseSong_notesAtOnce_areOneTile();
    tap_inTime_hitsTheTile();
    tap_mistake_endsTheSong();
    stop_duringASong_keepsTheResult();
    percentFor_almostAll_isRoundedDown();
    observe_driftingSoundChip_isFollowed();
    render_notesThatPlayByThemselves_startAtTheirFrame();
    render_tapThenStop_soundsAndFades();
    render_tapOnAChord_playsEveryNote();
    render_songAlone_playsTilesAtTheirFrameAndEnds();
    render_mistake_playsNoneOfTheTile();
    parseSong_everySong_asksNoImpossibleTap();
    render_everySong_staysClean();
    soundStart_leadingSilence_isSkipped();
    std::printf(failures ? "%d checks failed\n" : "All checks passed\n", failures);
    return failures ? 1 : 0;
}
