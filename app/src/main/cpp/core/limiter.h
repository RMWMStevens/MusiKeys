// Turns the whole sound down smoothly before a peak, so no sample passes the ceiling, and back up after it.
// It has to see a peak coming, so the sound comes out `delay` frames later. Runs in the sound callback.
#pragma once

#include <algorithm>
#include <array>
#include <cmath>

namespace musikeys {

class Limiter {
public:
    static constexpr float kCeiling = 0.95f;
    static constexpr double kLookAhead = 0.0015;  // seconds: how far it sees ahead
    // Seconds from silence back to full, in even steps: a small dip is back sooner. A way up that slows down
    // near the top keeps soft songs turned down too long to stay within 2 dB of the loud ones
    static constexpr double kRelease = 0.12;
    static constexpr int kMaxDelay = 288;  // frames of kLookAhead at 192 kHz

    // Forgets all sound. Call before the first `next`.
    void prepare(int rate) {
        delay_ = std::min(kMaxDelay, static_cast<int>(std::lround(kLookAhead * rate)));
        rise_ = 1 / (kRelease * rate);
        sound_.fill(0);
        need_.fill(1);
        gains_.fill(1);
        sum_ = delay_ + 1;
        held_ = 1;
        loud_ = 0;
        at_ = 0;
    }

    int delay() const { return delay_; }

    // Takes one sample in and gives the one of `delay` frames ago, turned down as far as needed
    float next(float in) {
        const int size = delay_ + 1;
        const float peak = std::fabs(in);
        sound_[at_] = in;
        need_[at_] = peak > kCeiling ? kCeiling / peak : 1.0f;
        if (peak > kCeiling) loud_ = size; else if (loud_ > 0) --loud_;
        // The lowest gain any sample in the window needs: taken at once, and let go slowly
        const float lowest = loud_ > 0 ? *std::min_element(need_.begin(), need_.begin() + size) : 1.0f;
        held_ = std::min<double>(lowest, held_ + rise_);
        // The average over the window smooths the step down, and is still low enough at the peak
        const auto gain = static_cast<float>(held_);
        sum_ += static_cast<double>(gain) - gains_[at_];
        gains_[at_] = gain;
        at_ = at_ + 1 == size ? 0 : at_ + 1;
        // The oldest sound in the ring, `delay` frames old, now sits at `at_`
        return sound_[at_] * static_cast<float>(sum_ / size);
    }

private:
    int delay_ = 0;
    double rise_ = 0;
    double held_ = 1;
    double sum_ = 1;  // of `gains_`
    int loud_ = 0;    // samples for which the window still holds one over the ceiling
    int at_ = 0;
    std::array<float, kMaxDelay + 1> sound_{};
    std::array<float, kMaxDelay + 1> need_{};
    std::array<float, kMaxDelay + 1> gains_{};
};

}  // namespace musikeys
