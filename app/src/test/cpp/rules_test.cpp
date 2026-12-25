// The game rules, song clock, mixer and song file, run as a normal program
#include <cmath>
#include <cstdio>
#include <fstream>
#include <set>
#include <sstream>

#include "core/clock.h"
#include "core/game.h"
#include "core/mixer.h"

using namespace musikeys;

static int failures = 0;
#define CHECK(condition)                                                   \
    do {                                                                   \
        if (!(condition)) {                                                \
            std::printf("FAIL %s:%d  %s\n", __FILE__, __LINE__, #condition); \
            ++failures;                                                    \
        }                                                                  \
    } while (false)

static Song loadSong() {
    std::ifstream file(SONG_FILE, std::ios::binary);
    std::stringstream text;
    text << file.rdbuf();
    return parseSong(text.str());
}

// Tiles at 0 s (column 0), 1 s (column 2) and 1.25 s (column 2)
static Song small() {
    return parseSong("# test\n0 0.5 60 1\n1 0.25 62 3\n1.25 0.25 64 3\n0 0.25 40 L\n");
}

static void parseSong_songText_givesTilesAndLeftHand() {
    const Song song = small();
    CHECK(song.tiles.size() == 3);
    CHECK(song.left.size() == 1);
    CHECK(song.tiles[1].column == 2);
    CHECK(parseSong("0 1 60 5").tiles.empty());
    CHECK(parseSong("0 1 sixty 1").tiles.empty());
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

static void render_leftHand_startsAtItsFrame() {
    const Song song = loadSong();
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
    mixer.tap({60, 0.25f, 42});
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
    for (int i = 0; i < 100; ++i) mixer.tap({60, 0.25f, 0});
    mixer.render(block.data(), 100, 800);
    for (const float value : block) CHECK(std::fabs(value) < 1);
}

static void soundStart_leadingSilence_isSkipped() {
    CHECK(soundStart({0, 0, 3, 1000, 5}) == 3);
    CHECK(soundStart({0, 0}) == 2);
}

// The song never asks for impossible taps
static void parseSong_furElise_asksNoImpossibleTap() {
    const Song song = loadSong();
    CHECK(song.tiles.size() == 186);
    CHECK(song.left.size() == 108);
    for (size_t i = 1; i < song.tiles.size(); ++i) {
        const Note& before = song.tiles[i - 1];
        const Note& note = song.tiles[i];
        CHECK(note.start - before.start >= 0.25 - 1e-9);
        CHECK(note.pitch == before.pitch || note.column != before.column);
    }
}

int main() {
    parseSong_songText_givesTilesAndLeftHand();
    tap_inTime_hitsTheTile();
    tap_mistake_endsTheSong();
    stop_duringASong_keepsTheResult();
    percentFor_almostAll_isRoundedDown();
    observe_driftingSoundChip_isFollowed();
    render_leftHand_startsAtItsFrame();
    render_tapThenStop_soundsAndFades();
    soundStart_leadingSilence_isSkipped();
    parseSong_furElise_asksNoImpossibleTap();
    std::printf(failures ? "%d checks failed\n" : "All checks passed\n", failures);
    return failures ? 1 : 0;
}
