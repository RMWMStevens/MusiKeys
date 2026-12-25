// The piano recordings read from their folder, as assets.cpp reads them from the app file
#pragma once

#include <filesystem>
#include <fstream>
#include <iterator>
#include <string>

#include "core/mixer.h"

#ifdef _MSC_VER
#pragma warning(push, 0)
#endif
#define DR_FLAC_IMPLEMENTATION
#define DR_FLAC_NO_STDIO
#include "third_party/dr_flac.h"
#ifdef _MSC_VER
#pragma warning(pop)
#endif

// An empty piano when a file is not a mono FLAC note
inline musikeys::Piano loadPiano(const std::filesystem::path& folder) {
    musikeys::Piano piano;
    for (const auto& entry : std::filesystem::directory_iterator(folder)) {
        std::ifstream file(entry.path(), std::ios::binary);
        const std::string data((std::istreambuf_iterator<char>(file)), std::istreambuf_iterator<char>());
        unsigned int channels = 0, rate = 0;
        drflac_uint64 frames = 0;
        drflac_int16* decoded =
            drflac_open_memory_and_read_pcm_frames_s16(data.data(), data.size(), &channels, &rate, &frames, nullptr);
        const int pitch = musikeys::pitchOf(entry.path().filename().string().c_str());
        const bool ok = decoded && channels == 1 && pitch >= 0;
        if (ok) musikeys::addSample(piano, pitch, static_cast<int>(rate), decoded, static_cast<size_t>(frames));
        drflac_free(decoded, nullptr);
        if (!ok) return {};
    }
    return piano;
}
