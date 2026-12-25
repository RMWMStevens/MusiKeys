// The piano: plays recorded notes at other pitches, starts the left hand at its exact frame, and plays a
// tapped note at once. `render` runs in the sound callback: no allocation, locks, files or logs in it.
#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <vector>

#include "queue.h"
#include "song.h"

namespace musikeys {

struct Sample {
    std::vector<int16_t> data;  // mono
    int rate = 0;
    int pitch = 0;              // the MIDI note recorded
};

struct Piano {
    std::vector<Sample> samples;

    const Sample* nearest(int pitch) const {
        const Sample* best = nullptr;
        for (const auto& sample : samples) {
            if (!best || std::abs(sample.pitch - pitch) < std::abs(best->pitch - pitch)) best = &sample;
        }
        return best;
    }
};

struct TapNote {
    int pitch;
    float length;    // seconds
    int64_t tapNs;   // when the finger went down, 0 for a tap the app made itself
};

// When a tapped note started: its sound frame and the tap's own time
struct Started {
    int64_t frame;
    int64_t tapNs;
};

class Mixer {
public:
    static constexpr int kVoices = 32;

    // Call before the sound stream starts.
    void prepare(const Piano* piano, int sampleRate) {
        piano_ = piano;
        rate_ = sampleRate;
        for (auto& voice : voices_) voice.sample = nullptr;
        left_ = nullptr;
        song_.store(nullptr, std::memory_order_release);
    }

    // The left hand of `song` plays from `startFrame`, the frame at which song time is 0.
    void startSong(const Song* song, int64_t startFrame) {
        startFrame_.store(startFrame, std::memory_order_relaxed);
        song_.store(song, std::memory_order_release);
        generation_.fetch_add(1, std::memory_order_acq_rel);
    }

    // Fades the sound out and drops the rest of the song.
    void stop() { stops_.fetch_add(1, std::memory_order_acq_rel); }

    // From the touch thread, and from the draw thread for the taps the app makes itself
    void tap(const TapNote& note) { taps_.push(note); }
    void autoTap(const TapNote& note) { autoTaps_.push(note); }

    bool popStarted(Started& started) { return started_.pop(started); }

    // Fills `out` with `frames` mono frames; `firstFrame` is the stream position of the first one.
    void render(float* out, int frames, int64_t firstFrame) {
        std::fill(out, out + frames, 0.0f);
        const uint32_t stops = stops_.load(std::memory_order_acquire);
        const uint32_t generation = generation_.load(std::memory_order_acquire);
        if (stops != seenStops_) {
            seenStops_ = stops;
            for (auto& voice : voices_) release(voice);
            left_ = nullptr;
        }
        if (generation != seenGeneration_) {
            seenGeneration_ = generation;
            left_ = song_.load(std::memory_order_acquire);
            leftStart_ = startFrame_.load(std::memory_order_relaxed);
            nextLeft_ = 0;
        }
        TapNote note{};
        while (taps_.pop(note)) {
            play(note.pitch, note.length, 0);
            if (note.tapNs != 0) started_.push({firstFrame, note.tapNs});
        }
        while (autoTaps_.pop(note)) play(note.pitch, note.length, 0);
        while (left_ && nextLeft_ < left_->left.size()) {
            const Note& next = left_->left[nextLeft_];
            const int64_t frame = leftStart_ + std::llround(next.start * rate_);
            if (frame >= firstFrame + frames) break;
            play(next.pitch, next.length, static_cast<int>(std::max<int64_t>(0, frame - firstFrame)));
            ++nextLeft_;
        }
        for (auto& voice : voices_) mix(voice, out, frames);
        for (int i = 0; i < frames; ++i) out[i] = limit(out[i]);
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

    void release(Voice& voice) {
        if (!voice.sample) return;
        voice.held = 0;
        voice.fade = std::max(voice.fade, static_cast<float>(kGain / (kStopFade * rate_)));
    }

    void play(int pitch, double length, int delay) {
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
        const double step = std::pow(2.0, (pitch - sample->pitch) / 12.0) * sample->rate / rate_;
        // The score holds the pedal, so a note rings for at least a second
        const int64_t held = std::llround(std::max(1.0, length) * rate_);
        *free = {sample, 0, step, delay, held, kGain, static_cast<float>(kGain / (0.5 * rate_)), ++ages_};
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

    // Leaves quiet sound as it is and bends loud sound under 1, so many notes at once do not crackle
    static float limit(float x) {
        constexpr float knee = 0.7f;
        const float size = std::fabs(x);
        if (size <= knee) return x;
        const float over = (size - knee) / (1 - knee);
        return std::copysign(knee + (1 - knee) * over / (1 + over), x);
    }

    static constexpr float kGain = 0.6f;
    static constexpr double kStopFade = 0.1;  // seconds to silence when the song stops

    const Piano* piano_ = nullptr;
    int rate_ = 48000;
    std::array<Voice, kVoices> voices_{};
    uint64_t ages_ = 0;
    Queue<TapNote, 16> taps_;
    Queue<TapNote, 16> autoTaps_;
    Queue<Started, 512> started_;
    std::atomic<const Song*> song_{nullptr};
    std::atomic<int64_t> startFrame_{0};
    std::atomic<uint32_t> generation_{0};
    std::atomic<uint32_t> stops_{0};
    // Only the sound callback touches these
    const Song* left_ = nullptr;
    int64_t leftStart_ = 0;
    size_t nextLeft_ = 0;
    uint32_t seenGeneration_ = 0;
    uint32_t seenStops_ = 0;
};

// The first frame of a recording that can be heard: the silence before a note adds straight to the delay.
inline size_t soundStart(const std::vector<int16_t>& data) {
    int peak = 0;
    for (const int16_t value : data) peak = std::max(peak, std::abs(static_cast<int>(value)));
    const int threshold = std::max(1, peak / 100);
    size_t i = 0;
    while (i < data.size() && std::abs(static_cast<int>(data[i])) < threshold) ++i;
    return i;
}

}  // namespace musikeys
