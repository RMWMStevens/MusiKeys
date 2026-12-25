// The piano recordings read from their folder, with the same decoding as the app
#pragma once

#include <filesystem>
#include <fstream>
#include <iterator>
#include <string>

#include "flac_note.h"

// An empty piano when a file is not a mono FLAC note
inline musikeys::Piano loadPiano(const std::filesystem::path& folder) {
    musikeys::Piano piano;
    for (const auto& entry : std::filesystem::directory_iterator(folder)) {
        std::ifstream file(entry.path(), std::ios::binary);
        const std::string data((std::istreambuf_iterator<char>(file)), std::istreambuf_iterator<char>());
        if (!musikeys::addFlac(piano, entry.path().filename().string().c_str(), data)) return {};
    }
    return piano;
}
