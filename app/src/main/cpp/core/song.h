// A song: the tiles, which the player taps, and the notes that play by themselves
#pragma once

#include <algorithm>
#include <sstream>
#include <string>
#include <vector>

namespace musikeys {

constexpr double kMaxTileLength = 0.75;  // seconds: a longer tile would look like one to hold
constexpr double kLongTile = 1.0 - 1e-6;  // seconds: from here on a tile can be one to hold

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

    bool isLong() const { return full >= kLongTile; }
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
    std::istringstream lines(text);
    std::string line;
    while (std::getline(lines, line)) {
        if (!line.empty() && line.back() == '\r') line.pop_back();
        if (line.empty() || line.front() == '#') continue;
        std::istringstream fields(line);
        if (line.rfind("pedal ", 0) == 0) {
            std::string word, value;
            fields >> word >> value;
            if (value != "on" && value != "off") return {};
            song.pedal = value == "on";
            continue;
        }
        if (line.rfind("top ", 0) == 0) {
            std::string word;
            int percent = 0;
            fields >> word >> percent;
            if (percent < 100 || percent > 200) return {};
            song.top = percent / 100.0;
            continue;
        }
        Note note{};
        std::string column;
        if (!(fields >> note.start >> note.length >> note.pitch >> column)) return {};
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
    std::stable_sort(song.left.begin(), song.left.end(),
                     [](const Note& a, const Note& b) { return a.start < b.start; });
    return song;
}

}  // namespace musikeys
