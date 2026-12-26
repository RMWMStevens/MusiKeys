// The lights of the playing screen that come and go: how strong, how long and their pictures. They are here so
// the host tests check the same light against the flash limit as the renderer draws.
#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

namespace musikeys {

constexpr uint32_t kLightRgb = 0xf2c95c;    // gold
constexpr float kSparkAlpha = 0.3f;         // of a tap's light on the red line, at its middle
constexpr float kSparkSeconds = 0.25f;      // in which it fades away
constexpr float kSparkHeight = 68;          // in dp; as wide as a column
constexpr float kBeamTopAlpha = 0.18f;      // of the lit column of a held tile: at the top,
constexpr float kBeamAlpha = 0.32f;         // at its strongest,
constexpr float kBeamStrongestAt = 0.64f;   // that far down the screen, and nothing at the bottom
constexpr float kPopSeconds = 0.35f;        // an earned star shrinks to its size in this time
constexpr float kPopScale = 1.5f;           // from this one

// The light in one RGBA pixel with premultiplied alpha, red in the lowest byte
inline uint32_t lightPixel(float alpha) {
    const auto part = [alpha](uint32_t value) {
        return static_cast<uint32_t>(std::lround(static_cast<float>(value) * alpha));
    };
    return part(kLightRgb >> 16 & 255) | part(kLightRgb >> 8 & 255) << 8 | part(kLightRgb & 255) << 16 |
           part(255) << 24;
}

// A round light, full in the middle and gone at the sides; stretched over the column it becomes an oval.
// Its strength is kSparkAlpha times this
inline std::vector<uint32_t> sparkPicture(int size) {
    std::vector<uint32_t> pixels(static_cast<size_t>(size) * static_cast<size_t>(size));
    const float half = static_cast<float>(size) / 2;
    for (int y = 0; y < size; ++y) {
        for (int x = 0; x < size; ++x) {
            const float away = std::hypot(static_cast<float>(x) + 0.5f - half, static_cast<float>(y) + 0.5f - half);
            pixels[static_cast<size_t>(y * size + x)] = lightPixel(std::max(0.0f, 1 - away / half));
        }
    }
    return pixels;
}

// The strength of the lit column `down` the screen, 0 at the top and 1 at the bottom
inline float beamAlpha(float down) {
    if (down <= kBeamStrongestAt) return kBeamTopAlpha + (kBeamAlpha - kBeamTopAlpha) * down / kBeamStrongestAt;
    return kBeamAlpha * (1 - down) / (1 - kBeamStrongestAt);
}

// One pixel wide: stretched over the column
inline std::vector<uint32_t> beamPicture(int rows) {
    std::vector<uint32_t> pixels(static_cast<size_t>(rows));
    for (int row = 0; row < rows; ++row) {
        const float down = (static_cast<float>(row) + 0.5f) / static_cast<float>(rows);
        pixels[static_cast<size_t>(row)] = lightPixel(beamAlpha(down));
    }
    return pixels;
}

}  // namespace musikeys
