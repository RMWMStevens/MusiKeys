// The clock the sound, the drawing and the taps are timed on
#pragma once

#include <cstdint>
#include <ctime>

namespace musikeys {

inline int64_t monotonicNs() {
    timespec time{};
    clock_gettime(CLOCK_MONOTONIC, &time);
    return static_cast<int64_t>(time.tv_sec) * 1'000'000'000 + time.tv_nsec;
}

}  // namespace musikeys
