// Joins the sound, the drawing and the rules, and is what Kotlin calls
#include <android/asset_manager_jni.h>
#include <android/bitmap.h>
#include <android/log.h>
#include <android/native_window_jni.h>
#include <jni.h>
#include <swappy/swappyGL.h>

#include <algorithm>
#include <atomic>
#include <cstdio>
#include <cstring>
#include <string>

#include "assets.h"
#include "audio.h"
#include "core/clock.h"
#include "core/game.h"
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
    };
    // All songs are loaded once, and the song itself never changes: the sound and draw threads can always read
    // the old one
    std::vector<Loaded> songs;
    std::atomic<int> chosen{0};
    Mixer mixer;
    Audio audio{mixer, piano};
    Game game;
    SongClock clock;
    Renderer renderer{*this};

    std::atomic<bool> ready{false};
    std::atomic<Phase> phase{Phase::Waiting};
    std::atomic<bool> reported{false};  // the end of this song went to Kotlin
    std::atomic<bool> autoplay{false};

    // The sound output, as Kotlin last reported it, and how this song started
    std::atomic<bool> outputBluetooth{false};
    bool outputAtStart = false;
    bool automaticAtStart = false;
    std::atomic<int64_t> offsetNs{0};  // the timing offset, added to the clock's origin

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
    std::atomic<int> pendingOffsetMs{0};
    int appliedOffsetMs = 0;
    int64_t clockStartFrame = 0;  // the frame at which song time is 0, for the clock's measurements
    int64_t beatFrame = 0;        // the frame of the first beat
    int scheduledBeats = 0;       // the next beat to schedule a note for

    JavaVM* vm = nullptr;
    jobject listener = nullptr;
    jmethodID onSongStop = nullptr;

    bool load(AAssetManager* assets, const std::vector<std::string>& names) {
        if (ready) return true;
        std::vector<Song> parsed;
        if (!loadAssets(assets, names, piano, parsed)) return false;
        for (Song& song : parsed) {
            Loaded& next = songs.emplace_back();
            for (const SongTile& tile : song.tiles) {
                next.tiles.push_back(
                    {static_cast<float>(tile.start), static_cast<float>(tile.length), tile.column, 1e9f});
            }
            next.song = std::move(song);
        }
        ready = true;
        return true;
    }

    // Shows the screen before a song. Not while one plays
    void choose(int index) {
        if (phase == Phase::Playing) return;
        phase = Phase::Waiting;
        chosen = index;
        renderer.redraw();
    }

    // The song chosen, or null while the songs load. Kotlin only chooses a file it gave to `load`
    Loaded* chosenSong() { return ready ? &songs.at(static_cast<size_t>(chosen.load())) : nullptr; }

    // Shows the screen before the song again
    void reset() {
        phase = Phase::Waiting;
        renderer.redraw();
    }

    bool play(int speedPercent, int timingMs, bool automatic) {
        const Loaded* next = chosenSong();
        if (!next || phase == Phase::Timing) return false;
        const double speed = speedPercent / 100.0;
        if (!game.reset(&next->song, speed)) return false;
        const int64_t now = monotonicNs();
        const int rate = audio.sampleRate();
        // The tiles hold still for 1 s, and the first one reaches the line 0.75 s later
        const double delay = 1.0 - Game::kLead;
        startFrame = audio.framesWritten() + static_cast<int64_t>(delay * rate);
        clockStartFrame = startFrame;
        offsetNs = static_cast<int64_t>(timingMs) * 1'000'000;
        outputAtStart = outputBluetooth.load(std::memory_order_relaxed);
        automaticAtStart = automatic;
        songSpeed = speed;
        Timestamp stamp{};
        const int64_t origin = (audio.timestamp(stamp)
                                    ? SongClock::originFrom(stamp.frame, stamp.ns, startFrame, rate)
                                    : now + static_cast<int64_t>(delay * 1e9)) +
                               offsetNs.load(std::memory_order_relaxed);
        clock.start(origin, now, speed);
        mixer.startSong(&next->song, startFrame, speed,
                        automatic ? SongMode::Automatic : SongMode::Play);
        Started started{};
        while (mixer.popStarted(started)) {}
        xrunsAtStart = audio.xruns();
        audio.takeDisconnect();
        lastStamp = 0;
        frozen = Game::kLead;
        reported = false;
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
        mixer.startSong(&songs.at(static_cast<size_t>(index)).song, start, speedPercent / 100.0, SongMode::Listen);
        return true;
    }

    // False once the song has ended, or the sound device went away
    bool listening() { return mixer.listening() && !audio.takeDisconnect(); }

    // The Timing screen: a note a second with its tile, to set the timing by ear. Not while a song plays.
    bool startTiming(int offsetMs) {
        if (!ready || phase == Phase::Playing || phase == Phase::Timing) return false;
        audio.takeDisconnect();
        const int64_t now = monotonicNs();
        const int rate = audio.sampleRate();
        const double delay = 1.0 - Game::kLead;
        beatFrame = audio.framesWritten() + static_cast<int64_t>(delay * rate);
        clockStartFrame = beatFrame;
        offsetNs = static_cast<int64_t>(offsetMs) * 1'000'000;
        appliedOffsetMs = offsetMs;
        pendingOffsetMs = offsetMs;
        Timestamp stamp{};
        const int64_t origin = (audio.timestamp(stamp)
                                    ? SongClock::originFrom(stamp.frame, stamp.ns, beatFrame, rate)
                                    : now + static_cast<int64_t>(delay * 1e9)) +
                               offsetNs.load(std::memory_order_relaxed);
        clock.start(origin, now);
        scheduledBeats = 1;  // beat 0 is scheduled below
        timingTiles.clear();
        mixer.startSong(&timingSong, beatFrame, 1.0, SongMode::Automatic);
        lastStamp = 0;
        phase = Phase::Timing;
        renderer.redraw();
        return true;
    }

    void stopTiming() {
        if (phase != Phase::Timing) return;
        mixer.stop();
        phase = Phase::Waiting;
        renderer.redraw();
    }

    // Packs a reason and the number of tiles hit for Kotlin, or -1 when this call did not end the song
    jint claimEnd() {
        const Game::State state = game.state();
        if (state.reason == Reason::None || reported.exchange(true)) return -1;
        if (state.reason != Reason::Finished) mixer.stop();
        return static_cast<jint>(state.reason) | state.next << 8;
    }

    jint tap(int column, int64_t ns) {
        const Loaded* playing = chosenSong();
        if (phase != Phase::Playing || !playing) return -1;
        const int tile = game.tap(column, clock.at(ns));
        if (tile >= 0) {
            // In Bluetooth mode the note already plays by itself: the tap only gets checked
            if (!automaticAtStart) mixer.tap(playing->song.tiles[static_cast<size_t>(tile)], ns);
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
        std::vector<Tile>& list = loaded->tiles;
        scene.tiles = &list;
        if (current == Phase::Waiting) {
            scene.songTime = Game::kLead;
            return scene;
        }
        scene.waiting = false;
        bool ended = false;
        if (current == Phase::Playing) {
            if (now - lastStamp > 250'000'000) {
                Timestamp stamp{};
                if (audio.timestamp(stamp)) {
                    clock.observe(SongClock::originFrom(stamp.frame, stamp.ns, clockStartFrame, audio.sampleRate()) +
                                  offsetNs.load(std::memory_order_relaxed));
                    lastStamp = now;
                }
            }
            clock.advance(now);
            if (audio.takeDisconnect()) game.stop();
            // The sound moved to or from Bluetooth: the song ends as when you leave the app
            if (outputBluetooth.load(std::memory_order_relaxed) != outputAtStart) game.stop();
            const double songNow = clock.at(now);
            if (autoplay) {
                const Game::State state = game.state();
                if (state.reason == Reason::None && state.next < game.total() &&
                    songNow >= playing.tiles[static_cast<size_t>(state.next)].start) {
                    const int tile = game.tap(playing.tiles[static_cast<size_t>(state.next)].column, songNow);
                    // In Bluetooth mode the note already plays by itself: the tap only gets checked
                    if (tile >= 0 && !automaticAtStart) mixer.autoTap(playing.tiles[static_cast<size_t>(tile)]);
                }
            }
            game.update(songNow);
            ended = game.state().reason != Reason::None;
            // When the song stops, the tiles stay where the last frame drew them
            if (!ended) frozen = std::max(Game::kLead, clock.at(shown));
        }
        const Game::State state = game.state();
        scene.songTime = frozen;
        scene.hits = state.next;
        scene.reason = static_cast<int>(state.reason);
        scene.wrong = state.wrong;
        scene.moving = current == Phase::Playing && !ended;
        for (size_t i = 0; i < std::min(static_cast<size_t>(state.next), list.size()); ++i) {
            list[i].hitTime = static_cast<float>(game.hitTime(static_cast<int>(i)));
        }
        if (ended) {
            phase = Phase::Ended;
            const jint end = claimEnd();
            if (end >= 0) notify(end);
        }
        return scene;
    }

    // The one call into Kotlin, made when a song ends on its own
    void notify(jint end) {
        JNIEnv* env = nullptr;
        if (vm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
        env->CallVoidMethod(listener, onSongStop, end & 0xFF, end >> 8, game.total());
    }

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
        if (stamped) {
            const int64_t now = monotonicNs();
            const int64_t origin = SongClock::originFrom(stamp.frame, stamp.ns, startFrame, rate) +
                                   offsetNs.load(std::memory_order_relaxed);
            // In real seconds: the clock's song time against what the timestamp says
            difference = (clock.at(now) / songSpeed - static_cast<double>(now - origin) / 1e9) * 1000;
        }
        std::snprintf(out, size,
                      "song end: song %d, tiles %d/%d, dropouts %d, buffer %d frames, exclusive %s, rate %d, taps %zu, "
                      "tap-to-sound median %.1f ms, 95%% %.1f ms, max %.1f ms, tiles-sound difference %.2f ms, "
                      "frame lead %.1f ms, speed %.0f%%, timing %d ms, bluetooth %s",
                      chosen.load(), game.state().next, game.total(), audio.xruns() - xrunsAtStart,
                      audio.bufferFrames(), audio.exclusive() ? "yes" : "no", rate, latencies.size(), at(0.5),
                      at(0.95), at(1.0), difference, renderer.leadMillis(), songSpeed * 100,
                      static_cast<int>(offsetNs.load(std::memory_order_relaxed) / 1'000'000),
                      automaticAtStart ? "mode" : "off");
    }

private:
    // The Timing screen's frame: the metronome's tiles, one a second, and its notes at exact frames
    Scene timingScene(int64_t now, int64_t shown, Scene scene) {
        if (now - lastStamp > 250'000'000) {
            Timestamp stamp{};
            if (audio.timestamp(stamp)) {
                clock.observe(SongClock::originFrom(stamp.frame, stamp.ns, clockStartFrame, audio.sampleRate()) +
                              offsetNs.load(std::memory_order_relaxed));
                lastStamp = now;
            }
        }
        clock.advance(now);
        // A press on − or + eases in with the next measurement, so it shows from the next tile
        const int pending = pendingOffsetMs.load(std::memory_order_relaxed);
        if (pending != appliedOffsetMs) {
            appliedOffsetMs = pending;
            offsetNs = static_cast<int64_t>(pending) * 1'000'000;
            lastStamp = 0;
        }
        // Each beat's note is scheduled once the previous one has sounded
        const int rate = audio.sampleRate();
        while (beatFrame + static_cast<int64_t>(scheduledBeats - 1) * rate < audio.framesWritten()) {
            mixer.startSong(&timingSong, beatFrame + static_cast<int64_t>(scheduledBeats) * rate, 1.0,
                            SongMode::Automatic);
            ++scheduledBeats;
        }
        const double songNow = clock.at(shown);
        timingTiles.clear();
        const int first = std::max(0, static_cast<int>(songNow) - 2);
        for (int k = first; k < first + 6; ++k) {
            timingTiles.push_back(
                {static_cast<float>(k), 0.25f, 1 + (k & 1), songNow >= k ? static_cast<float>(k) : 1e9f});
        }
        scene.tiles = &timingTiles;
        scene.songTime = songNow;
        scene.waiting = false;
        scene.bare = true;
        scene.hits = std::clamp(static_cast<int>(songNow) - first + 1, 0, static_cast<int>(timingTiles.size()));
        scene.moving = true;
        return scene;
    }

    int64_t startFrame = 0;
    int64_t lastStamp = 0;
    double frozen = Game::kLead;
    double songSpeed = 1.0;  // of the song playing now, for the stats line
    int xrunsAtStart = 0;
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
    env->GetJavaVM(&a.vm);
    if (a.listener) env->DeleteGlobalRef(a.listener);
    a.listener = env->NewGlobalRef(activity);
    jclass type = env->GetObjectClass(activity);
    a.onSongStop = env->GetMethodID(type, "onSongStop", "(III)V");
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

NATIVE(void, choose)(JNIEnv*, jobject, jint index) { app().choose(index); }

NATIVE(void, setArt)(JNIEnv* env, jobject, jfloatArray layoutValues, jobjectArray bitmaps) {
    musikeys::Layout layout{};
    static_assert(sizeof(layout) == 16 * sizeof(float), "GameArt.kt sends 16 numbers");
    env->GetFloatArrayRegion(layoutValues, 0, 16, reinterpret_cast<float*>(&layout));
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

NATIVE(void, setSurface)(JNIEnv* env, jobject, jobject surface) {
    ANativeWindow* window = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
    app().renderer.setWindow(window);
    if (window) ANativeWindow_release(window);  // the renderer holds its own reference
}

NATIVE(jboolean, openSound)(JNIEnv*, jobject) { return app().audio.open(); }
NATIVE(void, closeSound)(JNIEnv*, jobject) { app().audio.close(); }
NATIVE(jboolean, play)(JNIEnv*, jobject, jint speedPercent, jint timingMs, jboolean automatic) {
    return app().play(speedPercent, timingMs, automatic);
}
NATIVE(void, reset)(JNIEnv*, jobject) { app().reset(); }
NATIVE(jboolean, listen)(JNIEnv*, jobject, jint index, jint speedPercent) {
    return app().listen(index, speedPercent);
}
NATIVE(jboolean, listening)(JNIEnv*, jobject) { return app().listening(); }
NATIVE(void, stopListening)(JNIEnv*, jobject) { app().mixer.stop(); }
NATIVE(jint, tap)(JNIEnv*, jobject, jint column, jlong ns) { return app().tap(column, ns); }
NATIVE(jint, stop)(JNIEnv*, jobject) { return app().stop(); }
NATIVE(jint, total)(JNIEnv*, jobject) { return app().game.total(); }
NATIVE(jint, soundDeviceId)(JNIEnv*, jobject) { return app().audio.deviceId(); }
NATIVE(void, setOutputBluetooth)(JNIEnv*, jobject, jboolean active) {
    app().outputBluetooth = active;
}
NATIVE(jboolean, startTiming)(JNIEnv*, jobject, jint offsetMs) { return app().startTiming(offsetMs); }
NATIVE(void, setTimingOffset)(JNIEnv*, jobject, jint offsetMs) { app().pendingOffsetMs = offsetMs; }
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
#endif
