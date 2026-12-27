// Song time on the computer's clock. The sound hardware leads: its timestamps say when a sound frame is
// heard, and the song time follows them in small steps, never backwards; only while song time is below the
// `stillUntil` given to `snap` is a measurement taken at once. At a speed above 1 the song seconds run faster
// than the real ones; the pitch of the sound does not change. A position that cannot be right is not used.
#pragma once

#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdint>

#include "tempo.h"

namespace musikeys {

// How far the sound heard at `nowNs` is behind the `framesWritten` handed to the stream, in ms, by a timestamp
// that says frame `framePosition` is heard at `timeNs`. Below 0 when it says more was heard than was handed over
inline double soundBehindMs(int64_t framePosition, int64_t timeNs, int64_t nowNs, int64_t framesWritten,
                            int sampleRate) {
    const double heard = static_cast<double>(framePosition) + static_cast<double>(nowNs - timeNs) * sampleRate / 1e9;
    return (static_cast<double>(framesWritten) - heard) * 1000 / sampleRate;
}

// A position that can be right: at most 1 s behind, as Bluetooth is some tenths of a second, and at most 0.1 s
// ahead. A phone that reports another one is not believed
inline bool positionPlausible(double behindMs) { return behindMs <= 1000 && behindMs >= -100; }

class SongClock {
public:
    // The moment song frame 0 is heard, from a timestamp: frame `framePosition` is heard at `timeNs`.
    static int64_t originFrom(int64_t framePosition, int64_t timeNs, int64_t startFrame, int sampleRate) {
        return timeNs - static_cast<int64_t>(
            std::llround(static_cast<double>(framePosition - startFrame) * 1e9 / sampleRate));
    }

    void start(int64_t originNs, int64_t nowNs, Tempo tempo = {}) {
        tempo_ = tempo;
        target_ = originNs;
        lastNowNs_ = nowNs;
        origin_.store(originNs, std::memory_order_release);
    }

    // A new measurement of the origin. `advance` moves toward it.
    void observe(int64_t originNs) { target_ = originNs; }

    // Takes the last measurement at once when song time at `shownNs`, the moment the next frame is seen, is
    // below `stillUntil` both before and after: the song time up to which a jump is fine. A song passes its first
    // tile's time, as its tiles stand still until then
    void snap(int64_t shownNs, double stillUntil) {
        const double after = tempo_.songAt(static_cast<double>(shownNs - target_) / 1e9);
        if (at(shownNs) < stillUntil && after < stillUntil) origin_.store(target_, std::memory_order_release);
    }

    // Called each frame: eases toward the measured origin by at most 2% of the time that passed, so song
    // time still runs forward when the sound turns out slower.
    void advance(int64_t nowNs) {
        const int64_t step = std::max<int64_t>(0, nowNs - lastNowNs_) / 50;
        lastNowNs_ = std::max(lastNowNs_, nowNs);
        const int64_t origin = origin_.load(std::memory_order_relaxed);
        origin_.store(origin + std::clamp(target_ - origin, -step, step), std::memory_order_release);
    }

    // Song time at a touch or a drawn frame, with the timing offset: the sound is heard that much later than
    // the clock says
    double atWithOffset(int64_t ns, int64_t offsetNs) const { return at(ns - offsetNs); }

    // Song time at a moment on the computer's clock. Safe from any thread.
    double at(int64_t ns) const {
        return tempo_.songAt(static_cast<double>(ns - origin_.load(std::memory_order_acquire)) / 1e9);
    }

private:
    std::atomic<int64_t> origin_{0};
    Tempo tempo_;  // set in `start` before the origin is published
    int64_t target_ = 0;
    int64_t lastNowNs_ = 0;
};

}  // namespace musikeys
