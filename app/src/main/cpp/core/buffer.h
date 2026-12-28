// The sound buffer: the size every stream opens at, and where in a song the sound dropped out
#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <string>

namespace musikeys {

constexpr int kMinBursts = 4;  // the smallest buffer, so a phone rarely drops out before it grows
constexpr int kMaxBursts = 8;  // and the most one that grew is opened at again

// How many bursts the next stream opens with: `kept` until now, `frames` of `burst` each in use
inline int burstsToKeep(int kept, int frames, int burst) {
    const int used = burst > 0 ? (frames + burst - 1) / burst : 0;
    return std::clamp(std::max(kept, used), kMinBursts, kMaxBursts);
}

// Where in the song the first dropouts came, in percent. Written by the draw thread, read at the song's end.
class Dropouts {
public:
    static constexpr int kNoted = 5;

    // At the start of a song, with the stream's count of dropouts until then
    void start(int count) {
        seen_ = count;
        noted_ = 0;
    }

    // The stream's count now, and how far the song is
    void see(int count, int percent) {
        for (; seen_ < count; ++seen_) {
            const int next = noted_.load();
            if (next >= kNoted) continue;
            at_[static_cast<size_t>(next)] = percent;
            noted_ = next + 1;
        }
    }

    // For the log line: " at 12% 40%", empty without a dropout
    std::string places() const {
        std::string text;
        for (int i = 0; i < noted_.load(); ++i) {
            text += (i ? " " : " at ") + std::to_string(at_[static_cast<size_t>(i)].load()) + "%";
        }
        return text;
    }

private:
    int seen_ = 0;
    std::atomic<int> noted_{0};
    std::array<std::atomic<int>, kNoted> at_{};
};

}  // namespace musikeys
