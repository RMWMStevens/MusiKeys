// Adds one of the piano's recordings to it: assets.cpp reads them from the app file, the tests from their folder.
// Each program includes this header in one source file only, as it holds the FLAC decoder.
#pragma once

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

namespace musikeys {

// Returns false, and adds nothing, when `data` is not a mono FLAC note with a name such as "D#4vH.flac".
inline bool addFlac(Piano& piano, const char* name, const std::string& data) {
    unsigned int channels = 0, rate = 0;
    drflac_uint64 frames = 0;
    drflac_int16* decoded =
        drflac_open_memory_and_read_pcm_frames_s16(data.data(), data.size(), &channels, &rate, &frames, nullptr);
    const int pitch = pitchOf(name);
    const bool ok = decoded && channels == 1 && pitch >= 0;
    if (ok) addSample(piano, pitch, static_cast<int>(rate), decoded, static_cast<size_t>(frames));
    drflac_free(decoded, nullptr);
    return ok;
}

}  // namespace musikeys
