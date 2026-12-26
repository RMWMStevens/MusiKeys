// The rules: which tap hits which tile, and what counts as a mistake.
// Taps and lifts come from the touch thread and misses from the draw thread, so the state is one atomic number:
// no locks, and the two can never both decide about the same tile.
#pragma once

#include <algorithm>
#include <array>
#include <atomic>
#include <cstdint>

#include "song.h"
#include "tempo.h"

namespace musikeys {

enum class Reason : int { None = 0, Missed, TooEarly, TooLate, WrongColumn, Stopped, LetGo, Finished };

inline int percentFor(int hits, int total) { return total <= 0 ? 0 : hits * 100 / total; }

class Game {
public:
    static constexpr double kEarly = 0.200;     // a tap counts this long before its tile, in real seconds
    static constexpr double kLate = 0.120;      // and this long after it
    static constexpr double kGrace = 0.050;     // a tap or lift made in time may arrive this much later
    static constexpr double kLetGo = 0.300;     // a long tile may be let go this long before its end
    static constexpr double kTail = 1.5;        // the last note rings this long before the song ends, in real seconds
    static constexpr double kRingOut = 0.5;     // and a last held note this long after its end
    static constexpr int kMaxTiles = 4096;

    struct State {
        int next;       // the first tile not yet hit
        Reason reason;  // None while the song runs
        int wrong;      // the tile that went wrong, -1 for none
        bool held;      // the tile before `next` is a long one that does not count yet
        int finger;     // the finger that holds it

        int hits() const { return next - (held ? 1 : 0); }  // the tiles that count
    };

    // Returns false when the song has no tiles or more than the game can hold. With `hold`, a long tile
    // counts once the finger stayed down until kLetGo before its end.
    bool reset(const Song* song, Tempo tempo = {}, bool hold = false) {
        const auto count = song ? song->tiles.size() : 0;
        if (count == 0 || count > kMaxTiles) return false;
        song_ = song;
        tempo_ = tempo;
        hold_ = hold;
        for (auto& at : hitAt_) at.store(1e9f, std::memory_order_relaxed);
        state_.store(pack({0, Reason::None, -1, false, -1}), std::memory_order_release);
        return true;
    }

    State state() const { return unpack(state_.load(std::memory_order_acquire)); }

    int total() const { return song_ ? static_cast<int>(song_->tiles.size()) : 0; }

    // The song time at which a tile was hit; far in the future for a tile that was not.
    double hitTime(int tile) const { return hitAt_[static_cast<size_t>(tile)].load(std::memory_order_relaxed); }

    // A finger down in a column at a song time. Returns the tile it hit, or -1 (ignored, or a mistake).
    // The first tile starts the song: it waits for a tap in its column, at any time, and other taps do nothing.
    // `finger` tells which one it is, for `lift`.
    int tap(int column, double time, int finger = -1) {
        if (!song_) return -1;
        auto packed = state_.load(std::memory_order_acquire);
        while (true) {
            const State now = unpack(packed);
            if (now.reason != Reason::None || now.next >= total()) return -1;
            const SongTile& tile = song_->tiles[static_cast<size_t>(now.next)];
            double at = time;
            if (now.next == 0) {
                if (column != tile.column) return -1;
                at = tile.start;
            }
            const double late = tempo_.realAt(at) - tempo_.realAt(tile.start);
            State then = now;
            // The draw thread may not have seen yet that the held tile is done
            if (then.held && heldLongEnough(then.next - 1, at, 0)) then.held = false;
            if (late > kLate) {
                // "Too late" is only seen within kGrace of the late window: after that `update` has said "Missed"
                then.reason = column == tile.column ? Reason::TooLate : Reason::Missed;
            } else if (column != tile.column) {
                then.reason = Reason::WrongColumn;
            } else if (late < -kEarly) {
                then.reason = Reason::TooEarly;
            } else {
                then.next = now.next + 1;
                then.held = hold_ && tile.isLong();
                then.finger = finger;
                // Stored first, so the draw thread never sees a hit tile without its time
                hitAt_[static_cast<size_t>(now.next)].store(static_cast<float>(at), std::memory_order_relaxed);
            }
            if (then.reason != Reason::None) then.wrong = now.next;
            if (state_.compare_exchange_weak(packed, pack(then), std::memory_order_acq_rel)) {
                return then.reason == Reason::None ? now.next : -1;
            }
        }
    }

    // The finger lifts, or Android cancels its touch. Letting go of the held tile too early ends the song;
    // another finger changes nothing. Returns true when this ended the song.
    bool lift(int finger, double time) {
        if (!song_) return false;
        auto packed = state_.load(std::memory_order_acquire);
        while (true) {
            const State now = unpack(packed);
            if (now.reason != Reason::None || !now.held || now.finger != finger) return false;
            State then = now;
            if (heldLongEnough(now.next - 1, time, 0)) {
                then.held = false;
            } else {
                then.reason = Reason::LetGo;
                then.wrong = now.next - 1;
            }
            if (state_.compare_exchange_weak(packed, pack(then), std::memory_order_acq_rel)) {
                return then.reason != Reason::None;
            }
        }
    }

    // Called each frame with the song time now: counts a held tile that is done, ends the song on a missed
    // tile or after the last one.
    void update(double time) {
        if (!song_) return;
        auto packed = state_.load(std::memory_order_acquire);
        while (true) {
            const State now = unpack(packed);
            // Nothing is missed before the first tile's tap
            if (now.reason != Reason::None || now.next == 0) return;
            State then = now;
            // A lift made in time may still arrive, so the tile counts kGrace later
            if (then.held && heldLongEnough(then.next - 1, time, kGrace)) then.held = false;
            if (now.next < total()) {
                const double due = song_->tiles[static_cast<size_t>(now.next)].start;
                if (tempo_.realAt(time) - tempo_.realAt(due) > kLate + kGrace) {
                    then.reason = Reason::Missed;
                    then.wrong = now.next;
                }
            } else if (!then.held && tempo_.realAt(time) > endsAt()) {
                then.reason = Reason::Finished;
            }
            if (then.reason == now.reason && then.held == now.held) return;
            if (state_.compare_exchange_weak(packed, pack(then), std::memory_order_acq_rel)) return;
        }
    }

    // The X button, back, a phone call or leaving the app. Returns false when the song had already ended.
    bool stop() {
        auto packed = state_.load(std::memory_order_acquire);
        while (true) {
            State then = unpack(packed);
            if (then.reason != Reason::None) return false;
            then.reason = then.next >= total() && !then.held ? Reason::Finished : Reason::Stopped;
            if (state_.compare_exchange_weak(packed, pack(then), std::memory_order_acq_rel)) return true;
        }
    }

private:
    bool heldLongEnough(int tile, double time, double later) const {
        const SongTile& held = song_->tiles[static_cast<size_t>(tile)];
        return tempo_.realAt(time) >= tempo_.realAt(held.start + held.full) - kLetGo + later;
    }

    // Real seconds after song time 0 at which a song with every tile hit ends
    double endsAt() const {
        const SongTile& last = song_->tiles.back();
        const double tail = tempo_.realAt(last.start) + kTail;
        return hold_ && last.isLong() ? std::max(tail, tempo_.realAt(last.start + last.full) + kRingOut) : tail;
    }

    static uint64_t pack(State state) {
        return static_cast<uint64_t>(state.next & 0xFFFF) | static_cast<uint64_t>(state.reason) << 16 |
               static_cast<uint64_t>((state.wrong + 1) & 0xFFFF) << 32 |
               static_cast<uint64_t>((state.finger + 1) & 0xFF) << 48 | static_cast<uint64_t>(state.held) << 56;
    }

    static State unpack(uint64_t packed) {
        return {static_cast<int>(packed & 0xFFFF), static_cast<Reason>(packed >> 16 & 0xFF),
                static_cast<int>(packed >> 32 & 0xFFFF) - 1, (packed >> 56 & 1) != 0,
                static_cast<int>(packed >> 48 & 0xFF) - 1};
    }

    const Song* song_ = nullptr;
    Tempo tempo_;  // set in `reset` with `hold_`, read on the threads that call `tap`, `lift` and `update` after it
    bool hold_ = false;
    std::atomic<uint64_t> state_{0};
    std::array<std::atomic<float>, kMaxTiles> hitAt_{};
};

}  // namespace musikeys
