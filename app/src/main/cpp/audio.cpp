#include "audio.h"

#include <android/log.h>

#include <algorithm>

#include "core/clock.h"
#include "renderer.h"  // monotonicNs

namespace musikeys {

bool Audio::open() {
    std::lock_guard<std::mutex> guard(lock_);
    wanted_ = true;
    return stream_ || openLocked();
}

bool Audio::openLocked() {
    oboe::AudioStreamBuilder builder;
    // The phone's own sample rate is not set here: asking for another one adds delay
    builder.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Exclusive)
        ->setUsage(oboe::Usage::Game)
        ->setContentType(oboe::ContentType::Music)
        ->setFormat(oboe::AudioFormat::Float)
        ->setFormatConversionAllowed(true)
        ->setChannelCount(oboe::ChannelCount::Stereo)
        ->setDataCallback(this)
        ->setErrorCallback(this)
        ->setRoutingCallback(routing_);
    std::shared_ptr<oboe::AudioStream> stream;
    const oboe::Result result = builder.openStream(stream);
    if (result != oboe::Result::OK) {
        __android_log_print(ANDROID_LOG_ERROR, "MusiKeys", "The sound stream did not open: %s",
                            oboe::convertToText(result));
        return false;
    }
    stream->setPerformanceHintEnabled(true);
    burst_ = stream->getFramesPerBurst();
    tuner_ = std::make_unique<oboe::LatencyTuner>(*stream);
    // The tuner goes back to its own minimum of 2 bursts when it resets, so that is set too
    const int size = burst_ * bursts_.load();
    tuner_->setMinimumBufferSize(size);
    stream->setBufferSizeInFrames(size);
    opened_ = stream->getBufferSizeInFrames();
    dropouts_ = 0;
    frames_ = 0;
    rate_ = stream->getSampleRate();
    mixer_.prepare(&piano_, stream->getSampleRate());
    const oboe::Result started = stream->requestStart();
    if (started != oboe::Result::OK) {
        __android_log_print(ANDROID_LOG_ERROR, "MusiKeys", "The sound stream did not start: %s",
                            oboe::convertToText(started));
        tuner_.reset();
        stream->close();
        return false;
    }
    // Kept only once it runs, so the next `open` tries again
    stream_ = stream;
    return true;
}

void Audio::close() {
    std::lock_guard<std::mutex> guard(lock_);
    wanted_ = false;
    if (!stream_) return;
    stream_->stop();
    stream_->close();
    tuner_.reset();
    stream_.reset();
}

bool Audio::timestamp(Timestamp& out) {
    std::unique_lock<std::mutex> guard(lock_, std::try_to_lock);
    if (!guard.owns_lock() || !stream_) return false;
    const auto result = stream_->getTimestamp(CLOCK_MONOTONIC);
    if (!result) return false;
    int64_t position = result.value().position;
    const int64_t now = monotonicNs();
#ifdef MUSIKEYS_AUTOPLAY
    if (const int64_t from = faultFromNs_.load(); from != 0) {
        if (now < from) return false;
        if (faultPosition_ == 0) faultPosition_ = position;
        position -= faultPosition_;
    }
#endif
    const double behind = soundBehindMs(position, result.value().timestamp, now, frames_.load(), rate_.load());
    behindMs_ = behind;
    if (!positionPlausible(behind)) {
        if (refused_ == 0) firstRefusedMs_ = behind;
        ++refused_;
        return false;
    }
    out = {position, result.value().timestamp};
    return true;
}

int Audio::bufferFrames() {
    std::lock_guard<std::mutex> guard(lock_);
    return stream_ ? stream_->getBufferSizeInFrames() : 0;
}

bool Audio::exclusive() {
    std::lock_guard<std::mutex> guard(lock_);
    return stream_ && stream_->getSharingMode() == oboe::SharingMode::Exclusive;
}

int Audio::deviceId() {
    std::lock_guard<std::mutex> guard(lock_);
    return stream_ ? stream_->getDeviceId() : 0;
}

oboe::DataCallbackResult Audio::onAudioReady(oboe::AudioStream* stream, void* data, int32_t count) {
    auto* out = static_cast<float*>(data);
    const int channels = stream->getChannelCount();
    int64_t frame = frames_.load(std::memory_order_relaxed);
    for (int32_t done = 0; done < count;) {
        const int size = std::min(kBlock, count - done);
        mixer_.render(block_, size, frame);
        for (int i = 0; i < size; ++i) {
            for (int c = 0; c < channels; ++c) *out++ = block_[i];
        }
        done += size;
        frame += size;
    }
    frames_.store(frame, std::memory_order_release);
    if (tuner_) tuner_->tune();
    const auto dropped = stream->getXRunCount();
    if (dropped) dropouts_.store(dropped.value(), std::memory_order_relaxed);
    const int frames = stream->getBufferSizeInFrames();
    if (frames > opened_) bursts_ = burstsToKeep(bursts_.load(std::memory_order_relaxed), frames, burst_);
    return oboe::DataCallbackResult::Continue;
}

void Audio::onErrorAfterClose(oboe::AudioStream* failed, oboe::Result error) {
    if (error != oboe::Result::ErrorDisconnected) {
        __android_log_print(ANDROID_LOG_ERROR, "MusiKeys", "The sound stream failed: %s", oboe::convertToText(error));
    }
    std::lock_guard<std::mutex> guard(lock_);
    // A late call for a stream that was closed since: the one that runs now is fine
    if (failed != stream_.get()) return;
    disconnected_ = true;
    tuner_.reset();
    stream_.reset();
    if (wanted_) openLocked();
}

}  // namespace musikeys
