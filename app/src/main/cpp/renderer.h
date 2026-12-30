// The playing screen, drawn by its own thread with OpenGL ES and paced by Swappy. Kotlin draws the
// pictures before a song starts; a frame is only those pictures and a few rectangles, at their place for the
// moment the frame will be shown.
#pragma once

#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <android/native_window.h>

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <mutex>
#include <thread>
#include <vector>

namespace musikeys {

struct Picture {
    int width = 0;
    int height = 0;
    std::vector<uint32_t> pixels;  // RGBA with premultiplied alpha, as Android's bitmaps hold them
};

// The order of the pictures, the same as in GameArt.kt
enum PictureId {
    kBackground = 0,
    kLine,
    kHudWaiting,
    kHudPlaying,
    kStarOff,
    kStarOn,
    kDigit0,                  // then 1 to 9
    kPercent = kDigit0 + 10,
    kLabel,                   // one per reason a song stops: missed, early, late, column, stopped, let go
    kTiles = kLabel + 6,      // plain, hit, wrong, held
    kSpark = kTiles + 4,      // the light of a tap on the line
    kBeam,                    // the lit column of a held tile
};

// The places of the pictures in pixels, the same order as in GameArt.kt
struct Layout {
    float lineY, pixelsPerSecond, tileGap, tilePad, tileMargin;
    float percentRight, percentCenterY;
    float trackLeft, trackRight, trackTop, trackHeight;
    float labelTop;
    float animations;  // 0 when less motion is on
    float capTop, capBottom;  // the parts of a tile picture that are never stretched, in whole pixels
    float columnLine;         // width of the lines between the columns
    float dp;                 // pixels per dp
};

struct Tile {
    float start;   // seconds
    float length;  // seconds
    int column;
    float hitTime;
    bool hold;  // a long note to hold
};

// What a frame shows
struct Scene {
    double songTime = 0;
    bool waiting = true;  // before the song: tiles dimmed, an arrow instead of the X
    bool bare = false;    // Timing and red line height: no top bar, track or percentage
    int reason = 0;       // why the song stopped, 0 while it runs
    int wrong = -1;       // the tile that went wrong
    int hits = 0;         // tiles tapped
    int counted = 0;      // of those, the ones that count: not one still held
    bool moving = false;  // draw the next frame at once
    const std::vector<Tile>* tiles = nullptr;  // of the chosen song, null until the songs are loaded
};

class Scenes {
public:
    virtual ~Scenes() = default;
    // Called on the draw thread before each frame. `shownNs` is when the frame is expected on screen.
    virtual Scene scene(int64_t nowNs, int64_t shownNs) = 0;
    // Called on the draw thread when the drawing was dropped with its pictures: `setArt` has to bring them again
    virtual void drawingLost() = 0;
};

class Renderer {
public:
    explicit Renderer(Scenes& scenes) : scenes_(scenes) {}

    // setArt comes from Kotlin's worker thread, the others from the main thread. A null window waits until the draw
    // thread has let go of the old one.
    void setWindow(ANativeWindow* window);
    void setArt(Layout layout, std::vector<Picture> pictures);
    // Replaces only the two top bars, after `setArt`
    void setTopBars(Picture waiting, Picture playing);
    // Moves only the line. A later `setArt` brings its own places
    void setLine(float lineY);
    void redraw();

#ifdef MUSIKEYS_AUTOPLAY
    // Destroys the drawing context on purpose, as a phone that drops it
    void faultDrawing() {
        fault_ = true;
        redraw();
    }
#endif

    // Nothing can be drawn until the next window: building the drawing again did not help
    bool stuck() const { return stuck_.load(); }

    // The time from the start of a frame until it was on screen, as last measured
    double leadMillis() const { return leadNs_.load() / 1e6; }

private:
    void run();
    bool setUpContext();
    void applyWindow();
    // A surface for the window, with the context and program when there are none. False when that fails
    bool attach();
    // Lets go of the surface, the context and everything in it
    void release();
    // After a failed set-up or swap: logs `what`, asks for the pictures and builds the drawing again once
    void lose(const char* what);
    void upload();
    void uploadTopBars();
    // Returns true while something of its own still moves: a star that pops
    bool draw(const Scene& scene);
    void quad(int picture, float x, float y, float alpha);
    // The rows `from` to `to` of a picture, stretched over `width` by `height`
    void part(int picture, float x, float y, float width, float height, float from, float to, float alpha);
    void tile(int picture, float x, float y, float height, float alpha);
    void box(float x, float y, float width, float height, float radius, uint32_t rgb, float alpha = 1);
    int64_t predictShown(int64_t now);
    void measure();

    Scenes& scenes_;
    std::thread thread_;
    std::mutex lock_;
    std::condition_variable changed_;
    std::atomic<bool> pending_{false};
    bool windowChanged_ = false;
    bool artChanged_ = false;
    ANativeWindow* nextWindow_ = nullptr;
    Layout nextLayout_{};
    std::vector<Picture> nextPictures_;
    std::vector<Picture> nextTopBars_;  // waiting and playing, empty when unchanged

    // Only the draw thread
    ANativeWindow* window_ = nullptr;
    EGLDisplay display_ = EGL_NO_DISPLAY;
    EGLConfig config_ = nullptr;
    EGLContext context_ = EGL_NO_CONTEXT;
    EGLSurface surface_ = EGL_NO_SURFACE;
    GLuint program_ = 0;
    GLint screenAt_ = -1, rectAt_ = -1, sourceAt_ = -1, tintAt_ = -1, radiusAt_ = -1;
    GLuint white_ = 0;
    Layout layout_{};
    std::vector<GLuint> textures_;
    std::vector<std::pair<int, int>> sizes_;
    int width_ = 0, height_ = 0;
    bool warmUp_ = false;  // the pictures are new and not yet drawn once
    int64_t popNs_[3]{};   // when each star was earned, 0 while it is not
    bool retried_ = false;  // the drawing was built again, and no frame of it has been shown
    std::atomic<bool> stuck_{false};
#ifdef MUSIKEYS_AUTOPLAY
    std::atomic<bool> fault_{false};
#endif

    // When frames reach the screen
    struct Queued {
        EGLuint64KHR id;
        int64_t startNs;
    };
    Queued queued_[8]{};
    unsigned queuedAt_ = 0;
    std::atomic<int64_t> leadNs_{25'000'000};
    int64_t shownNs_ = 0;
    PFNEGLGETNEXTFRAMEIDANDROIDPROC nextFrameId_ = nullptr;
    PFNEGLGETFRAMETIMESTAMPSANDROIDPROC frameTimestamps_ = nullptr;
};

}  // namespace musikeys
