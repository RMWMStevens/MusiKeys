// How song time runs against real time: at one speed, or rising evenly in real time until a song time. A speed
// is in song seconds per real second, 1.0 for Normal
#pragma once

#include <cmath>

namespace musikeys {

struct Tempo {
    double from = 1.0;   // speed at song time 0, and before it
    double to = 1.0;     // speed from `until` on
    double until = 0.0;  // the song time at which `to` is reached, in song seconds

    Tempo() = default;
    Tempo(double speed) : from(speed), to(speed) {}  // NOLINT: a plain number is one speed
    Tempo(double start, double end, double songSeconds)
        : from(start), to(songSeconds > 0 ? end : start), until(songSeconds > 0 ? songSeconds : 0) {}

    double speedAt(double song) const {
        if (from == to || song <= 0) return from;
        return song >= until ? to : std::sqrt(from * from + 2 * rise() * song);
    }

    // Real seconds after song time 0 at which the song reaches `song`
    double realAt(double song) const {
        if (from == to || song <= 0) return song / from;
        if (song < until) return 2 * song / (from + speedAt(song));
        return rampSeconds() + (song - until) / to;
    }

    // The song time `real` seconds after song time 0
    double songAt(double real) const {
        if (from == to || real <= 0) return real * from;
        const double ramp = rampSeconds();
        if (real < ramp) return from * real + (to - from) / ramp * real * real / 2;
        return until + to * (real - ramp);
    }

private:
    double rise() const { return (to * to - from * from) / (2 * until); }  // speed² per song second, halved
    double rampSeconds() const { return 2 * until / (from + to); }
};

}  // namespace musikeys
