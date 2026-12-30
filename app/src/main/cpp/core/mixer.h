// The piano: plays recorded notes at other pitches, starts the notes that play by themselves at their exact
// frame, and plays a tapped tile at once. `render` runs in the sound callback: no allocation, locks, files or
// logs in it.
#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <utility>
#include <vector>

#include "limiter.h"
#include "queue.h"
#include "song.h"
#include "tempo.h"

namespace musikeys {

struct Sample {
    std::vector<int16_t> data;  // mono
    int rate = 0;
    int pitch = 0;              // the MIDI note recorded
};

struct Piano {
    std::vector<Sample> samples;

    // Of two recordings as far from the pitch, the lower one: the piano files come in no fixed order
    const Sample* nearest(int pitch) const {
        const auto rank = [pitch](const Sample& sample) {
            return std::pair(std::abs(sample.pitch - pitch), sample.pitch);
        };
        const Sample* best = nullptr;
        for (const auto& sample : samples) {
            if (!best || rank(sample) < rank(*best)) best = &sample;
        }
        return best;
    }
};

// How long a note sounds at 100% speed: with the pedal of the score at least a second, without it notes must not
// blur. The mixer plays it so, and loudness.h predicts each song's level from it
inline double heldSeconds(const Note& note, bool pedal) { return std::max(pedal ? 1.0 : 0.3, note.length); }
inline double fadeSeconds(bool pedal) { return pedal ? 0.5 : 0.2; }

// The first frame of a recording that can be heard: the silence before a note adds straight to the delay.
inline size_t soundStart(const std::vector<int16_t>& data) {
    int peak = 0;
    for (const int16_t value : data) peak = std::max(peak, std::abs(static_cast<int>(value)));
    const int threshold = std::max(1, peak / 100);
    size_t i = 0;
    while (i < data.size() && std::abs(static_cast<int>(data[i])) < threshold) ++i;
    return i;
}

// Adds a recorded note to the piano, without the silence before it. Both ends ramp to silence, or they click: the
// trim cuts into the sound, and some recordings stop while they still sound.
inline void addSample(Piano& piano, int pitch, int rate, const int16_t* data, size_t frames) {
    Sample sample;
    sample.data.assign(data, data + frames);
    sample.data.erase(sample.data.begin(), sample.data.begin() + static_cast<std::ptrdiff_t>(soundStart(sample.data)));
    sample.data.shrink_to_fit();
    const size_t size = sample.data.size();
    const auto ramp = [&sample](size_t at, size_t step, size_t length) {
        sample.data[at] = static_cast<int16_t>(sample.data[at] * static_cast<double>(step) / static_cast<double>(length));
    };
    const size_t in = std::min(size, static_cast<size_t>(rate) / 1000);    // 1 ms
    const size_t out = std::min(size, static_cast<size_t>(rate) / 50);     // 20 ms
    for (size_t i = 0; i < in; ++i) ramp(i, i, in);
    for (size_t i = 0; i < out; ++i) ramp(size - 1 - i, i, out);
    sample.rate = rate;
    sample.pitch = pitch;
    piano.samples.push_back(std::move(sample));
}

// Returns the MIDI note of a file name such as "D#4vH.flac", or -1.
inline int pitchOf(const char* name) {
    static constexpr int semitones[] = {9, 11, 0, 2, 4, 5, 7};  // A to G
    if (name[0] < 'A' || name[0] > 'G') return -1;
    int semitone = semitones[name[0] - 'A'];
    int i = 1;
    if (name[i] == '#') {
        ++semitone;
        ++i;
    }
    if (name[i] < '0' || name[i] > '9') return -1;
    return 12 * (name[i] - '0' + 1) + semitone;
}

// One tap: all notes of its tile start at the same frame
struct Tap {
    const SongTile* tile;
    int64_t tapNs;  // when the finger went down, 0 for a tap the app made itself
};

// When a tapped tile started: its sound frame and the tap's own time
struct Started {
    int64_t frame;
    int64_t tapNs;
};

// How the mixer treats the tiles' notes:
// Play: the player taps them. Listen: every note plays by itself and `listening` follows it.
// Automatic: every note plays by itself (Bluetooth mode, the Timing screen), and nothing follows it. In a song
// that waits for its first tap, that tap plays the first tile.
enum class SongMode { Play, Listen, Automatic };

class Mixer {
public:
    static constexpr int kVoices = 32;

    // Call before the sound stream starts.
    void prepare(const Piano* piano, int sampleRate) {
        piano_ = piano;
        rate_ = sampleRate;
        limiter_.prepare(sampleRate);
        for (auto& voice : voices_) voice.sample = nullptr;
        playing_ = nullptr;
        song_.store(nullptr, std::memory_order_release);
        listening_.store(0, std::memory_order_release);
    }

    // As `startFrame`: the song waits for the first tap, which is the tap of its first tile. So far ahead that no
    // note is due until then
    static constexpr int64_t kAtFirstTap = INT64_MAX / 2;

    // The frame at which song time is 0, as it comes out; kAtFirstTap until the block that takes the first tap
    int64_t startFrame() const { return startFrame_.load(std::memory_order_acquire); }

    // The notes that play by themselves start from `startFrame`, the frame at which song time is 0. At a
    // speed above 1 every note comes sooner and rings shorter, at the same pitch; with a rising speed each
    // one by the speed at its start. The song must stay as long as the mixer lives.
    void startSong(const Song* song, int64_t startFrame, Tempo tempo = {}, SongMode mode = SongMode::Play) {
        startFrame_.store(startFrame, std::memory_order_relaxed);
        from_.store(tempo.from, std::memory_order_relaxed);
        to_.store(tempo.to, std::memory_order_relaxed);
        until_.store(tempo.until, std::memory_order_relaxed);
        mode_.store(mode, std::memory_order_relaxed);
        song_.store(song, std::memory_order_release);
        const uint32_t generation = generation_.fetch_add(1, std::memory_order_acq_rel) + 1;
        listening_.store(mode == SongMode::Listen ? generation : 0, std::memory_order_release);
    }

    // True from a start in SongMode::Listen until the last note has faded, or `stop`.
    bool listening() const { return listening_.load(std::memory_order_acquire) != 0; }

    // Fades the sound out and drops the rest of the song.
    void stop() {
        // Also drops a song started just before, which `render` has not taken yet
        song_.store(nullptr, std::memory_order_release);
        stops_.fetch_add(1, std::memory_order_acq_rel);
        listening_.store(0, std::memory_order_release);
    }

    // From the touch thread, and from the draw thread for the taps the app makes itself. The tile must stay
    // as long as the mixer lives.
    void tap(const SongTile& tile, int64_t tapNs) { taps_.push({&tile, tapNs}); }
    void autoTap(const SongTile& tile) { autoTaps_.push({&tile, 0}); }

    bool popStarted(Started& started) { return started_.pop(started); }

    // For the tests, on the thread that renders: notes sounding now, notes cut off to make room, and the
    // frames by which the sound comes out after its block (`startFrame` and `Started` already count them in)
    int delay() const { return limiter_.delay(); }
    int sounding() const {
        return static_cast<int>(std::count_if(voices_.begin(), voices_.end(),
                                              [](const Voice& voice) { return voice.sample != nullptr; }));
    }
    int cutOff() const { return cutOff_; }

    // Fills `out` with `frames` mono frames; `firstFrame` is the stream position of the first one.
    void render(float* out, int frames, int64_t firstFrame) {
        std::fill(out, out + frames, 0.0f);
        const uint32_t stops = stops_.load(std::memory_order_acquire);
        const uint32_t generation = generation_.load(std::memory_order_acquire);
        if (stops != seenStops_) {
            seenStops_ = stops;
            // A tap that waits came before the stop (a right and a wrong finger at once): start it first, so
            // the stop fades it too
            startTaps(firstFrame);
            for (auto& voice : voices_) release(voice);
            playing_ = nullptr;
        }
        if (generation != seenGeneration_) {
            seenGeneration_ = generation;
            playing_ = song_.load(std::memory_order_acquire);
            playingStart_ = startFrame_.load(std::memory_order_relaxed);
            tempoNow_ = Tempo{};
            tempoNow_.from = from_.load(std::memory_order_relaxed);
            tempoNow_.to = to_.load(std::memory_order_relaxed);
            tempoNow_.until = until_.load(std::memory_order_relaxed);
            nextLeft_ = 0;
            nextTile_ = 0;
            playsTiles_ = mode_.load(std::memory_order_relaxed) != SongMode::Play;
            if (playing_) {
                gain_ = playing_->gain;
                pedal_ = playing_->pedal;
            }
        }
        startTaps(firstFrame);
        // The frame within this block at which a note of the song starts, or -1 when it comes later. It starts
        // the limiter's delay early, so it comes out at its own frame
        const auto delayOf = [this, firstFrame, frames](double start) {
            const int64_t frame = playingStart_ + std::llround(tempoNow_.realAt(start) * rate_) - limiter_.delay();
            if (frame >= firstFrame + frames) return -1;
            return static_cast<int>(std::max<int64_t>(0, frame - firstFrame));
        };
        while (playing_ && nextLeft_ < playing_->left.size()) {
            const Note& next = playing_->left[nextLeft_];
            const int delay = delayOf(next.start);
            if (delay < 0) break;
            play(next, delay);
            ++nextLeft_;
        }
        while (playing_ && playsTiles_ && nextTile_ < playing_->tiles.size()) {
            const int delay = delayOf(playing_->tiles[nextTile_].start);
            if (delay < 0) break;
            play(playing_->tiles[nextTile_], delay);
            ++nextTile_;
        }
        for (auto& voice : voices_) mix(voice, out, frames);
        for (int i = 0; i < frames; ++i) out[i] = limiter_.next(out[i]);
        if (playing_ && playsTiles_ && nextLeft_ == playing_->left.size() && nextTile_ == playing_->tiles.size() &&
            sounding() == 0) {
            // Not when a newer song was started meanwhile
            uint32_t ended = seenGeneration_;
            listening_.compare_exchange_strong(ended, 0, std::memory_order_acq_rel);
        }
    }

private:
    struct Voice {
        const Sample* sample = nullptr;
        double position = 0;  // in the sample
        double step = 0;
        int delay = 0;        // frames before it starts
        int64_t held = 0;     // frames before it is released
        float gain = 0;
        float fade = 0;       // gain lost per frame once released
        uint64_t age = 0;
    };

    // Starts the tiles tapped since the last block, at its first frame
    void startTaps(int64_t firstFrame) {
        Tap tapped{};
        while (taps_.pop(tapped)) {
            startWaiting(firstFrame);
            play(*tapped.tile, 0);
            if (tapped.tapNs != 0) started_.push({firstFrame + limiter_.delay(), tapped.tapNs});
        }
        while (autoTaps_.pop(tapped)) {
            startWaiting(firstFrame);
            play(*tapped.tile, 0);
        }
    }

    // The first tap of a song that waits: the rest of it runs from this block
    void startWaiting(int64_t firstFrame) {
        if (!playing_ || playingStart_ != kAtFirstTap) return;
        nextTile_ = 1;  // the first tile is the one tapped
        playingStart_ =
            firstFrame + limiter_.delay() - std::llround(tempoNow_.realAt(playing_->tiles.front().start) * rate_);
        startFrame_.store(playingStart_, std::memory_order_release);
    }

    void release(Voice& voice) {
        if (!voice.sample) return;
        voice.held = 0;
        voice.fade = std::max(voice.fade, static_cast<float>(voice.gain / (kStopFade * rate_)));
    }

    void play(const SongTile& tile, int delay) {
        for (const Note& note : tile.notes) play(note, delay);
    }

    void play(const Note& note, int delay) {
        const int pitch = note.pitch;
        const double speed = tempoNow_.speedAt(note.start);
        const Sample* sample = piano_ ? piano_->nearest(pitch) : nullptr;
        if (!sample) return;
        Voice* free = &voices_[0];
        for (auto& voice : voices_) {
            if (!voice.sample) {
                free = &voice;
                break;
            }
            if (voice.age < free->age) free = &voice;
        }
        if (free->sample) ++cutOff_;
        const double step = std::pow(2.0, (pitch - sample->pitch) / 12.0) * sample->rate / rate_;
        // At a higher speed the note rings shorter, so the mix stays as clean as at 100%
        const int64_t held = std::llround(heldSeconds(note, pedal_) * rate_ / speed);
        const double fade = fadeSeconds(pedal_);
        // Above 100% more notes sound at once, and a short sample still rings its full natural length:
        // lower the gain, so the limiter stays as clean as at 100%
        const float gain = gain_ * static_cast<float>(std::min(1.0, 1.0 / speed));
        *free = {sample, 0, step, delay, held, gain,
                 static_cast<float>(gain * speed / (fade * rate_)), ++ages_};
    }

    void mix(Voice& voice, float* out, int frames) {
        if (!voice.sample) return;
        const int16_t* data = voice.sample->data.data();
        const auto size = static_cast<int64_t>(voice.sample->data.size());
        int i = std::min(voice.delay, frames);
        voice.delay -= i;
        for (; i < frames; ++i) {
            const auto index = static_cast<int64_t>(voice.position);
            if (index >= size || voice.gain <= 0) {
                voice.sample = nullptr;
                return;
            }
            const float t = static_cast<float>(voice.position - static_cast<double>(index));
            const float a = index > 0 ? data[index - 1] : 0.0f;
            const float b = data[index];
            const float c = index + 1 < size ? data[index + 1] : 0.0f;
            const float d = index + 2 < size ? data[index + 2] : 0.0f;
            // 4-point interpolation (Catmull-Rom)
            const float value = b + 0.5f * t * (c - a + t * (2 * a - 5 * b + 4 * c - d + t * (3 * (b - c) + d - a)));
            out[i] += value * voice.gain / 32768.0f;
            voice.position += voice.step;
            if (voice.held > 0) --voice.held; else voice.gain -= voice.fade;
        }
    }

    static constexpr double kStopFade = 0.1;  // seconds to silence when the song stops

    const Piano* piano_ = nullptr;
    int rate_ = 48000;
    std::array<Voice, kVoices> voices_{};
    uint64_t ages_ = 0;
    int cutOff_ = 0;
    Queue<Tap, 16> taps_;
    Queue<Tap, 16> autoTaps_;
    Queue<Started, 512> started_;
    Limiter limiter_;  // written by `prepare` before the stream starts, then only by `render`
    std::atomic<const Song*> song_{nullptr};
    std::atomic<int64_t> startFrame_{0};
    std::atomic<double> from_{1.0};  // the Tempo of the song started last
    std::atomic<double> to_{1.0};
    std::atomic<double> until_{0.0};
    std::atomic<SongMode> mode_{SongMode::Play};
    std::atomic<uint32_t> generation_{0};
    std::atomic<uint32_t> stops_{0};
    std::atomic<uint32_t> listening_{0};  // the generation listened to, 0 for none
    // Only the sound callback touches these
    const Song* playing_ = nullptr;
    int64_t playingStart_ = 0;
    Tempo tempoNow_;
    size_t nextLeft_ = 0;
    size_t nextTile_ = 0;
    bool playsTiles_ = false;
    uint32_t seenGeneration_ = 0;
    uint32_t seenStops_ = 0;
    float gain_ = 0.6f;
    bool pedal_ = true;
};

}  // namespace musikeys
