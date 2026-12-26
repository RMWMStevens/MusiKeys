#include "assets.h"

#include <android/log.h>

#include <cstring>

#include "core/loudness.h"
#include "flac_note.h"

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

static bool loadPiano(AAssetManager* assets, Piano& piano) {
    AAssetDir* directory = AAssetManager_openDir(assets, "piano");
    if (!directory) return false;
    bool ok = true;
    while (const char* name = AAssetDir_getNextFileName(directory)) {
        if (!addFlac(piano, name, readAsset(assets, std::string("piano/") + name))) {
            __android_log_print(ANDROID_LOG_ERROR, "MusiKeys", "assets/piano/%s is not a mono FLAC note", name);
            ok = false;
            break;
        }
    }
    AAssetDir_close(directory);
    return ok && !piano.samples.empty();
}

bool loadAssets(AAssetManager* assets, const std::vector<std::string>& names, Piano& piano, std::vector<Song>& songs) {
    std::vector<Song> parsed;
    for (const std::string& name : names) {
        parsed.push_back(parseSong(readAsset(assets, "songs/" + name + ".txt")));
        if (parsed.back().tiles.empty()) {
            __android_log_print(ANDROID_LOG_ERROR, "MusiKeys", "assets/songs/%s.txt is missing or has a wrong line",
                                name.c_str());
            return false;
        }
    }
    // All notes or none: a second try never adds to half a piano
    Piano loaded;
    if (!loadPiano(assets, loaded)) return false;
    // Every song gets its level from its notes, so a new song file needs no hand-set gain
    const Loudness loudness(loaded);
    for (Song& song : parsed) song.gain = loudness.gainFor(song);
    piano = std::move(loaded);
    songs = std::move(parsed);
    return true;
}

}  // namespace musikeys
