// The one sound stream, open while the app is in front. It plays silence between songs.
#pragma once

#include <oboe/Oboe.h>

#include <atomic>
#include <memory>
#include <mutex>
#include <vector>

#include "core/mixer.h"

namespace musikeys {

struct Timestamp {
    int64_t frame;  // this stream frame
    int64_t ns;     // is heard at this moment (CLOCK_MONOTONIC)
};

class Audio : public oboe::AudioStreamDataCallback, public oboe::AudioStreamErrorCallback {
public:
    Audio(Mixer& mixer, const Piano& piano) : mixer_(mixer), piano_(piano) {}

    bool open();
    void close();

    int sampleRate() const { return rate_.load(); }
    int64_t framesWritten() const { return frames_.load(); }

    // Never waits: returns false while the stream is opened or closed, or has no timestamp yet.
    bool timestamp(Timestamp& out);

    int xruns();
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

    static constexpr int kBlock = 1024;

    Mixer& mixer_;
    const Piano& piano_;
    std::mutex lock_;  // for opening, closing and questions from other threads; the callback never takes it
    std::shared_ptr<oboe::AudioStream> stream_;
    std::unique_ptr<oboe::LatencyTuner> tuner_;
    std::atomic<int64_t> frames_{0};
    std::atomic<int> rate_{48000};
    std::atomic<bool> disconnected_{false};
    bool wanted_ = false;
    float block_[kBlock]{};
};

}  // namespace musikeys
