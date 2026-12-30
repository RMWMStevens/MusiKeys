// Joins the sound, the drawing and the rules, and is what Kotlin calls
#include <android/asset_manager_jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <android/native_window_jni.h>
#include <jni.h>
#include <swappy/swappyGL.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <limits>
#include <mutex>
#include <string>

#include "assets.h"
#include "audio.h"
#include "core/buffer.h"
#include "core/clock.h"
#include "core/game.h"
#include "core/java_thread.h"
#include "monotonic.h"
#include "renderer.h"

namespace musikeys {
namespace {

enum class Phase : int { Waiting, Playing, Ended, Timing };

class App : public Scenes {
public:
    Piano piano;
    struct Loaded {
        Song song;
        std::vector<Tile> tiles;  // as they are drawn
        std::vector<Tile> held;   // as they are drawn with long notes to hold
    };
    // All songs are loaded once, and the song itself never changes: the sound and draw threads can always read
    // the old one
    std::vector<Loaded> songs;
    std::atomic<int> chosen{0};
    std::atomic<bool> holds{false};  // long notes are tiles to hold
    Mixer mixer;
    Audio audio{mixer, piano};
    Game game;
    SongClock clock;
    Renderer renderer{*this};

    std::atomic<bool> ready{false};
    std::atomic<Phase> phase{Phase::Waiting};
    std::atomic<bool> reported{false};  // the end of this song went to Kotlin
    std::atomic<bool> autoplay{false};
    // The time played, for the statistics: from the first tile hit until the song stopped, 0 without a hit
    std::atomic<int64_t> firstHitNs{0};
    std::atomic<int64_t> playedMs{0};

    // How this song started
    bool automaticAtStart = false;
    std::atomic<int64_t> offsetNs{0};  // the timing offset, subtracted where the clock is read

    // The Timing screen: one note a second with its tile
    Song timingSong = [] {
        Song song;
        SongTile tile{};
        tile.start = 0;
        tile.length = 0.25;
        tile.column = 1;
        tile.pitch = 60;
        tile.notes.push_back({0, 0.25, 60});
        song.tiles.push_back(tile);
        return song;
    }();
    std::vector<Tile> timingTiles;  // as they are drawn, rebuilt each frame on the draw thread
    int scheduledBeats = 0;       // the next beat to schedule a note for

    JavaVM* vm = nullptr;
    // Guards listener: attach replaces it on the main thread while the sound and draw threads call through it
    std::mutex listenerMutex;
    jobject listener = nullptr;
    jmethodID onSongStop = nullptr;
    jmethodID onRouteChanged = nullptr;
    jmethodID onSoundLost = nullptr;
    jmethodID onDrawingLost = nullptr;

    bool load(AAssetManager* assets, const std::vector<std::string>& names) {
        // A rebuilt screen's new worker can ask while the old one still loads
        const std::lock_guard<std::mutex> guard(loading);
        if (ready) return true;
        std::vector<Song> parsed;
        if (!loadAssets(assets, names, piano, parsed)) return false;
        for (Song& song : parsed) {
            Loaded& next = songs.emplace_back();
            for (const SongTile& tile : song.tiles) {
                next.tiles.push_back(
                    {static_cast<float>(tile.start), static_cast<float>(tile.length), tile.column, 1e9f, false});
                const double length = tile.isLong ? tile.full : tile.length;
                next.held.push_back(
                    {static_cast<float>(tile.start), static_cast<float>(length), tile.column, 1e9f, tile.isLong});
            }
            next.song = std::move(song);
        }
        ready = true;
        return true;
    }

    // Shows the screen before a song. Not while one plays
    void choose(int index, bool hold) {
        if (phase == Phase::Playing) return;
        phase = Phase::Waiting;
        chosen = index;
        holds = hold;
        renderer.redraw();
    }

    // The song chosen, or null while the songs load. Kotlin only chooses a file it gave to `load`
    Loaded* chosenSong() { return ready ? &songs.at(static_cast<size_t>(chosen.load())) : nullptr; }

    // Shows the screen before the song again
    void reset() {
        phase = Phase::Waiting;
        renderer.redraw();
    }

    // The top speed of the chosen song in percent, 200 while the songs load
    int top() {
        const Loaded* loaded = chosenSong();
        return loaded ? static_cast<int>(std::lround(loaded->song.top * 100)) : 200;
    }

    // The speed rises from `speedPercent` to `endPercent` by the last tile; the same number keeps it still
    bool play(int speedPercent, int endPercent, int timingMs, bool automatic) {
        const Loaded* next = chosenSong();
        // Not on a field where nothing is drawn: the tiles would never start
        if (!next || phase == Phase::Timing || renderer.stuck()) return false;
        const Tempo speed(speedPercent / 100.0, endPercent / 100.0, next->song.tiles.back().start);
        if (!game.reset(&next->song, speed, holds)) return false;
        offsetNs = static_cast<int64_t>(timingMs) * 1'000'000;
        automaticAtStart = automatic;
        tempo = speed;
        running = false;
        mixer.startSong(&next->song, Mixer::kAtFirstTap, speed,
                        automatic ? SongMode::Automatic : SongMode::Play);
        Started started{};
        while (mixer.popStarted(started)) {}
        dropouts.start(audio.dropouts());
        audio.forgetPositions();
        refusedAt = -1;
        audio.takeDisconnect();
        frozen = firstTime(next->song);
        reported = false;
        firstHitNs = 0;
        phase = Phase::Playing;
        renderer.redraw();
        return true;
    }

    // Plays a whole song by itself, the tiles' notes too. Not while the player plays, or before the songs load
    bool listen(int index, int speedPercent) {
        if (!ready || phase == Phase::Playing || phase == Phase::Timing) return false;
        audio.takeDisconnect();
        // A tenth of a second ahead, so the first note is not cut short
        const int64_t start = audio.framesWritten() + audio.sampleRate() / 10;
        const Song& song = songs.at(static_cast<size_t>(index)).song;
        // Never faster than the song can be played
        mixer.startSong(&song, start, std::min(speedPercent / 100.0, song.top), SongMode::Listen);
        return true;
    }

    // False once the song has ended, or the sound device went away
    bool listening() { return mixer.listening() && !audio.takeDisconnect(); }

    // The Timing screen: a note a second with its tile, to set the timing by ear. Not while a song plays.
    bool startTiming(int offsetMs) {
        if (!ready || phase == Phase::Playing || phase == Phase::Timing || renderer.stuck()) return false;
        audio.takeDisconnect();
        offsetNs = static_cast<int64_t>(offsetMs) * 1'000'000;
        silent = false;
        // The draw thread starts the notes: a frame may still be reading what a start writes
        timingStarts = true;
        phase = Phase::Timing;
        renderer.redraw();
        return true;
    }

    // The red line height screen: the Timing screen's tiles, on the computer's clock and without any sound, so
    // other music plays on. Not while a song plays
    bool startFalling() {
        if (phase == Phase::Playing || renderer.stuck()) return false;
        silent = true;
        timingStarts = true;
        phase = Phase::Timing;
        renderer.redraw();
        return true;
    }

    void stopTiming() {
        if (phase != Phase::Timing) return;
        // Before the stop: `timingScene` stops a note it scheduled meanwhile once it sees this
        phase = Phase::Waiting;
        mixer.stop();
        renderer.redraw();
    }

    // Packs a reason and the number of tiles that count for Kotlin, or -1 when this call did not end the song
    jint claimEnd() {
        const Game::State state = game.state();
        if (state.reason == Reason::None || reported.exchange(true)) return -1;
        // Ended without waiting for a frame, so another song can be chosen also while nothing is drawn
        phase = Phase::Ended;
        const int64_t first = firstHitNs;
        playedMs = first ? (monotonicNs() - first) / 1'000'000 : 0;
        if (state.reason != Reason::Finished) mixer.stop();
        return static_cast<jint>(state.reason) | state.hits() << 8;
    }

    // A finger lifted, or its touch was cancelled
    jint lift(int finger, int64_t ns) {
        const Loaded* playing = chosenSong();
        if (phase != Phase::Playing || !playing) return -1;
        if (!game.lift(finger, songTime(ns, firstTime(playing->song)))) return -1;
        const jint end = claimEnd();
        if (end >= 0) renderer.redraw();
        return end;
    }

    jint tap(int column, int finger, int64_t ns) {
        const Loaded* playing = chosenSong();
        if (phase != Phase::Playing || !playing) return -1;
        const int tile = game.tap(column, songTime(ns, firstTime(playing->song)), finger);
        if (tile >= 0) {
            if (tile == 0) firstHitNs = ns;
            // In Bluetooth mode the note already plays by itself: the tap only gets checked. Not the first
            // tile's: its tap starts the song
            if (!automaticAtStart || tile == 0) mixer.tap(playing->song.tiles[static_cast<size_t>(tile)], ns);
            return -1;
        }
        const jint end = claimEnd();
        if (end >= 0) renderer.redraw();
        return end;
    }

    jint stop() {
        if (phase != Phase::Playing || !game.stop()) return -1;
        const jint end = claimEnd();
        renderer.redraw();
        return end;
    }

    Scene scene(int64_t now, int64_t shown) override {
        Scene scene;
        const Phase current = phase;
        if (current == Phase::Timing) return timingScene(now, shown, scene);
        Loaded* loaded = chosenSong();
        if (!loaded) return scene;
        const Song& playing = loaded->song;
        std::vector<Tile>& list = holds ? loaded->held : loaded->tiles;
        scene.tiles = &list;
        const double first = firstTime(playing);
        if (current == Phase::Waiting) {
            scene.songTime = first;
            return scene;
        }
        scene.waiting = false;
        bool ended = false;
        if (current == Phase::Playing) {
            const int64_t offset = offsetNs.load(std::memory_order_relaxed);
            if (!running) {
                const int64_t start = mixer.startFrame();
                if (start != Mixer::kAtFirstTap) {
                    startClock(start, tempo);
                    running.store(true, std::memory_order_release);
                }
            }
            if (running) {
                const bool untimed = !timed;
                followSound(now);
                // Without a timestamp at the start, the first one may make the tiles jump once: better than
                // seconds out of step
                clock.snap(shown - offset, untimed ? std::numeric_limits<double>::max() : first);
                clock.advance(now);
            }
            if (audio.takeDisconnect()) game.stop();
            const int percent = percentFor(game.state().hits(), game.total());
            dropouts.see(audio.dropouts(), percent);
            if (refusedAt < 0 && audio.refused() > 0) refusedAt = percent;
            const double songNow = songTime(now, first);
            if (autoplay) {
                const Game::State state = game.state();
                if (state.reason == Reason::None && state.next < game.total() &&
                    songNow >= playing.tiles[static_cast<size_t>(state.next)].start) {
                    const int tile = game.tap(playing.tiles[static_cast<size_t>(state.next)].column, songNow);
                    // As in `tap`
                    if (tile == 0) firstHitNs = now;
                    if (tile == 0 || (tile > 0 && !automaticAtStart)) {
                        mixer.autoTap(playing.tiles[static_cast<size_t>(tile)]);
                    }
                }
            }
            game.update(songNow);
            ended = game.state().reason != Reason::None;
            // When the song stops, the tiles stay where the last frame drew them
            if (!ended) frozen = std::max(first, songTime(shown, first));
        }
        const Game::State state = game.state();
        scene.songTime = frozen;
        scene.hits = state.next;
        scene.counted = state.hits();
        scene.reason = static_cast<int>(state.reason);
        scene.wrong = state.wrong;
        scene.moving = current == Phase::Playing && !ended;
        for (size_t i = 0; i < std::min(static_cast<size_t>(state.next), list.size()); ++i) {
            list[i].hitTime = static_cast<float>(game.hitTime(static_cast<int>(i)));
        }
        if (ended) {
            const jint end = claimEnd();
            if (end >= 0) notify(end);
        }
        return scene;
    }

    // Tells Kotlin that a song ended on its own. On the draw thread, which never ends, so it stays attached; the
    // other calls into Kotlin go through callListener
    void notify(jint end) {
        JNIEnv* env = nullptr;
        if (vm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
        // A local reference stays valid when attach replaces the global one during the call
        jobject target = nullptr;
        {
            const std::lock_guard<std::mutex> guard(listenerMutex);
            if (listener) target = env->NewLocalRef(listener);
        }
        if (!target) return;
        env->CallVoidMethod(target, onSongStop, end & 0xFF, end >> 8, game.total());
        env->DeleteLocalRef(target);
    }

    // The drawing was dropped: Kotlin stops a song and draws the pictures again. Called on the draw thread
    void drawingLost() override { callListener(onDrawingLost); }

    // The sound's route changed: Kotlin checks the output again. Called on an Oboe thread
    void routeChanged() { callListener(onRouteChanged); }

    // The stream was lost on the Timing screen: Kotlin starts its notes again, or leaves with a message
    // when the stream stays gone. Called on the draw thread
    void soundLost() { callListener(onSoundLost); }

    // What the speed checks read, one line per song
    void stats(char* out, size_t size) {
        Timestamp stamp{};
        const bool stamped = audio.timestamp(stamp);
        const int rate = audio.sampleRate();
        std::vector<double> latencies;
        Started started{};
        while (mixer.popStarted(started)) {
            if (!stamped) continue;
            const double heard = static_cast<double>(stamp.ns) + static_cast<double>(started.frame - stamp.frame) * 1e9 / rate;
            latencies.push_back((heard - static_cast<double>(started.tapNs)) / 1e6);
        }
        std::sort(latencies.begin(), latencies.end());
        const auto at = [&latencies](double share) {
            if (latencies.empty()) return 0.0;
            const auto index = static_cast<size_t>(share * static_cast<double>(latencies.size()) + 0.999999) - 1;
            return latencies[std::min(index, latencies.size() - 1)];
        };
        double difference = 0;
        if (stamped && running) {
            const int64_t now = monotonicNs();
            const int64_t origin = SongClock::originFrom(stamp.frame, stamp.ns, startFrame, rate);
            // In real seconds: the clock's song time against what the timestamp says
            difference = (tempo.realAt(clock.at(now)) - static_cast<double>(now - origin) / 1e9) * 1000;
        }
        char sound[32] = "no sound position";
        if (!std::isnan(audio.behindMs())) {
            std::snprintf(sound, sizeof sound, "sound %.0f ms behind", audio.behindMs());
        }
        char first[64] = "";
        if (audio.refused() > 0) {
            // Refused only now, at the song's end, when no frame noted the place
            const int place = refusedAt >= 0 ? refusedAt.load() : percentFor(game.state().hits(), game.total());
            std::snprintf(first, sizeof first, " (first at %d%%, %.0f ms behind)", place, audio.firstRefusedMs());
        }
        std::snprintf(out, size,
                      "song end: song %d, tiles %d/%d, dropouts %d%s, buffer %d frames, exclusive %s, rate %d, taps %zu, "
                      "tap-to-sound median %.1f ms, 95%% %.1f ms, max %.1f ms, tiles-sound difference %.2f ms, "
                      "%s, refused positions %d%s, "
                      "frame lead %.1f ms, speed %.0f%% to %.0f%%, timing %d ms, bluetooth %s, hold %s",
                      chosen.load(), game.state().hits(), game.total(), dropouts.count(audio.dropouts()),
                      dropouts.places().c_str(), audio.bufferFrames(), audio.exclusive() ? "yes" : "no", rate, latencies.size(), at(0.5),
                      at(0.95), at(1.0), difference, sound, audio.refused(), first, renderer.leadMillis(),
                      tempo.from * 100, tempo.to * 100,
                      static_cast<int>(offsetNs.load(std::memory_order_relaxed) / 1'000'000),
                      automaticAtStart ? "mode" : "off", holds ? "on" : "off");
    }

private:
    // Calls a no-argument method on the Kotlin activity, from any thread
    void callListener(jmethodID method) {
        if (!vm || !method) return;
        // An Oboe thread lives for one route change
        withJavaThread<JNIEnv>(*vm, JNI_VERSION_1_6, [this, method](JNIEnv* env) {
            // A local reference stays valid when attach replaces the global one during the call
            jobject target = nullptr;
            {
                const std::lock_guard<std::mutex> guard(listenerMutex);
                if (listener) target = env->NewLocalRef(listener);
            }
            if (!target) return;
            env->CallVoidMethod(target, method);
            env->DeleteLocalRef(target);
        });
    }

    static double firstTime(const Song& song) { return song.tiles.front().start; }

    // Song time at a moment, with the timing offset. It stands at the first tile until the clock runs
    double songTime(int64_t ns, double first) const {
        return running.load(std::memory_order_acquire)
                   ? clock.atWithOffset(ns, offsetNs.load(std::memory_order_relaxed))
                   : first;
    }

    // Starts the clock at the sound frame where song time is 0
    void startClock(int64_t frame, Tempo speed) {
        const int64_t now = monotonicNs();
        startFrame = frame;
        // Without a timestamp, a frame counts as heard when it is written
        Timestamp stamp{audio.framesWritten(), now};
        timed = audio.timestamp(stamp);
        clock.start(SongClock::originFrom(stamp.frame, stamp.ns, startFrame, audio.sampleRate()), now, speed);
        lastStamp = 0;
    }

    // A new measurement of the sound's own clock, at most every 250 ms once there is one; `advance` eases toward
    // it, and `snap` takes it at once while song time is below its `stillUntil`
    void followSound(int64_t now) {
        if (now - lastStamp <= 250'000'000) return;
        Timestamp stamp{};
        const int refused = audio.refused();
        if (audio.timestamp(stamp)) {
            clock.observe(SongClock::originFrom(stamp.frame, stamp.ns, startFrame, audio.sampleRate()));
            lastStamp = now;
            timed = true;
        } else if (audio.refused() != refused) {
            lastStamp = now;  // a refused one waits its turn too; only without any, each frame asks
        }
    }

    // The Timing screen's frame: the metronome's tiles, one a second, and its notes at exact frames
    Scene timingScene(int64_t now, int64_t shown, Scene scene) {
        if (silent) {
            // The first tile starts on the line
            if (timingStarts.exchange(false)) silentStart = shown;
            return fallingTiles(static_cast<double>(shown - silentStart) / 1e9, scene);
        }
        // The stream was lost: Kotlin makes sure it is open again and starts the notes again
        if (audio.takeDisconnect()) soundLost();
        if (timingStarts.exchange(false)) {
            startClock(audio.framesWritten() + static_cast<int64_t>((1.0 - kTimingLead) * audio.sampleRate()), {});
            scheduledBeats = 1;  // beat 0 is scheduled here
            mixer.startSong(&timingSong, startFrame, {}, SongMode::Automatic);
        }
        followSound(now);
        // These tiles already move, so the first one may jump once: better than seconds out of step
        clock.snap(shown - offsetNs.load(std::memory_order_relaxed), kTimingLead);
        clock.advance(now);
        // Each beat's note is scheduled once the previous one has sounded
        const int rate = audio.sampleRate();
        while (startFrame + static_cast<int64_t>(scheduledBeats - 1) * rate < audio.framesWritten()) {
            mixer.startSong(&timingSong, startFrame + static_cast<int64_t>(scheduledBeats) * rate, {},
                            SongMode::Automatic);
            ++scheduledBeats;
        }
        // The screen was left while this frame ran: no note may sound after it
        if (phase != Phase::Timing) mixer.stop();
        return fallingTiles(clock.atWithOffset(shown, offsetNs.load(std::memory_order_relaxed)), scene);
    }

    // The tiles around `songNow`, one a second
    Scene fallingTiles(double songNow, Scene scene) {
        timingTiles.clear();
        const int beat = static_cast<int>(std::floor(songNow));
        const int first = std::max(0, beat - 2);
        for (int k = first; k < first + 6; ++k) {
            timingTiles.push_back(
                {static_cast<float>(k), 0.25f, 1 + (k & 1), songNow >= k ? static_cast<float>(k) : 1e9f, false});
        }
        scene.tiles = &timingTiles;
        scene.songTime = songNow;
        scene.waiting = false;
        scene.bare = true;
        scene.hits = std::clamp(beat - first + 1, 0, static_cast<int>(timingTiles.size()));
        scene.moving = true;
        return scene;
    }

    // The Timing screen's song time when its notes start: the first beat comes 1.75 s later
    static constexpr double kTimingLead = -0.75;

    std::mutex loading;
    std::atomic<bool> timingStarts{false};  // the Timing screen's notes, or the silent tiles, start in the next frame
    std::atomic<bool> silent{false};        // the falling tiles without sound, for the red line's screen
    int64_t silentStart = 0;                // when they started, on the draw thread
    std::atomic<bool> running{false};       // the first tap was taken, and the song's clock runs
    bool timed = false;                     // the clock has had a timestamp of the sound since its start
    int64_t startFrame = 0;
    int64_t lastStamp = 0;
    double frozen = 0;
    Tempo tempo;  // of the song playing now
    Dropouts dropouts;  // of the song, and where in it they came
    std::atomic<int> refusedAt{-1};  // where in the song the first position was refused, in percent
};

// One per process, never destroyed: the sound and draw threads may still run while the process exits
App& app() {
    static App* instance = new App;
    return *instance;
}

// Copies a bitmap of GameArt; an empty picture, after logging why, when it cannot be read
Picture picture(JNIEnv* env, jobject bitmap) {
    Picture picture;
    AndroidBitmapInfo info{};
    void* pixels = nullptr;
    if (AndroidBitmap_getInfo(env, bitmap, &info) != 0 || info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
        AndroidBitmap_lockPixels(env, bitmap, &pixels) != 0) {
        __android_log_print(ANDROID_LOG_ERROR, "MusiKeys", "A picture cannot be read");
        return picture;
    }
    picture.width = static_cast<int>(info.width);
    picture.height = static_cast<int>(info.height);
    picture.pixels.resize(static_cast<size_t>(info.width) * info.height);
    for (uint32_t row = 0; row < info.height; ++row) {
        std::memcpy(&picture.pixels[static_cast<size_t>(row) * info.width],
                    static_cast<const char*>(pixels) + static_cast<size_t>(row) * info.stride, info.width * 4);
    }
    AndroidBitmap_unlockPixels(env, bitmap);
    return picture;
}

}  // namespace
}  // namespace musikeys

using musikeys::app;

#define NATIVE(type, name) extern "C" JNIEXPORT type JNICALL Java_dev_roelstevens_musikeys_Native_##name

NATIVE(void, attach)(JNIEnv* env, jobject, jobject activity, jobject context) {
    auto& a = app();
    if (!a.vm) env->GetJavaVM(&a.vm);
    jclass type = env->GetObjectClass(activity);
    {
        const std::lock_guard<std::mutex> guard(a.listenerMutex);
        if (a.listener) env->DeleteGlobalRef(a.listener);
        a.listener = env->NewGlobalRef(activity);
        if (!a.onSongStop) {
            // Only MainActivity calls attach, so the method ids never change: fetch them on the first call
            a.onSongStop = env->GetMethodID(type, "onSongStop", "(III)V");
            a.onRouteChanged = env->GetMethodID(type, "onRouteChanged", "()V");
            a.onSoundLost = env->GetMethodID(type, "onSoundLost", "()V");
            a.onDrawingLost = env->GetMethodID(type, "onDrawingLost", "()V");
        }
    }
    // Once a process: the callback only reads app(), which lives until the process ends, and no sound
    // stream runs before the first attach
    static std::once_flag routeOnce;
    std::call_once(routeOnce, [&a] { a.audio.onRouteChange = [&a] { a.routeChanged(); }; });
    // Once a process: Android makes a new Activity after a change such as the font size
    static const bool paced = SwappyGL_init(env, context);
    if (!paced) __android_log_print(ANDROID_LOG_WARN, "MusiKeys", "Frame pacing is off");
}

NATIVE(jboolean, load)(JNIEnv* env, jobject, jobject assets, jobjectArray files) {
    std::vector<std::string> names;
    for (jsize i = 0; i < env->GetArrayLength(files); ++i) {
        auto file = static_cast<jstring>(env->GetObjectArrayElement(files, i));
        const char* name = env->GetStringUTFChars(file, nullptr);
        names.emplace_back(name);
        env->ReleaseStringUTFChars(file, name);
        env->DeleteLocalRef(file);
    }
    return app().load(AAssetManager_fromJava(env, assets), names);
}

NATIVE(void, choose)(JNIEnv*, jobject, jint index, jboolean hold) { app().choose(index, hold); }
NATIVE(jint, top)(JNIEnv*, jobject) { return app().top(); }

NATIVE(void, setArt)(JNIEnv* env, jobject, jfloatArray layoutValues, jobjectArray bitmaps) {
    musikeys::Layout layout{};
    static_assert(sizeof(layout) == 17 * sizeof(float), "GameArt.kt sends 17 numbers");
    env->GetFloatArrayRegion(layoutValues, 0, 17, reinterpret_cast<float*>(&layout));
    std::vector<musikeys::Picture> pictures(static_cast<size_t>(env->GetArrayLength(bitmaps)));
    for (size_t i = 0; i < pictures.size(); ++i) {
        jobject bitmap = env->GetObjectArrayElement(bitmaps, static_cast<jsize>(i));
        pictures[i] = musikeys::picture(env, bitmap);
        env->DeleteLocalRef(bitmap);
        if (pictures[i].pixels.empty()) return;
    }
    app().renderer.setArt(layout, std::move(pictures));
}

// The two top bars, which hold the song's title
NATIVE(void, setTopBars)(JNIEnv* env, jobject, jobject waiting, jobject playing) {
    musikeys::Picture first = musikeys::picture(env, waiting);
    musikeys::Picture second = musikeys::picture(env, playing);
    if (first.pixels.empty() || second.pixels.empty()) return;
    app().renderer.setTopBars(std::move(first), std::move(second));
}

NATIVE(void, setLine)(JNIEnv*, jobject, jfloat lineY) { app().renderer.setLine(lineY); }

NATIVE(void, setSurface)(JNIEnv* env, jobject, jobject surface) {
    ANativeWindow* window = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
    app().renderer.setWindow(window);
    if (window) ANativeWindow_release(window);  // the renderer holds its own reference
}

NATIVE(jboolean, openSound)(JNIEnv*, jobject) { return app().audio.open(); }
NATIVE(void, closeSound)(JNIEnv*, jobject) { app().audio.close(); }
NATIVE(void, keepBursts)(JNIEnv*, jobject, jint bursts) { app().audio.keepBursts(bursts); }
NATIVE(jint, bursts)(JNIEnv*, jobject) { return app().audio.bursts(); }
NATIVE(jboolean, play)(JNIEnv*, jobject, jint speedPercent, jint endPercent, jint timingMs, jboolean automatic) {
    return app().play(speedPercent, endPercent, timingMs, automatic);
}
NATIVE(void, reset)(JNIEnv*, jobject) { app().reset(); }
NATIVE(jboolean, listen)(JNIEnv*, jobject, jint index, jint speedPercent) {
    return app().listen(index, speedPercent);
}
NATIVE(jboolean, listening)(JNIEnv*, jobject) { return app().listening(); }
NATIVE(void, stopListening)(JNIEnv*, jobject) { app().mixer.stop(); }
NATIVE(jint, tap)(JNIEnv*, jobject, jint column, jint finger, jlong ns) { return app().tap(column, finger, ns); }
NATIVE(jint, lift)(JNIEnv*, jobject, jint finger, jlong ns) { return app().lift(finger, ns); }
NATIVE(jint, stop)(JNIEnv*, jobject) { return app().stop(); }
NATIVE(jint, total)(JNIEnv*, jobject) { return app().game.total(); }
NATIVE(jlong, playedMs)(JNIEnv*, jobject) { return app().playedMs; }
NATIVE(jint, soundDeviceId)(JNIEnv*, jobject) { return app().audio.deviceId(); }
NATIVE(jboolean, startTiming)(JNIEnv*, jobject, jint offsetMs) { return app().startTiming(offsetMs); }
NATIVE(void, setTimingOffset)(JNIEnv*, jobject, jint offsetMs) {
    app().offsetNs = static_cast<int64_t>(offsetMs) * 1'000'000;
}
NATIVE(jboolean, startFalling)(JNIEnv*, jobject) { return app().startFalling(); }
NATIVE(void, stopTiming)(JNIEnv*, jobject) { app().stopTiming(); }

NATIVE(jstring, stats)(JNIEnv* env, jobject) {
    char line[512];
    app().stats(line, sizeof line);
    return env->NewStringUTF(line);
}

#ifdef MUSIKEYS_AUTOPLAY
// The app taps every tile itself, for the speed checks on a phone. Only in the debug build.
extern "C" JNIEXPORT void JNICALL Java_dev_roelstevens_musikeys_DebugHooks_autoplay(JNIEnv*, jobject) {
    app().autoplay = true;
}

// The two faults the app recovers from, made on purpose. Only in the debug build.
extern "C" JNIEXPORT void JNICALL Java_dev_roelstevens_musikeys_DebugHooks_faultPosition(JNIEnv*, jobject) {
    app().audio.faultPosition(musikeys::monotonicNs());
}

extern "C" JNIEXPORT void JNICALL Java_dev_roelstevens_musikeys_DebugHooks_faultDrawing(JNIEnv*, jobject) {
    app().renderer.faultDrawing();
}
#endif
