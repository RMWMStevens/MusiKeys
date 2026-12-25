// A song: the tiles, which the player taps, and the notes that play by themselves
#pragma once

#include <algorithm>
#include <sstream>
#include <string>
#include <vector>

namespace musikeys {

constexpr int kMaxChord = 8;             // notes that one tap can play
constexpr double kMaxTileLength = 0.75;  // seconds: a longer tile would look like one to hold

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
};

struct Song {
    std::vector<SongTile> tiles;
    std::vector<Note> left;  // play by themselves
    bool pedal = true;       // each note rings for at least a second
    float gain = 0.6f;       // of each note: lower for songs with big chords
};

// Returns the song of a text file with "start length pitch column" lines and, before them, optional
// "pedal off" and "gain 0.4" lines; an empty song when a line is wrong.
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
        if (line.rfind("gain ", 0) == 0) {
            std::string word;
            if (!(fields >> word >> song.gain) || song.gain <= 0 || song.gain > 1) return {};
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
        // Two tiles at once, or more notes than one tap holds
        if (tile.column != column || tile.notes.size() >= kMaxChord) return {};
        if (note.pitch > tile.pitch) {
            tile.pitch = note.pitch;
            tile.length = note.length;
        }
        tile.notes.push_back(note);
    }
    for (size_t i = 0; i < song.tiles.size(); ++i) {
        SongTile& tile = song.tiles[i];
        if (i + 1 < song.tiles.size()) tile.length = std::min(tile.length, song.tiles[i + 1].start - tile.start);
        tile.length = std::min(tile.length, kMaxTileLength);
    }
    std::stable_sort(song.left.begin(), song.left.end(),
                     [](const Note& a, const Note& b) { return a.start < b.start; });
    return song;
}

}  // namespace musikeys
