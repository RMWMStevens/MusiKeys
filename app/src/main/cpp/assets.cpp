#include "assets.h"

#include <android/log.h>

#include <cstring>

#define DR_FLAC_IMPLEMENTATION
#define DR_FLAC_NO_STDIO
#include "third_party/dr_flac.h"

namespace musikeys {

static std::string readAsset(AAssetManager* assets, const std::string& path) {
    AAsset* asset = AAssetManager_open(assets, path.c_str(), AASSET_MODE_BUFFER);
    if (!asset) return {};
    std::string data(static_cast<size_t>(AAsset_getLength(asset)), '\0');
    const int read = AAsset_read(asset, data.data(), data.size());
    AAsset_close(asset);
    if (read != static_cast<int>(data.size())) return {};
    return data;
}

// Returns the MIDI note of a file name such as "D#4vH.flac", or -1.
static int pitchOf(const char* name) {
    static constexpr int semitones[] = {9, 11, 0, 2, 4, 5, 7};  // A to G
    if (name[0] < 'A' || name[0] > 'G') return -1;
    int semitone = semitones[name[0] - 'A'];
    int i = 1;
    if (name[i] == '#') {
        ++semitone;
        ++i;
    }
    if (name[i] < '0' || name[i] > '9') return -1;
    return 12 * (name[i] - '0' + 1) + semitone;
}

static bool loadPiano(AAssetManager* assets, Piano& piano) {
    AAssetDir* directory = AAssetManager_openDir(assets, "piano");
    if (!directory) return false;
    bool ok = true;
    while (const char* name = AAssetDir_getNextFileName(directory)) {
        const std::string data = readAsset(assets, std::string("piano/") + name);
        unsigned int channels = 0, rate = 0;
        drflac_uint64 frames = 0;
        drflac_int16* decoded =
            drflac_open_memory_and_read_pcm_frames_s16(data.data(), data.size(), &channels, &rate, &frames, nullptr);
        const int pitch = pitchOf(name);
        if (!decoded || channels != 1 || pitch < 0) {
            __android_log_print(ANDROID_LOG_ERROR, "MusiKeys", "assets/piano/%s is not a mono FLAC note", name);
            drflac_free(decoded, nullptr);
            ok = false;
            break;
        }
        Sample sample;
        sample.data.assign(decoded, decoded + frames);
        drflac_free(decoded, nullptr);
        sample.data.erase(sample.data.begin(),
                          sample.data.begin() + static_cast<std::ptrdiff_t>(soundStart(sample.data)));
        sample.data.shrink_to_fit();
        sample.rate = static_cast<int>(rate);
        sample.pitch = pitch;
        piano.samples.push_back(std::move(sample));
    }
    AAssetDir_close(directory);
    return ok && !piano.samples.empty();
}

bool loadAssets(AAssetManager* assets, const char* songName, Piano& piano, Song& song) {
    song = parseSong(readAsset(assets, std::string("songs/") + songName + ".txt"));
    if (song.tiles.empty()) {
        __android_log_print(ANDROID_LOG_ERROR, "MusiKeys", "assets/songs/%s.txt is missing or has a wrong line", songName);
        return false;
    }
    // All notes or none: a second try never adds to half a piano
    Piano loaded;
    if (!loadPiano(assets, loaded)) return false;
    piano = std::move(loaded);
    return true;
}

}  // namespace musikeys
