// The rules: which tap hits which tile, and what counts as a mistake.
// Taps come from the touch thread and misses from the draw thread, so the state is one atomic number:
// no locks, and the two can never both decide about the same tile.
#pragma once

#include <array>
#include <atomic>
#include <cstdint>

#include "song.h"

namespace musikeys {

enum class Reason : int { None = 0, Missed, TooEarly, TooLate, WrongColumn, Stopped, Finished };

inline int percentFor(int hits, int total) { return total <= 0 ? 0 : hits * 100 / total; }

class Game {
public:
    static constexpr double kEarly = 0.200;     // a tap counts this long before its tile, in real seconds
    static constexpr double kLate = 0.120;      // and this long after it
    static constexpr double kGrace = 0.050;     // a tap made in time may arrive this much later, in real seconds
    static constexpr double kTail = 1.5;        // the last note rings this long before the song ends, in real seconds
    static constexpr int kMaxTiles = 4096;

    struct State {
        int next;       // the first tile not yet hit
        Reason reason;  // None while the song runs
        int wrong;      // the tile that went wrong, -1 for none
    };

    // Returns false when the song has no tiles or more than the game can hold.
    bool reset(const Song* song, double speed = 1.0) {
        const auto count = song ? song->tiles.size() : 0;
        if (count == 0 || count > kMaxTiles) return false;
        song_ = song;
        speed_ = speed;
        for (auto& at : hitAt_) at.store(1e9f, std::memory_order_relaxed);
        state_.store(pack({0, Reason::None, -1}), std::memory_order_release);
        return true;
    }

    State state() const { return unpack(state_.load(std::memory_order_acquire)); }

    int total() const { return song_ ? static_cast<int>(song_->tiles.size()) : 0; }

    // The song time at which a tile was hit; far in the future for a tile that was not.
    double hitTime(int tile) const { return hitAt_[static_cast<size_t>(tile)].load(std::memory_order_relaxed); }

    // A finger down in a column at a song time. Returns the tile it hit, or -1 (ignored, or a mistake).
    // The first tile starts the song: it waits for a tap in its column, at any time, and other taps do nothing.
    int tap(int column, double time) {
        if (!song_) return -1;
        auto packed = state_.load(std::memory_order_acquire);
        while (true) {
            const State now = unpack(packed);
            if (now.reason != Reason::None || now.next >= total()) return -1;
            const SongTile& tile = song_->tiles[static_cast<size_t>(now.next)];
            if (now.next == 0) {
                if (column != tile.column) return -1;
                time = tile.start;
            }
            const double late = time - tile.start;
            State then = now;
            if (late > kLate * speed_) {
                // "Too late" is only seen within kGrace of the late window: after that `update` has said "Missed"
                then.reason = column == tile.column ? Reason::TooLate : Reason::Missed;
            } else if (column != tile.column) {
                then.reason = Reason::WrongColumn;
            } else if (late < -kEarly * speed_) {
                then.reason = Reason::TooEarly;
            } else {
                then.next = now.next + 1;
                // Stored first, so the draw thread never sees a hit tile without its time
                hitAt_[static_cast<size_t>(now.next)].store(static_cast<float>(time), std::memory_order_relaxed);
            }
            if (then.reason != Reason::None) then.wrong = now.next;
            if (state_.compare_exchange_weak(packed, pack(then), std::memory_order_acq_rel)) {
                return then.reason == Reason::None ? now.next : -1;
            }
        }
    }

    // Called each frame with the song time now: ends the song on a missed tile or after the last one.
    void update(double time) {
        if (!song_) return;
        auto packed = state_.load(std::memory_order_acquire);
        while (true) {
            const State now = unpack(packed);
            // Nothing is missed before the first tile's tap
            if (now.reason != Reason::None || now.next == 0) return;
            State then = now;
            if (now.next < total()) {
                if (time <= song_->tiles[static_cast<size_t>(now.next)].start + (kLate + kGrace) * speed_) return;
                then.reason = Reason::Missed;
                then.wrong = now.next;
            } else {
                if (time <= song_->tiles.back().start + kTail * speed_) return;
                then.reason = Reason::Finished;
            }
            if (state_.compare_exchange_weak(packed, pack(then), std::memory_order_acq_rel)) return;
        }
    }

    // The X button, back, a phone call or leaving the app. Returns false when the song had already ended.
    bool stop() {
        auto packed = state_.load(std::memory_order_acquire);
        while (true) {
            State then = unpack(packed);
            if (then.reason != Reason::None) return false;
            then.reason = then.next >= total() ? Reason::Finished : Reason::Stopped;
            if (state_.compare_exchange_weak(packed, pack(then), std::memory_order_acq_rel)) return true;
        }
    }

private:
    static uint64_t pack(State state) {
        return static_cast<uint64_t>(state.next & 0xFFFF) | static_cast<uint64_t>(state.reason) << 16 |
               static_cast<uint64_t>((state.wrong + 1) & 0xFFFF) << 32;
    }

    static State unpack(uint64_t packed) {
        return {static_cast<int>(packed & 0xFFFF), static_cast<Reason>(packed >> 16 & 0xFF),
                static_cast<int>(packed >> 32 & 0xFFFF) - 1};
    }

    const Song* song_ = nullptr;
    double speed_ = 1.0;  // set in `reset`, read on the threads that call `tap` and `update` after it
    std::atomic<uint64_t> state_{0};
    std::array<std::atomic<float>, kMaxTiles> hitAt_{};
};

}  // namespace musikeys
