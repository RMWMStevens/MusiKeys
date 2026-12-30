// The game rules, song clock, mixer and song files, run as a normal program
#include <atomic>
#include <cmath>
#include <complex>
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

// What every song file must hold: length in seconds, tiles, whether the pedal is on, and the top speed
struct Expected {
    const char* name;
    double length;
    size_t tiles;
    bool pedal;
    int top;
};

static constexpr Expected kSongs[] = {
#include "song_table.h"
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

// A key both hands strike at once sounds once: in every song file a pitch starts once at each moment
static void parseSong_everySongFile_hasNoPitchTwiceAtOneStart() {
    for (const auto& file : std::filesystem::directory_iterator(std::filesystem::path(ASSETS) / "songs")) {
        const std::string name = file.path().stem().string();
        const Song song = loadSong(name);
        std::set<std::pair<double, int>> heard;
        const auto check = [&](const Note& note) {
            CHECK_SONG(heard.insert({note.start, note.pitch}).second, name.c_str());
        };
        for (const SongTile& tile : song.tiles) {
            for (const Note& note : tile.notes) check(note);
        }
        for (const Note& note : song.left) check(note);
    }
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

// A piano of one long, even sound
static Piano steady() {
    Sample sample;
    sample.rate = 1000;
    sample.pitch = 60;
    sample.data.assign(20000, 8000);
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
    const Piano piano = steady();
    Mixer mixer;
    mixer.prepare(&piano, 1000);
    std::vector<float> block(100);
    const SongTile one = tileOf({60});
    mixer.tap(one, 42);
    mixer.render(block.data(), 100, 500);
    const auto delay = static_cast<size_t>(mixer.delay());
    CHECK(block[delay] != 0);
    Started started{};
    CHECK(mixer.popStarted(started));
    CHECK(started.frame == 500 + mixer.delay() && started.tapNs == 42);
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
    CHECK(block[static_cast<size_t>(mixer.delay())] > 2 * 0.6f * 16000 / 32768);  // three notes at once, not one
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
            CHECK_SONG(tile.start - before.start >= 0.15 - 1e-9, name);
            CHECK_SONG(tile.start - before.start <= 4, name);
            CHECK_SONG(tile.pitch == before.pitch || tile.column != before.column, name);
            CHECK_SONG(before.start + before.length <= tile.start + 1e-9, name);
        }
    }
}

// The energy above 4 kHz of 1024 frames at 48 kHz, through a Hann window
static double energyAbove4k(const float* frames) {
    constexpr int size = 1024, from = 4000 * size / 48000 + 1;
    const double turn = 2 * std::acos(-1.0) / size;
    std::complex<double> bins[size];
    for (int i = 0; i < size; ++i) {
        int reversed = 0;
        for (int bit = 1, mirror = size / 2; bit < size; bit <<= 1, mirror >>= 1) {
            if (i & bit) reversed |= mirror;
        }
        bins[reversed] = frames[i] * (0.5 - 0.5 * std::cos(turn * i));
    }
    for (int half = 1; half < size; half *= 2) {
        const auto step = std::polar(1.0, -turn * (size / 2 / half));
        for (int start = 0; start < size; start += 2 * half) {
            std::complex<double> twist = 1;
            for (int i = start; i < start + half; ++i, twist *= step) {
                const auto other = bins[i + half] * twist;
                bins[i + half] = bins[i] - other;
                bins[i] += other;
            }
        }
    }
    double sum = 0;
    for (int i = from; i <= size / 2; ++i) sum += std::norm(bins[i]);
    return sum;
}

// The whole song through the mixer at every speed, every tile tapped on time: no sample passes the limiter's
// ceiling and no note is cut off to make room. At 100% the limiter also adds no noise: where the sound would
// have passed 0.7, there is at most 0.5 dB more above 4 kHz than without it
static void render_everySong_atEverySpeed_staysClean() {
    const Piano& piano = realPiano();
    CHECK(piano.samples.size() == 26);
    if (piano.samples.empty()) return;
    constexpr int rate = 48000, block = 96, window = 1024;
    // So quiet that the limiter leaves it alone; a power of 2, so it scales back exactly
    constexpr float quieter = 16;
    forEverySong([&](const Expected& expected) {
        const Song song = loadSong(expected.name);
        if (song.tiles.empty()) return;  // the test above fails on it
        Song quiet = song;
        quiet.gain /= quieter;
        double last = song.tiles.back().start;
        for (const Note& note : song.left) last = std::max(last, note.start);
        for (const double speed : std::set<double>{0.6, 1.0, 1.5, song.top}) {
            const auto play = [&](const Song& played, int& most, int& cutOff) {
                Mixer mixer;
                mixer.prepare(&piano, rate);
                mixer.startSong(&played, 0, speed);
                std::vector<float> out, part(block);
                size_t tile = 0;
                for (int64_t frame = 0; frame < static_cast<int64_t>((last + 4) / speed * rate); frame += block) {
                    while (tile < played.tiles.size() &&
                           std::llround(played.tiles[tile].start * rate / speed) < frame + block) {
                        mixer.autoTap(played.tiles[tile++]);
                    }
                    mixer.render(part.data(), block, frame);
                    most = std::max(most, mixer.sounding());
                    out.insert(out.end(), part.begin(), part.end());
                }
                cutOff = mixer.cutOff();
                return out;
            };
            int most = 0, cutOff = 0;
            const std::vector<float> out = play(song, most, cutOff);
            float peak = 0;
            for (const float value : out) peak = std::max(peak, std::fabs(value));
            CHECK_SONG(peak <= Limiter::kCeiling + 1e-6f, expected.name);
            CHECK_SONG(cutOff == 0, expected.name);
            if (speed != 1.0) continue;
            std::vector<float> unlimited = play(quiet, most, cutOff);
            for (float& value : unlimited) value *= quieter;
            double added = -100;
            int loud = 0;
            for (size_t at = 0; at + window <= out.size(); at += window) {
                float top = 0;
                for (size_t i = at; i < at + window; ++i) top = std::max(top, std::fabs(unlimited[i]));
                if (top <= 0.7f) continue;
                ++loud;
                const double more = 10 * std::log10(energyAbove4k(&out[at]) / energyAbove4k(&unlimited[at]));
                added = std::max(added, more);
            }
            std::printf("%-24s peak %.3f, at most %d notes, %d loud windows, %.2f dB added above 4 kHz\n",
                        expected.name, peak, most, loud, loud ? added : 0.0);
            CHECK_SONG(added <= 0.5, expected.name);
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
    std::printf("whole-song spread %.3f dB, loudest 3 s spread %.3f dB (limit 2)\n", wholeSpread, peakSpread);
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
    // The app reads the clock with atWithOffset, as at a tap: the tile touches the line offset later in real time
    const int64_t touchNs = 5 * second + offset + static_cast<int64_t>(1.0 / speed * second);
    CHECK(std::fabs(clock.atWithOffset(touchNs, offset) - 1.0) < 1e-9);
    Game game;
    CHECK(game.reset(&song, speed));
    CHECK(game.tap(0, 0) == 0);
    CHECK(game.tap(0, clock.atWithOffset(touchNs, offset)) == 1);
    // At the moment the tile would touch without the offset, the tap is too early by the offset
    Game early;
    CHECK(early.reset(&song, speed));
    CHECK(early.tap(0, 0) == 0);
    CHECK(early.tap(0, clock.atWithOffset(touchNs - offset, offset)) == -1);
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

            // The tap's block comes out the limiter's delay later
            const int64_t sounds = tapped + mixer.delay();
            const int64_t start = mixer.startFrame();
            CHECK(start == sounds - std::llround(0.4 * rate / speed));
            std::vector<int64_t> heard;
            for (size_t i = 0; i < out.size(); ++i) {
                if (out[i] != 0) heard.push_back(static_cast<int64_t>(i));
            }
            std::vector<int64_t> expected{sounds};
            // Bluetooth mode plays the second tile by itself, and the first one not a second time
            if (mode == SongMode::Automatic) expected.push_back(start + std::llround(1.4 * rate / speed));
            expected.push_back(start + std::llround(2.4 * rate / speed));
            CHECK(heard == expected);
            CHECK(mode != SongMode::Automatic || out[static_cast<size_t>(sounds)] < 0.6f * 16000 / 32768 * 1.5f);
            Started started{};
            CHECK(mixer.popStarted(started) && started.frame == sounds);

            // The clock from that frame: the first tile is on the line as its note is heard, and the second
            // one reaches it exactly its own time later
            SongClock clock;
            const int64_t heardNs = 10 * second;
            clock.start(SongClock::originFrom(sounds, heardNs, start, rate), heardNs, speed);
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
    const Song song = parseSong("top 150\n0 2 60 1\n3 0.499 62 3\n4 5 64 2\n4.25 0.25 64 2\n");
    CHECK(song.top == 1.5);
    CHECK(song.tiles.size() == 4);
    CHECK(song.tiles[0].isLong && song.tiles[0].full == 2 && song.tiles[0].length == kMaxTileLength);
    CHECK(!song.tiles[1].isLong);
    CHECK(!song.tiles[2].isLong && song.tiles[2].full == 0.25);  // it ends where the next tile starts
    CHECK(small().top == 2.0);
    CHECK(parseSong("top 99\n0 1 60 1").tiles.empty());
    CHECK(parseSong("top 201\n0 1 60 1").tiles.empty());

    // The long notes of the song files, and their top speeds
    const std::map<std::string, size_t> longNotes = {
        {"ode_to_joy", 10}, {"gymnopedie_1", 18}, {"clair_de_lune", 36}, {"traumerei", 29}, {"fur_elise", 32},
        {"bridal_chorus", 50}};
    size_t all = 0;
    for (const Expected& expected : kSongs) {
        const Song file = loadSong(expected.name);
        CHECK_SONG(file.top == expected.top / 100.0, expected.name);
        size_t found = 0;
        for (size_t i = 0; i < file.tiles.size(); ++i) {
            const SongTile& tile = file.tiles[i];
            found += tile.isLong;
            CHECK_SONG(tile.length <= std::min(tile.full, kMaxTileLength), expected.name);
            if (i + 1 < file.tiles.size()) {
                CHECK_SONG(tile.start + tile.full <= file.tiles[i + 1].start + 1e-9, expected.name);
            }
        }
        if (longNotes.count(expected.name)) {
            std::printf("%-24s %zu of %zu tiles to hold\n", expected.name, found, file.tiles.size());
            CHECK_SONG(found == longNotes.at(expected.name), expected.name);
        }
        all += found;
    }
    std::printf("All songs: %zu tiles to hold\n", all);
    CHECK(all == 7872);
}

// A tile to hold from 1 s, or from 0.5 s when it is 1.5 times the song's quick tile
static void parseSong_tileLongForItsSong_isOneToHold() {
    // Tiles of 0.3, 0.3, 0.3, 0.499 and 0.5 s: the quick one is 0.3 s, and nothing under 0.5 s is held
    const Song quick = parseSong("0 0.3 60 1\n1 0.3 62 2\n2 0.3 64 3\n3 0.499 65 4\n4 0.5 67 1\n");
    CHECK(!quick.tiles[0].isLong && !quick.tiles[3].isLong && quick.tiles[4].isLong);
    // Tiles of 0.4, 0.4, 0.599, 0.6 and 0.7 s: the quick one is 0.4 s, not the usual 0.599 s
    const Song slow = parseSong("0 0.4 60 1\n1 0.4 62 2\n2 0.599 64 3\n3 0.6 65 4\n4 0.7 67 1\n");
    CHECK(!slow.tiles[2].isLong && slow.tiles[3].isLong && slow.tiles[4].isLong);
    // Every tile 1 s: none is 1.5 times the quick one, all are to hold
    const Song even = parseSong("0 1 60 1\n2 1 62 2\n");
    CHECK(even.tiles[0].isLong && even.tiles[1].isLong);
    // Of 4 tiles the quick one is the shortest: its place (4 - 1) / 4 is rounded down
    const Song four = parseSong("0 0.3 60 1\n1 0.5 62 2\n2 0.5 64 3\n3 0.5 65 4\n");
    CHECK(!four.tiles[0].isLong && four.tiles[1].isLong);
}

static void burstsToKeep_grownBuffer_isKeptFrom4To8() {
    CHECK(burstsToKeep(4, 768, 192) == 4);  // never grew
    CHECK(burstsToKeep(4, 960, 192) == 5);
    CHECK(burstsToKeep(4, 800, 192) == 5);  // a part of a burst counts
    CHECK(burstsToKeep(4, 3840, 192) == 8);
    CHECK(burstsToKeep(6, 768, 192) == 6);  // never back down
    CHECK(burstsToKeep(2, 2, 1) == 4);      // a size stored before the buffer started at 4
    CHECK(burstsToKeep(1, 0, 0) == 4 && burstsToKeep(9, 0, 0) == 8);
}

// Quiet sound comes out as it went in, the look-ahead later, and none of it is lost: not the end of a song,
// of a stop or of Listen
static void limiter_quietSound_comesOutWholeAndLater() {
    Limiter limiter;
    limiter.prepare(48000);
    CHECK(limiter.delay() == 72);  // 1.5 ms
    for (int i = 0; i < 500; ++i) {
        const float out = limiter.next(i < 100 ? 0.5f : 0.0f);
        CHECK(out == (i >= 72 && i < 172 ? 0.5f : 0.0f));
    }
}

// A loud burst is turned down before it comes out, without a jump in the gain, and the sound is back after it
static void limiter_loudSound_staysUnderTheCeilingAndComesBack() {
    Limiter limiter;
    limiter.prepare(48000);
    const auto in = [](int i) { return i >= 1000 && i < 2000 ? 2.0f : 0.5f; };
    float gain = 1, step = 0;
    for (int i = 0; i < 48000; ++i) {
        const float out = limiter.next(in(i));
        CHECK(std::fabs(out) <= Limiter::kCeiling + 1e-6f);
        if (i < 72) continue;
        const float now = out / in(i - 72);
        step = std::max(step, std::fabs(now - gain));
        gain = now;
        if (i >= 1072 && i < 2072) CHECK(std::fabs(out - Limiter::kCeiling) < 1e-4f);
    }
    CHECK(step < 0.01f);  // 0.525 down, spread over 73 samples
    CHECK(gain > 0.999f);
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
    CHECK(dropouts.count(20) == 17);
    CHECK(dropouts.count(0) == 17);  // a stream that was opened again counts from 0
    CHECK(dropouts.count(21) == 18);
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
    const Piano piano = steady();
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
    const Piano piano = steady();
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
    parseSong_everySongFile_hasNoPitchTwiceAtOneStart();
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
    burstsToKeep_grownBuffer_isKeptFrom4To8();
    limiter_quietSound_comesOutWholeAndLater();
    limiter_loudSound_staysUnderTheCeilingAndComesBack();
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
