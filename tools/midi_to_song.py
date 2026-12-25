"""Writes a song file from a MIDI file whose first note track is the right hand and second the left.

    python tools/midi_to_song.py

One line per note: start, length (both in seconds), MIDI pitch, and the column 1 to 4 of its tile,
or L for a note that the left hand plays by itself. The right hand's notes are the tiles.
"""
import struct
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MIDI = ROOT / "tools/midi/fur_Elise_WoO59.mid"
SONG = ROOT / "app/src/main/assets/songs/fur_elise.txt"
# The opening theme with its written repeats (A A B B, ending on A), as ranges in quarter notes of the file
CUT = [(0, 12), (0, 11), (12, 33), (33, 34.5), (13.5, 33), (34.5, 35.25)]
SECONDS_PER_QUARTER = 1.0  # quarter = 60, slower than the score's 72
JUMP = 3  # semitones from which a tile moves two columns


def read_tracks(data):
    """Returns the ticks per quarter and, per track, its notes as (start tick, length in ticks, pitch)."""
    _, track_count, division = struct.unpack(">HHH", data[8:14])
    tracks, position = [], 14
    for _ in range(track_count):
        size = struct.unpack(">I", data[position + 4:position + 8])[0]
        i, end = position + 8, position + 8 + size
        position = end
        tick, status, sounding, notes = 0, 0, {}, []

        def number():
            nonlocal i
            value = 0
            while True:
                byte = data[i]
                i += 1
                value = value << 7 | byte & 127
                if byte < 128:
                    return value

        while i < end:
            tick += number()
            if data[i] >= 128:
                status = data[i]
                i += 1
            if status == 0xFF:  # meta event
                i += 1
                length = number()
                i += length
                continue
            if status in (0xF0, 0xF7):
                length = number()
                i += length
                continue
            pitch = data[i]
            i += 1
            if status >> 4 in (0xC, 0xD):
                continue
            velocity = data[i]
            i += 1
            if status >> 4 == 9 and velocity:
                sounding[pitch] = tick
            elif status >> 4 in (8, 9) and pitch in sounding:
                start = sounding.pop(pitch)
                notes.append((start, tick - start, pitch))
        tracks.append(sorted(notes))
    return division, [notes for notes in tracks if notes]


def cut(notes, division):
    out, base = [], 0.0
    for first, last in CUT:
        out += [(base + start / division - first, length / division, pitch)
                for start, length, pitch in notes if first * division <= start < last * division]
        base += last - first
    return out


def columns(tiles):
    """A higher note goes right, a lower one left, a jump two columns; at the edge it comes back."""
    result, column, previous = [], 3, None
    for _, _, pitch in tiles:
        if previous is not None and pitch != previous:
            step = (2 if abs(pitch - previous) >= JUMP else 1) * (1 if pitch > previous else -1)
            target = min(3, max(0, column + step))
            column = target if target != column else column - step
        previous = pitch
        result.append(column)
    return result


def main():
    division, (right, left) = read_tracks(MIDI.read_bytes())
    tiles = cut(right, division)
    lines = [(start, length, pitch, str(column + 1)) for (start, length, pitch), column in zip(tiles, columns(tiles))]
    lines += [(start, length, pitch, "L") for start, length, pitch in cut(left, division)]
    text = ["# Für Elise, Ludwig van Beethoven. From Mutopia 931 (public domain) by tools/midi_to_song.py.",
            "# start length pitch column (1-4: a tile; L: the left hand)"]
    text += [f"{start * SECONDS_PER_QUARTER:.4f} {length * SECONDS_PER_QUARTER:.4f} {pitch} {column}"
             for start, length, pitch, column in sorted(lines, key=lambda line: (line[0], line[3] == "L"))]
    SONG.parent.mkdir(parents=True, exist_ok=True)
    SONG.write_text("\n".join(text) + "\n", encoding="utf-8", newline="\n")
    print(f"{len(tiles)} tiles, {len(lines) - len(tiles)} left-hand notes")


if __name__ == "__main__":
    main()
