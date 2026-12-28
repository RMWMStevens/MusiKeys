// A song: the tiles, which the player taps, and the notes that play by themselves
#pragma once

#include <algorithm>
#include <cstdlib>
#include <string>
#include <string_view>
#include <vector>

namespace musikeys {

constexpr double kMaxTileLength = 0.75;  // seconds: a longer tile would look like one to hold
// A tile is one to hold from kLongTile seconds, or from kHoldTile when it is also long for its song: at
// least kHoldRatio times the song's quick tile. With its tiles sorted from short to long, the quick tile is
// the one a quarter of the way
constexpr double kLongTile = 1.0 - 1e-6;
constexpr double kHoldTile = 0.5 - 1e-6;
constexpr double kHoldRatio = 1.5;

struct Note {
    double start;   // seconds from the start of the song
    double length;  // seconds
    int pitch;      // MIDI note number
};

// What one tap plays: the notes that start together in one column
struct SongTile {
    double start;
    double length;  // how long the tile is: its highest note, up to the next tile and at most kMaxTileLength
    int column;     // 0 to 3
    int pitch;      // of its highest note
    std::vector<Note> notes;
    double full = 0;  // `length` without the kMaxTileLength cap: what a tile to hold is long
    bool isLong = false;  // a tile to hold
};

struct Song {
    std::vector<SongTile> tiles;
    std::vector<Note> left;  // play by themselves
    bool pedal = true;       // each note rings for at least a second
    double top = 2.0;        // the fastest speed it is played at: over it the screen flashes too much
    float gain = 0.6f;       // of each note: Loudness sets it from the notes at load; the default serves
                             // songs built in code, such as the Timing metronome
};

// Returns the song of a text file with "start length pitch column" lines and, before them, an optional
// "pedal off" line and "top N" line (the top speed in percent, 100 to 200); an empty song when a line is wrong.
// The level is not in the file: Loudness computes it.
inline Song parseSong(const std::string& text) {
    struct Tapped {
        Note note;
        int column;
    };
    Song song;
    std::vector<Tapped> tapped;
    // Read by hand: with a stream for every line, hundreds of songs keep Play waiting
    const char* at = text.c_str();
    const char* const end = at + text.size();
    const char* stop = at;  // the end of the line being read
    const auto space = [](char c) { return c == ' ' || c == '\t' || c == '\r'; };
    const auto word = [&] {
        while (at < stop && space(*at)) ++at;
        const char* from = at;
        while (at < stop && !space(*at)) ++at;
        return std::string_view(from, static_cast<size_t>(at - from));
    };
    // False when the line holds no number here: strtod would else go on to the next line
    const auto number = [&](double& value) {
        char* after = nullptr;
        value = std::strtod(at, &after);
        const bool found = after != at && after <= stop;
        at = after;
        return found;
    };
    for (; at < end; at = stop + 1) {
        stop = std::find(at, end, '\n');
        if (*at == '#' || at == stop || (*at == '\r' && at + 1 == stop)) continue;
        if (std::string_view(at, static_cast<size_t>(stop - at)).rfind("pedal ", 0) == 0) {
            at += 6;
            const std::string_view value = word();
            if (value != "on" && value != "off") return {};
            song.pedal = value == "on";
            continue;
        }
        if (std::string_view(at, static_cast<size_t>(stop - at)).rfind("top ", 0) == 0) {
            at += 4;
            double percent = 0;
            if (!number(percent) || percent < 100 || percent > 200) return {};
            song.top = percent / 100.0;
            continue;
        }
        Note note{};
        double pitch = 0;
        if (!number(note.start) || !number(note.length) || !number(pitch)) return {};
        note.pitch = static_cast<int>(pitch);
        if (note.pitch != pitch) return {};
        const std::string_view column = word();
        if (column == "L") {
            song.left.push_back(note);
        } else if (column.size() == 1 && column[0] >= '1' && column[0] <= '4') {
            tapped.push_back({note, column[0] - '1'});
        } else {
            return {};
        }
    }
    std::stable_sort(tapped.begin(), tapped.end(),
                     [](const Tapped& a, const Tapped& b) { return a.note.start < b.note.start; });
    for (const auto& [note, column] : tapped) {
        if (song.tiles.empty() || note.start > song.tiles.back().start) {
            song.tiles.push_back({note.start, note.length, column, note.pitch, {note}});
            continue;
        }
        SongTile& tile = song.tiles.back();
        if (tile.column != column) return {};  // two tiles at once
        if (note.pitch > tile.pitch) {
            tile.pitch = note.pitch;
            tile.length = note.length;
        }
        tile.notes.push_back(note);
    }
    for (size_t i = 0; i < song.tiles.size(); ++i) {
        SongTile& tile = song.tiles[i];
        if (i + 1 < song.tiles.size()) tile.length = std::min(tile.length, song.tiles[i + 1].start - tile.start);
        tile.full = tile.length;
        tile.length = std::min(tile.length, kMaxTileLength);
    }
    if (!song.tiles.empty()) {
        std::vector<double> lengths;
        lengths.reserve(song.tiles.size());
        for (const SongTile& tile : song.tiles) lengths.push_back(tile.full);
        std::sort(lengths.begin(), lengths.end());
        const double quick = lengths[(lengths.size() - 1) / 4];
        const double longHere = std::max(kHoldTile, kHoldRatio * quick - 1e-6);
        for (SongTile& tile : song.tiles) tile.isLong = tile.full >= std::min(kLongTile, longHere);
    }
    std::stable_sort(song.left.begin(), song.left.end(),
                     [](const Note& a, const Note& b) { return a.start < b.start; });
    return song;
}

}  // namespace musikeys
