// The level of a song, computed from its notes and the piano's samples, so no song file hand-sets a gain.
// Each note's energy comes from its sample, pitch-shifted, held and faded as the mixer plays it. Songs
// compare by mean square in dB, which moves each song by at most 0.2 dB against BS.1770 K-weighting here
// (measured 2026-12-26). The prediction is independent of the output rate.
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

// The level every song is brought to: the average of its whole-song and loudest-part mean square in dB.
// Half a dB below where the clean limit starts to bind (measured 2026-12-26)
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
        double end = 0, whole = 0, peak = 0;
        measure(song, end, whole, peak);
        if (end <= 0 || grids_.empty()) return song.gain;
        const double level = (10.0 * std::log10(whole / end + 1e-12) +
                              10.0 * std::log10(peak + 1e-12)) /
                             2.0;
        return static_cast<float>(std::pow(10.0, (kTargetLevelDb - level) / 20.0));
    }

    // The end of the last note's sound: the window the whole-song measure covers
    double soundingEnd(const Song& song) const {
        double end = 0, whole = 0, peak = 0;
        measure(song, end, whole, peak);
        return end;
    }

private:
    static constexpr size_t kGrid = 64;  // frames between the stored cumulative energies

    // One pass over the notes: the end of the last sound, the note energies summed (each is a mean square
    // times seconds) and the loudest window's mean square, all at gain 1
    void measure(const Song& song, double& end, double& whole, double& peak) const {
        struct Event {
            double start, end, energy;  // mean square while sounding, times the sounding seconds
        };
        std::vector<Event> events;
        end = 0;
        whole = 0;
        const auto add = [this, &song, &events, &end, &whole](const Note& note) {
            double seconds = 0;
            const double energy = noteEnergy(note, song.pedal, seconds);
            if (seconds <= 0) return;
            events.push_back({note.start, note.start + seconds, energy});
            end = std::max(end, note.start + seconds);
            whole += energy;
        };
        for (const Note& note : song.left) add(note);
        for (const SongTile& tile : song.tiles)
            for (const Note& note : tile.notes) add(note);
        peak = 0;
        if (end <= kPeakSeconds) {
            peak = end > 0 ? whole / end : 0;  // a song shorter than one window is its own loudest part
            return;
        }
        for (double window = 0; window + kPeakSeconds <= end; window += kPeakStep) {
            double energy = 0;
            for (const Event& event : events) {
                const double overlap = std::min(event.end, window + kPeakSeconds) - std::max(event.start, window);
                if (overlap > 0) energy += event.energy * overlap / (event.end - event.start);
            }
            peak = std::max(peak, energy / kPeakSeconds);
        }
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
        const double held = std::max(pedal ? 1.0 : 0.3, note.length);
        const double fade = pedal ? 0.5 : 0.2;  // the mixer's fade once the note is released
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
