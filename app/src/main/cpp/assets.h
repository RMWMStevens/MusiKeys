// Reads the piano recordings and the song out of the app file
#pragma once

#include <android/asset_manager.h>

#include <string>

#include "core/mixer.h"
#include "core/song.h"

namespace musikeys {

// Returns false, after logging what is missing or broken, when the piano or the song cannot be used.
bool loadAssets(AAssetManager* assets, const char* songName, Piano& piano, Song& song);

}  // namespace musikeys
