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

// The dropouts of a song, and where the first came, in percent. `start` is called before the song's first frame,
// `see` by the draw thread, and the rest at the song's end.
class Dropouts {
public:
    static constexpr int kNoted = 5;

    // At the start of a song, with the stream's count of dropouts until then
    void start(int count) {
        from_ = count;
        seen_ = count;
        noted_ = 0;
    }

    // Since the start of the song, with the stream's count now. Never below what was seen: a stream that was
    // opened again counts from 0
    int count(int streamCount) const { return std::max(streamCount, seen_.load()) - from_; }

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
    int from_ = 0;
    std::atomic<int> seen_{0};
    std::atomic<int> noted_{0};
    std::array<std::atomic<int>, kNoted> at_{};
};

}  // namespace musikeys
