// A song: the tiles (the right hand, which the player taps) and the left hand, which plays by itself
#pragma once

#include <algorithm>
#include <sstream>
#include <string>
#include <vector>

namespace musikeys {

struct Note {
    double start;   // seconds from the start of the song
    double length;  // seconds
    int pitch;      // MIDI note number
    int column;     // 0 to 3 for a tile, -1 for the left hand
};

struct Song {
    std::vector<Note> tiles;
    std::vector<Note> left;
};

// Returns the song of a text file with "start length pitch column" lines; an empty song when a line is wrong.
inline Song parseSong(const std::string& text) {
    Song song;
    std::istringstream lines(text);
    std::string line;
    while (std::getline(lines, line)) {
        if (!line.empty() && line.back() == '\r') line.pop_back();
        if (line.empty() || line.front() == '#') continue;
        std::istringstream fields(line);
        Note note{};
        std::string column;
        if (!(fields >> note.start >> note.length >> note.pitch >> column)) return {};
        if (column == "L") {
            note.column = -1;
            song.left.push_back(note);
        } else if (column.size() == 1 && column[0] >= '1' && column[0] <= '4') {
            note.column = column[0] - '1';
            song.tiles.push_back(note);
        } else {
            return {};
        }
    }
    auto byStart = [](const Note& a, const Note& b) { return a.start < b.start; };
    std::stable_sort(song.tiles.begin(), song.tiles.end(), byStart);
    std::stable_sort(song.left.begin(), song.left.end(), byStart);
    return song;
}

}  // namespace musikeys
