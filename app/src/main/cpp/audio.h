// The one sound stream, open while the app is in front. It plays silence between songs.
#pragma once

#include <oboe/Oboe.h>

#include <atomic>
#include <cstdint>
#include <functional>
#include <limits>
#include <memory>
#include <mutex>

#include "core/buffer.h"
#include "core/mixer.h"

namespace musikeys {

struct Timestamp {
    int64_t frame;  // this stream frame
    int64_t ns;     // is heard at this moment (CLOCK_MONOTONIC)
};

class Audio : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
public:
    Audio(Mixer& mixer, const Piano& piano) : mixer_(mixer), piano_(piano) {}

    // Set by the app: called on an Oboe thread when the stream's route changes
    std::function<void()> onRouteChange;

    bool open();
    void close();

    int sampleRate() const { return rate_.load(); }
    int64_t framesWritten() const { return frames_.load(); }

    // Never waits: returns false, and leaves `out`, while the stream is opened or closed, has no timestamp yet, or
    // reports a position that cannot be right.
    bool timestamp(Timestamp& out);

    // How far the sound was behind at the last position the phone gave, in ms; no number without one
    double behindMs() const { return behindMs_.load(std::memory_order_relaxed); }
    // Positions refused since `forgetPositions`
    int refused() const { return refused_.load(std::memory_order_relaxed); }
    // How far behind the first refused one was, in ms
    double firstRefusedMs() const { return firstRefusedMs_.load(std::memory_order_relaxed); }
    void forgetPositions() {
        behindMs_ = std::numeric_limits<double>::quiet_NaN();
        refused_ = 0;
    }

#ifdef MUSIKEYS_AUTOPLAY
    // A wrong position on purpose: none for 9 s, then one that counts from 0 again
    void faultPosition(int64_t nowNs) { faultFromNs_ = nowNs + 9'000'000'000; }
#endif

    // The stream's dropouts as the sound callback last saw them: asking never waits
    int dropouts() const { return dropouts_.load(std::memory_order_relaxed); }

    // The buffer's size in bursts, 4, and up to 8 once it grew: every stream opens at that size. `keepBursts`
    // gives what an earlier start of the app saw, before the first `open`
    int bursts() const { return bursts_.load(); }
    void keepBursts(int bursts) { bursts_ = burstsToKeep(bursts_.load(), bursts, 1); }

    int bufferFrames();
    bool exclusive();

    // The output device the stream plays to, as AudioManager knows it; 0 when no stream is open
    int deviceId();

    // True once after the sound device went away, such as a headset being unplugged
    bool takeDisconnect() { return disconnected_.exchange(false); }

    oboe::DataCallbackResult onAudioReady(oboe::AudioStream* stream, void* data, int32_t count) override;
    void onErrorAfterClose(oboe::AudioStream* stream, oboe::Result error) override;

private:
    bool openLocked();

    // Oboe holds the routing callback by shared_ptr, so it cannot be this Audio itself
    class Routing final : public oboe::AudioStreamRoutingCallback {
    public:
        explicit Routing(Audio& audio) : audio_(audio) {}
        void onRoutingChanged(oboe::AudioStream*, const int32_t*, int32_t) override {
            if (audio_.onRouteChange) audio_.onRouteChange();
        }

    private:
        Audio& audio_;
    };

    static constexpr int kBlock = 1024;

    Mixer& mixer_;
    const Piano& piano_;
    std::shared_ptr<Routing> routing_{std::make_shared<Routing>(*this)};
    std::mutex lock_;  // for opening, closing and questions from other threads; the callback never takes it
    std::shared_ptr<oboe::AudioStream> stream_;
    std::unique_ptr<oboe::LatencyTuner> tuner_;
    std::atomic<int64_t> frames_{0};
    std::atomic<int> rate_{48000};
    std::atomic<bool> disconnected_{false};
    std::atomic<int> dropouts_{0};
    std::atomic<int> bursts_{kMinBursts};
    std::atomic<double> behindMs_{std::numeric_limits<double>::quiet_NaN()};
    std::atomic<int> refused_{0};
    std::atomic<double> firstRefusedMs_{0};
#ifdef MUSIKEYS_AUTOPLAY
    std::atomic<int64_t> faultFromNs_{0};  // 0 without the fault
    int64_t faultPosition_ = 0;            // the real position when the fault started, guarded by `lock_`
#endif
    int burst_ = 0;  // frames of one burst of the stream now
    int opened_ = 0;  // its buffer size at the open: over it, the tuner grew it
    bool wanted_ = false;
    float block_[kBlock]{};
};

}  // namespace musikeys
