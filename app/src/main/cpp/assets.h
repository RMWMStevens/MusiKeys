// Reads the piano recordings and the songs out of the app file
#pragma once

#include <android/asset_manager.h>

#include <string>
#include <vector>

#include "core/mixer.h"
#include "core/song.h"

namespace musikeys {

// Fills `songs` in the order of `names`. Returns false, after logging what is missing or broken, when the
// piano or a song cannot be used.
bool loadAssets(AAssetManager* assets, const std::vector<std::string>& names, Piano& piano, std::vector<Song>& songs);

}  // namespace musikeys
