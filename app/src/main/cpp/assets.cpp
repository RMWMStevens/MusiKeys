#include "assets.h"

#include <android/log.h>

#include <atomic>
#include <cstring>
#include <thread>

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

// Calls `work` with every index below `count`, on four threads: one thread alone keeps Play waiting too long
template <typename Work>
static void onFourThreads(size_t count, const Work& work) {
    std::atomic<size_t> next{0};
    const auto run = [&] {
        for (size_t i; (i = next++) < count;) work(i);
    };
    std::vector<std::thread> helpers;
    for (int i = 0; i < 3; ++i) helpers.emplace_back(run);
    run();
    for (std::thread& helper : helpers) helper.join();
}

static bool loadPiano(AAssetManager* assets, Piano& piano) {
    AAssetDir* directory = AAssetManager_openDir(assets, "piano");
    if (!directory) return false;
    std::vector<std::string> names;
    while (const char* name = AAssetDir_getNextFileName(directory)) names.emplace_back(name);
    AAssetDir_close(directory);
    std::vector<Piano> notes(names.size());  // each note gets its own, so the threads share nothing
    onFourThreads(names.size(), [&](size_t i) {
        addFlac(notes[i], names[i].c_str(), readAsset(assets, "piano/" + names[i]));
    });
    for (size_t i = 0; i < names.size(); ++i) {
        if (notes[i].samples.empty()) {
            __android_log_print(ANDROID_LOG_ERROR, "MusiKeys", "assets/piano/%s is not a mono FLAC note",
                                names[i].c_str());
            return false;
        }
        piano.samples.push_back(std::move(notes[i].samples.front()));
    }
    return !piano.samples.empty();
}

bool loadAssets(AAssetManager* assets, const std::vector<std::string>& names, Piano& piano, std::vector<Song>& songs) {
    // All notes or none: a second try never adds to half a piano
    Piano loaded;
    if (!loadPiano(assets, loaded)) return false;
    // Every song gets its level from its notes, so a new song file needs no hand-set gain
    const Loudness loudness(loaded);
    std::vector<Song> parsed(names.size());
    onFourThreads(names.size(), [&](size_t i) {
        parsed[i] = parseSong(readAsset(assets, "songs/" + names[i] + ".txt"));
        parsed[i].gain = loudness.gainFor(parsed[i]);
    });
    for (size_t i = 0; i < names.size(); ++i) {
        if (parsed[i].tiles.empty()) {
            __android_log_print(ANDROID_LOG_ERROR, "MusiKeys", "assets/songs/%s.txt is missing or has a wrong line",
                                names[i].c_str());
            return false;
        }
    }
    piano = std::move(loaded);
    songs = std::move(parsed);
    return true;
}

}  // namespace musikeys
