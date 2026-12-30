// The level of a song, computed from its notes and the piano's samples, so no song file hand-sets a gain.
// Each note's energy comes from its sample, pitch-shifted, held and faded as the mixer plays it. Songs
// compare by mean square in dB, without the K-weighting of BS.1770: leaving it out moved the level of the first
// 16 songs by at most 0.2 dB. The prediction is independent of the output rate.
#pragma once

#include <algorithm>
#include <cmath>
#include <vector>

#include "mixer.h"
#include "song.h"

namespace musikeys {

// The loudest short part of a song: windows of this many seconds, this far apart
constexpr double kPeakSeconds = 3.0;
constexpr double kPeakStep = 0.25;

// The level every song is brought to: the average of its whole-song and loudest-part mean square in dB
constexpr double kTargetLevelDb = -15.5;

class Loudness {
public:
    explicit Loudness(const Piano& piano) : piano_(piano) {
        // Cumulative energy of each sample every kGrid frames: a note's energy is then two lookups
        for (const Sample& sample : piano_.samples) {
            std::vector<float> grid(1, 0.0f);
            double sum = 0;
            for (size_t i = 0; i < sample.data.size(); ++i) {
                const double value = sample.data[i] / 32768.0;
                sum += value * value;
                if ((i + 1) % kGrid == 0) grid.push_back(static_cast<float>(sum));
            }
            grid.push_back(static_cast<float>(sum));
            grids_.push_back(std::move(grid));
        }
    }

    // The gain that brings the song to the target level
    float gainFor(const Song& song) const {
        const Level measured = measure(song);
        if (measured.end <= 0) return song.gain;
        const double level = (10.0 * std::log10(measured.whole / measured.end + 1e-12) +
                              10.0 * std::log10(measured.peak + 1e-12)) /
                             2.0;
        return static_cast<float>(std::pow(10.0, (kTargetLevelDb - level) / 20.0));
    }

    // For the tests: the end of the last note's sound, up to which the whole-song measure goes
    double soundingEnd(const Song& song) const { return measure(song).end; }

private:
    static constexpr size_t kGrid = 64;  // frames between the stored cumulative energies

    // The end of the last sound, the note energies summed (each is a mean square times seconds) and the loudest
    // window's mean square, all at gain 1
    struct Level {
        double end = 0, whole = 0, peak = 0;
    };

    Level measure(const Song& song) const {
        struct Event {
            double start, end, energy;  // mean square while sounding, times the sounding seconds
        };
        std::vector<Event> events;
        Level level;
        const auto add = [this, &song, &events, &level](const Note& note) {
            double seconds = 0;
            const double energy = noteEnergy(note, song.pedal, seconds);
            if (seconds <= 0) return;
            events.push_back({note.start, note.start + seconds, energy});
            level.end = std::max(level.end, note.start + seconds);
            level.whole += energy;
        };
        for (const Note& note : song.left) add(note);
        for (const SongTile& tile : song.tiles)
            for (const Note& note : tile.notes) add(note);
        if (level.end <= kPeakSeconds) {
            // A song shorter than one window is its own loudest part
            level.peak = level.end > 0 ? level.whole / level.end : 0;
            return level;
        }
        // Each note counts in the windows it sounds in
        std::vector<double> windows(static_cast<size_t>((level.end - kPeakSeconds) / kPeakStep) + 1);
        for (const Event& event : events) {
            const double first = std::max(0.0, std::ceil((event.start - kPeakSeconds) / kPeakStep));
            for (auto i = static_cast<size_t>(first); i < windows.size(); ++i) {
                const double window = static_cast<double>(i) * kPeakStep;
                if (window >= event.end) break;
                const double overlap = std::min(event.end, window + kPeakSeconds) - std::max(event.start, window);
                windows[i] += event.energy * overlap / (event.end - event.start);
            }
        }
        level.peak = *std::max_element(windows.begin(), windows.end()) / kPeakSeconds;
        return level;
    }

    // The note's mean square while it sounds, multiplied by its sounding seconds, at gain 1; and the
    // seconds themselves. The sample frames per output second are shift * rate, so dividing by them makes
    // the result independent of the output rate.
    double noteEnergy(const Note& note, bool pedal, double& seconds) const {
        const Sample* sample = piano_.nearest(note.pitch);
        if (!sample) {
            seconds = 0;
            return 0;
        }
        const double shift = std::pow(2.0, (note.pitch - sample->pitch) / 12.0);
        const double held = heldSeconds(note, pedal);
        const double fade = fadeSeconds(pedal);
        const double size = static_cast<double>(sample->data.size());
        const double h = std::min(held * sample->rate * shift, size);
        const double e = std::min((held + fade) * sample->rate * shift, size);
        seconds = std::min(held + fade, size / (sample->rate * shift));
        // The fade loses its gain linearly, so it keeps a third of the energy of the frames it covers
        return (energyBefore(*sample, h) + (energyBefore(*sample, e) - energyBefore(*sample, h)) / 3.0) /
               (shift * sample->rate);
    }

    // The cumulative energy of a sample before `frames`, interpolated between the stored grid points
    double energyBefore(const Sample& sample, double frames) const {
        const std::vector<float>& grid = grids_[&sample - piano_.samples.data()];
        const double position = frames / static_cast<double>(kGrid);
        const size_t index = std::min(static_cast<size_t>(position), grid.size() - 1);
        const double fraction = position - static_cast<double>(index);
        const double next = index + 1 < grid.size() ? grid[index + 1] : grid[index];
        return grid[index] + (next - grid[index]) * fraction;
    }

    const Piano& piano_;
    std::vector<std::vector<float>> grids_;
};

}  // namespace musikeys
