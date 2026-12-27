#include "renderer.h"
#include "core/game.h"
#include "core/light.h"

#include <android/log.h>
#include <malloc.h>
#include <swappy/swappyGL.h>
#include <swappy/swappyGL_extra.h>
#include <sys/resource.h>

#include <algorithm>
#include <cmath>
#include <ctime>

namespace musikeys {

int64_t monotonicNs() {
    timespec time{};
    clock_gettime(CLOCK_MONOTONIC, &time);
    return static_cast<int64_t>(time.tv_sec) * 1'000'000'000 + time.tv_nsec;
}

namespace {

constexpr int64_t kPeriodNs = 8'333'333;  // 120 frames a second
constexpr float kFadeSeconds = 0.55f;     // how long a hit tile takes to fade away
constexpr uint32_t kRail = 0x37433f;
constexpr uint32_t kGold = 0xf2c95c;
constexpr uint32_t kHoldLine = 0x8c6414;  // the brass line along a tile to hold

constexpr const char* kVertex = R"(#version 300 es
uniform vec2 screen;
uniform vec4 rect;
uniform vec2 source;
out vec2 uv;
out vec2 local;
void main() {
    vec2 corner = vec2(gl_VertexID & 1, gl_VertexID >> 1);
    uv = vec2(corner.x, source.x + corner.y * source.y);
    local = corner * rect.zw;
    vec2 position = (rect.xy + local) / screen * 2.0 - 1.0;
    gl_Position = vec4(position.x, -position.y, 0.0, 1.0);
})";

constexpr const char* kFragment = R"(#version 300 es
precision mediump float;
uniform sampler2D picture;
uniform vec4 tint;
uniform vec3 radius;
in vec2 uv;
in highp vec2 local;
out vec4 color;
void main() {
    color = texture(picture, uv) * tint;
    if (radius.x > 0.0) {
        vec2 half_size = radius.yz * 0.5;
        float edge = length(max(abs(local - half_size) - (half_size - radius.x), 0.0)) - radius.x;
        color *= clamp(0.5 - edge, 0.0, 1.0);
    }
})";

GLuint shader(GLenum type, const char* source) {
    const GLuint id = glCreateShader(type);
    glShaderSource(id, 1, &source, nullptr);
    glCompileShader(id);
    GLint ok = 0;
    glGetShaderiv(id, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[512] = {};
        glGetShaderInfoLog(id, sizeof log, nullptr, log);
        __android_log_print(ANDROID_LOG_ERROR, "MusiKeys", "Shader: %s", log);
    }
    return id;
}

GLuint texture(int width, int height, const void* pixels) {
    GLuint id = 0;
    glGenTextures(1, &id);
    glBindTexture(GL_TEXTURE_2D, id);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    return id;
}

}  // namespace

void Renderer::setWindow(ANativeWindow* window) {
    std::unique_lock<std::mutex> guard(lock_);
    if (!thread_.joinable()) thread_ = std::thread([this] { run(); });
    if (window) ANativeWindow_acquire(window);
    if (windowChanged_ && nextWindow_) ANativeWindow_release(nextWindow_);
    nextWindow_ = window;
    windowChanged_ = true;
    pending_ = true;
    changed_.notify_all();
    if (!window) changed_.wait(guard, [this] { return !windowChanged_; });
}

void Renderer::setArt(Layout layout, std::vector<Picture> pictures) {
    std::lock_guard<std::mutex> guard(lock_);
    nextLayout_ = layout;
    nextPictures_ = std::move(pictures);
    nextTopBars_.clear();
    artChanged_ = true;
    pending_ = true;
    changed_.notify_all();
}

void Renderer::setTopBars(Picture waiting, Picture playing) {
    std::lock_guard<std::mutex> guard(lock_);
    nextTopBars_.clear();
    nextTopBars_.push_back(std::move(waiting));
    nextTopBars_.push_back(std::move(playing));
    pending_ = true;
    changed_.notify_all();
}

void Renderer::setLine(float lineY) {
    std::lock_guard<std::mutex> guard(lock_);
    nextLayout_.lineY = lineY;
    pending_ = true;
    changed_.notify_all();
}

void Renderer::redraw() {
    std::lock_guard<std::mutex> guard(lock_);
    pending_ = true;
    changed_.notify_all();
}

void Renderer::run() {
    // Above the app's own threads, as Android does for its display threads
    setpriority(PRIO_PROCESS, 0, -8);
    bool moving = false;
    while (true) {
        // Between songs the thread sleeps until something changes; during a song it takes the lock only then
        if (!moving || pending_.load(std::memory_order_acquire)) {
            std::unique_lock<std::mutex> guard(lock_);
            changed_.wait(guard, [this, moving] { return moving || pending_.load(); });
            pending_ = false;
            if (windowChanged_) {
                applyWindow();
                windowChanged_ = false;
                changed_.notify_all();
            }
            if (artChanged_ && surface_ != EGL_NO_SURFACE) {
                upload();
                artChanged_ = false;
            }
            if (!nextTopBars_.empty() && !textures_.empty() && surface_ != EGL_NO_SURFACE) uploadTopBars();
            // The line moves without new pictures
            layout_.lineY = nextLayout_.lineY;
        }
#ifdef MUSIKEYS_AUTOPLAY
        if (context_ != EGL_NO_CONTEXT && fault_.exchange(false)) {
            eglMakeCurrent(display_, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            eglDestroyContext(display_, context_);
        }
#endif
        if (surface_ == EGL_NO_SURFACE || textures_.empty()) {
            moving = false;
            continue;
        }
        const int64_t now = monotonicNs();
        const Scene scene = scenes_.scene(now, predictShown(now));
        const bool popping = draw(scene);
        if (nextFrameId_) {
            EGLuint64KHR id = 0;
            if (nextFrameId_(display_, surface_, &id)) queued_[queuedAt_++ % 8] = {id, now};
        }
        if (!SwappyGL_swap(display_, surface_) && !eglSwapBuffers(display_, surface_)) {
            lose();
            moving = false;
            continue;
        }
        retried_ = false;
        if (warmUp_) {
            warmUp_ = false;
            glFinish();
            // For the checks on a phone: when a song's title is on the screen. New pictures never come mid-song
            __android_log_print(ANDROID_LOG_INFO, "MusiKeys", "pictures drawn");
            // Unpacking the piano and the pictures leaves tens of MB freed but still held: hand it back now
            mallopt(M_PURGE, 0);
        }
        measure();
        moving = scene.moving || popping;
    }
}

// The next moment a frame can be shown: whole frame periods on from the last one, so the tiles move evenly
int64_t Renderer::predictShown(int64_t now) {
    const int64_t target = now + leadNs_.load(std::memory_order_relaxed);
    if (shownNs_ == 0 || std::llabs(target - shownNs_) > 100'000'000) {
        shownNs_ = target;
        return shownNs_;
    }
    const int64_t periods = std::max<int64_t>(1, (target - shownNs_ + kPeriodNs / 2) / kPeriodNs);
    const int64_t next = shownNs_ + periods * kPeriodNs;
    shownNs_ = next + (target - next) / 20;
    return shownNs_;
}

void Renderer::measure() {
    if (!frameTimestamps_ || queuedAt_ < 6) return;
    const Queued& old = queued_[(queuedAt_ - 6) % 8];
    const EGLint name = EGL_DISPLAY_PRESENT_TIME_ANDROID;
    EGLnsecsANDROID shown = 0;
    if (!frameTimestamps_(display_, surface_, old.id, 1, &name, &shown) || shown <= old.startNs) return;
    const int64_t lead = std::clamp<int64_t>(shown - old.startNs, kPeriodNs, 80'000'000);
    const int64_t current = leadNs_.load(std::memory_order_relaxed);
    leadNs_.store(current + (lead - current) / 16, std::memory_order_relaxed);
}

bool Renderer::setUpContext() {
    display_ = eglGetDisplay(EGL_DEFAULT_DISPLAY);
    eglInitialize(display_, nullptr, nullptr);
    const EGLint wanted[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
                             EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_NONE};
    EGLint count = 0;
    eglChooseConfig(display_, wanted, &config_, 1, &count);
    const EGLint version[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
    context_ = count ? eglCreateContext(display_, config_, EGL_NO_CONTEXT, version) : EGL_NO_CONTEXT;
    if (context_ == EGL_NO_CONTEXT) return false;
    nextFrameId_ = reinterpret_cast<PFNEGLGETNEXTFRAMEIDANDROIDPROC>(eglGetProcAddress("eglGetNextFrameIdANDROID"));
    frameTimestamps_ =
        reinterpret_cast<PFNEGLGETFRAMETIMESTAMPSANDROIDPROC>(eglGetProcAddress("eglGetFrameTimestampsANDROID"));
    return true;
}

void Renderer::applyWindow() {
    if (surface_ != EGL_NO_SURFACE) {
        eglMakeCurrent(display_, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        eglDestroySurface(display_, surface_);
        surface_ = EGL_NO_SURFACE;
        SwappyGL_setWindow(nullptr);
    }
    if (window_) ANativeWindow_release(window_);
    window_ = nextWindow_;
    nextWindow_ = nullptr;
    queuedAt_ = 0;
    if (!window_) return;
    // A new window, as when the app comes to the front: one more try
    retried_ = false;
    if (!attach()) {
        lose();
    } else if (picturesLost_) {
        picturesLost_ = false;
        scenes_.drawingLost();
    }
}

void Renderer::release() {
    if (display_ == EGL_NO_DISPLAY) return;
    eglMakeCurrent(display_, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    if (surface_ != EGL_NO_SURFACE) {
        eglDestroySurface(display_, surface_);
        surface_ = EGL_NO_SURFACE;
        SwappyGL_setWindow(nullptr);
    }
    if (context_ != EGL_NO_CONTEXT) eglDestroyContext(display_, context_);
    context_ = EGL_NO_CONTEXT;
    // They went with the context: nothing left to delete
    program_ = 0;
    white_ = 0;
    textures_.clear();
    sizes_.clear();
    queuedAt_ = 0;
}

void Renderer::lose() {
    __android_log_print(ANDROID_LOG_ERROR, "MusiKeys", "The drawing was dropped: error 0x%x", eglGetError());
    release();
    // Once: when that shows no frame either, it waits for the next window
    if (retried_) {
        picturesLost_ = true;
        return;
    }
    retried_ = true;
    picturesLost_ = false;
    scenes_.drawingLost();
    if (window_ && !attach()) {
        __android_log_print(ANDROID_LOG_ERROR, "MusiKeys", "The drawing was not built again: error 0x%x", eglGetError());
        release();
    }
}

bool Renderer::attach() {
    if (context_ == EGL_NO_CONTEXT && !setUpContext()) return false;
    surface_ = eglCreateWindowSurface(display_, config_, window_, nullptr);
    if (surface_ == EGL_NO_SURFACE || !eglMakeCurrent(display_, surface_, surface_, context_)) return false;
    eglSurfaceAttrib(display_, surface_, EGL_TIMESTAMPS_ANDROID, EGL_TRUE);
    width_ = ANativeWindow_getWidth(window_);
    height_ = ANativeWindow_getHeight(window_);
    // 120 frames a second must be asked for: from Android 15 games start at 60
    SwappyGL_setWindow(window_);
    SwappyGL_setSwapIntervalNS(kPeriodNs);
    SwappyGL_setAutoSwapInterval(false);
    SwappyGL_setAutoPipelineMode(false);
    if (program_ != 0) return true;
    program_ = glCreateProgram();
    glAttachShader(program_, shader(GL_VERTEX_SHADER, kVertex));
    glAttachShader(program_, shader(GL_FRAGMENT_SHADER, kFragment));
    glLinkProgram(program_);
    screenAt_ = glGetUniformLocation(program_, "screen");
    rectAt_ = glGetUniformLocation(program_, "rect");
    sourceAt_ = glGetUniformLocation(program_, "source");
    tintAt_ = glGetUniformLocation(program_, "tint");
    radiusAt_ = glGetUniformLocation(program_, "radius");
    const uint32_t white = 0xffffffff;
    white_ = texture(1, 1, &white);
    return true;
}

void Renderer::upload() {
    if (!textures_.empty()) glDeleteTextures(static_cast<GLsizei>(textures_.size()), textures_.data());
    textures_.clear();
    sizes_.clear();
    layout_ = nextLayout_;
    for (const Picture& picture : nextPictures_) {
        textures_.push_back(texture(picture.width, picture.height, picture.pixels.data()));
        sizes_.emplace_back(picture.width, picture.height);
    }
    nextPictures_.clear();
    nextPictures_.shrink_to_fit();
    // The two lights, after Kotlin's pictures: kSpark and kBeam
    constexpr int kSparkPixels = 64, kBeamRows = 256;
    textures_.push_back(texture(kSparkPixels, kSparkPixels, sparkPicture(kSparkPixels).data()));
    sizes_.emplace_back(kSparkPixels, kSparkPixels);
    textures_.push_back(texture(1, kBeamRows, beamPicture(kBeamRows).data()));
    sizes_.emplace_back(1, kBeamRows);
    warmUp_ = true;
}

void Renderer::uploadTopBars() {
    for (const int id : {kHudWaiting, kHudPlaying}) {
        const Picture& picture = nextTopBars_[static_cast<size_t>(id - kHudWaiting)];
        const auto index = static_cast<size_t>(id);
        glDeleteTextures(1, &textures_[index]);
        textures_[index] = texture(picture.width, picture.height, picture.pixels.data());
        sizes_[index] = {picture.width, picture.height};
    }
    nextTopBars_.clear();
    nextTopBars_.shrink_to_fit();
    // Drawn once unseen before the song, like the others
    warmUp_ = true;
}

void Renderer::quad(int picture, float x, float y, float alpha) {
    const auto index = static_cast<size_t>(picture);
    const auto rows = static_cast<float>(sizes_[index].second);
    // Whole pixels, so letters stay sharp
    part(picture, std::round(x), std::round(y), static_cast<float>(sizes_[index].first), rows, 0, rows, alpha);
}

void Renderer::part(int picture, float x, float y, float width, float height, float from, float to, float alpha) {
    const auto index = static_cast<size_t>(picture);
    const auto rows = static_cast<float>(sizes_[index].second);
    glBindTexture(GL_TEXTURE_2D, textures_[index]);
    glUniform4f(rectAt_, x, y, width, height);
    glUniform2f(sourceAt_, from / rows, (to - from) / rows);
    glUniform4f(tintAt_, alpha, alpha, alpha, alpha);
    glUniform3f(radiusAt_, 0, 0, 0);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
}

// One picture serves every length of tile: the top and bottom keep their shape, the middle stretches
void Renderer::tile(int picture, float x, float y, float height, float alpha) {
    const auto& size = sizes_[static_cast<size_t>(picture)];
    const auto width = static_cast<float>(size.first);
    const auto rows = static_cast<float>(size.second);
    const float left = std::round(x);
    const float top = std::round(y);
    const float whole = std::max(std::round(height), layout_.capTop + layout_.capBottom);
    part(picture, left, top, width, layout_.capTop, 0, layout_.capTop, alpha);
    part(picture, left, top + layout_.capTop, width, whole - layout_.capTop - layout_.capBottom, layout_.capTop,
         rows - layout_.capBottom, alpha);
    part(picture, left, top + whole - layout_.capBottom, width, layout_.capBottom, rows - layout_.capBottom, rows, alpha);
}

void Renderer::box(float x, float y, float width, float height, float radius, uint32_t rgb, float alpha) {
    glBindTexture(GL_TEXTURE_2D, white_);
    glUniform4f(rectAt_, x, y, width, height);
    glUniform2f(sourceAt_, 0, 1);
    // Premultiplied, as the blending takes it
    glUniform4f(tintAt_, static_cast<float>(rgb >> 16 & 255) / 255 * alpha,
                static_cast<float>(rgb >> 8 & 255) / 255 * alpha, static_cast<float>(rgb & 255) / 255 * alpha, alpha);
    glUniform3f(radiusAt_, radius, width, height);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
}

bool Renderer::draw(const Scene& scene) {
    glViewport(0, 0, width_, height_);
    glUseProgram(program_);
    glUniform2f(screenAt_, static_cast<float>(width_), static_cast<float>(height_));
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    // Every picture once, unseen: the driver then takes it in now, not in the frame of a song where it first
    // shows, and lets go of its own copy
    if (warmUp_) {
        for (size_t i = 0; i < textures_.size(); ++i) quad(static_cast<int>(i), 0, 0, 0);
    }
    const float columnWidth = static_cast<float>(width_) / 4;
    // The background is half the screen's size, to save memory: stretched over the whole screen
    part(kBackground, 0, 0, static_cast<float>(width_), static_cast<float>(height_), 0,
         static_cast<float>(sizes_[kBackground].second), 1);
    for (int column = 1; column < 4; ++column) {
        box(columnWidth * static_cast<float>(column), 0, layout_.columnLine, static_cast<float>(height_), 0, 0x3D4A45);
    }

    static const std::vector<Tile> none;
    const auto& tiles = scene.tiles ? *scene.tiles : none;
    const bool animations = layout_.animations > 0;
    // The column of a held tile lights up, under the tiles
    for (int i = 0; i < std::min(scene.hits, static_cast<int>(tiles.size())); ++i) {
        const Tile& tile = tiles[static_cast<size_t>(i)];
        if (!animations || !tile.hold || scene.reason != 0 || scene.songTime >= tile.start + tile.length) continue;
        part(kBeam, static_cast<float>(tile.column) * columnWidth, 0, columnWidth, static_cast<float>(height_), 0,
             static_cast<float>(sizes_[kBeam].second), 1);
    }

    for (size_t i = 0; i < tiles.size(); ++i) {
        const Tile& tile = tiles[i];
        const float bottom = layout_.lineY - static_cast<float>(tile.start - scene.songTime) * layout_.pixelsPerSecond;
        const float top = bottom - (tile.length * layout_.pixelsPerSecond - layout_.tileGap);
        if (bottom + layout_.tileMargin < 0 || top - layout_.tileMargin > static_cast<float>(height_)) continue;
        int state = 0;
        float alpha = 1;
        if (scene.waiting) {
            alpha = 0.55f;
        } else if (static_cast<int>(i) == scene.wrong) {
            state = 2;
        } else if (static_cast<int>(i) < scene.hits) {
            state = tile.hold ? 3 : 1;
            // A held tile stays until its note ends, then fades like a tapped one
            const double from = tile.hold ? std::max<double>(tile.hitTime, tile.start + tile.length) : tile.hitTime;
            const float fade = static_cast<float>(scene.songTime - from) / kFadeSeconds;
            if (animations) alpha = 1 - std::clamp(fade, 0.0f, 1.0f);
            if (scene.reason != 0) alpha *= 0.4f;
        } else if (scene.reason != 0) {
            alpha = 0.4f;
        }
        if (alpha <= 0) continue;
        const float left = static_cast<float>(tile.column) * columnWidth;
        this->tile(kTiles + state, left + layout_.tilePad - layout_.tileMargin, top - layout_.tileMargin,
                   bottom - top + 2 * layout_.tileMargin, alpha);
        const float length = bottom - top - 32 * layout_.dp;
        if (tile.hold && length > 0) {
            box(std::round(left + columnWidth / 2 - 3 * layout_.dp), top + 16 * layout_.dp, 6 * layout_.dp, length,
                3 * layout_.dp, kHoldLine, alpha);
        }
    }

    quad(kLine, 0, layout_.lineY, 1);
    // A tap lights the line in its column for a moment
    for (int i = std::min(scene.hits, static_cast<int>(tiles.size())) - 1; animations && !scene.bare && i >= 0; --i) {
        const Tile& tile = tiles[static_cast<size_t>(i)];
        const float age = static_cast<float>(scene.songTime - tile.hitTime);
        if (age >= kSparkSeconds) break;  // and every tile before it
        if (age < 0 || scene.reason != 0) continue;
        const float height = kSparkHeight * layout_.dp;
        part(kSpark, static_cast<float>(tile.column) * columnWidth, layout_.lineY + 8 * layout_.dp - height / 2,
             columnWidth, height, 0, static_cast<float>(sizes_[kSpark].second),
             kSparkAlpha * (1 - age / kSparkSeconds));
    }
    if (scene.bare) return false;  // Timing and red line height: Kotlin draws the top bar and panel over the field
    quad(scene.waiting ? kHudWaiting : kHudPlaying, 0, 0, 1);

    const int total = static_cast<int>(tiles.size());
    const float trackWidth = layout_.trackRight - layout_.trackLeft;
    const float done = total ? static_cast<float>(scene.counted) / static_cast<float>(total) : 0;
    box(layout_.trackLeft, layout_.trackTop, trackWidth, layout_.trackHeight, layout_.trackHeight / 2, kRail);
    if (done > 0) {
        box(layout_.trackLeft, layout_.trackTop, std::max(trackWidth * done, layout_.trackHeight), layout_.trackHeight,
            layout_.trackHeight / 2, kGold);
    }
    const int percent = percentFor(scene.counted, total);
    const int64_t now = monotonicNs();
    bool popping = false;
    constexpr int kMarks[] = {25, 65, 100};
    for (int k = 0; k < 3; ++k) {
        const int mark = kMarks[k];
        const bool earned = percent >= mark;
        // An earned star pops once
        if (!earned) popNs_[k] = 0;
        else if (popNs_[k] == 0) popNs_[k] = now;
        const float age = earned ? static_cast<float>(now - popNs_[k]) / 1e9f : kPopSeconds;
        float scale = 1;
        if (animations && age < kPopSeconds) {
            scale = kPopScale - (kPopScale - 1) * age / kPopSeconds;
            popping = true;
        }
        const int star = earned ? kStarOn : kStarOff;
        const auto& size = sizes_[static_cast<size_t>(star)];
        const float width = static_cast<float>(size.first) * scale;
        const float height = static_cast<float>(size.second) * scale;
        part(star, std::round(layout_.trackLeft + trackWidth * static_cast<float>(mark) / 100 - width / 2),
             std::round(layout_.trackTop + layout_.trackHeight / 2 - height / 2), width, height, 0,
             static_cast<float>(size.second), 1);
    }

    // The percentage, from its right edge leftwards
    float x = layout_.percentRight;
    const auto place = [&](int picture) {
        const auto index = static_cast<size_t>(picture);
        x -= static_cast<float>(sizes_[index].first);
        quad(picture, x, layout_.percentCenterY - static_cast<float>(sizes_[index].second) / 2, 1);
    };
    place(kPercent);
    int rest = percent;
    do {
        place(kDigit0 + rest % 10);
        rest /= 10;
    } while (rest > 0);

    // Why the song stopped. A finished song needs no label.
    if (scene.reason >= 1 && scene.reason < static_cast<int>(Reason::Finished)) {
        const int label = kLabel + scene.reason - 1;
        quad(label, (static_cast<float>(width_) - static_cast<float>(sizes_[static_cast<size_t>(label)].first)) / 2,
             layout_.labelTop, 1);
    }
    return popping;
}

}  // namespace musikeys
