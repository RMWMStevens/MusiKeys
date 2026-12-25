"""Writes the song files of the app from the Mutopia MIDI files in tools/midi/.

    python tools/midi_to_song.py

A song file has one line per note: start, length (both in seconds), MIDI pitch, and the column 1 to 4 of its
tile, or L for a note that plays by itself. Notes of one tile share their start and column: one tap plays them
all. The lines `pedal off` and `gain 0.4` change how the song sounds (default: pedal on, gain 0.6).

A tile is a moment of the right hand on the song's grid, with the rest of its chord. Faster notes, grace notes
and the left hand play by themselves. Where the right hand has no tile for over 3 s, chords of the left hand
become tiles too. The right hand is the first track of the file and all other tracks count as the left hand,
unless `left_first` is set.
"""
import struct
import sys
from dataclasses import dataclass, field
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
MIDI = ROOT / "tools/midi"
SONGS_FOLDER = ROOT / "app/src/main/assets/songs"

GAP = 0.25     # seconds: the shortest time between two tiles
QUIET = 3.0    # seconds without a tile after which the left hand's chords become tiles
JUMP = 3       # semitones from which a tile moves two columns


@dataclass
class Song:
    name: str          # the song file
    title: str
    mutopia: int       # the piece number on mutopiaproject.org
    midi: str
    grid: float        # a tile starts on a multiple of this many quarter notes
    parts: list        # what is played: (from, to, quarter notes a minute), places in quarter notes of the file
    melody_only: bool = False  # no tile below a longer note that still sounds
    left_first: bool = False   # the file's first track is the left hand
    pedal: bool = True         # each note rings at least a second
    gain: float = 0.6          # keeps the limiter below 0.5% of the samples
    licence: str = "public domain"  # of the MIDI file, as the song file says it


def at_speed(speed, *ranges):
    return [(first, last, speed) for first, last in ranges]


SONGS = [
    # The second half is repeated
    Song("ode_to_joy", "Ode to Joy, Ludwig van Beethoven", 528, "ode.mid", 0.5, at_speed(88, (0, 64), (32, 64)),
         melody_only=True, pedal=False, gain=0.4),
    Song("minuet_in_g", "Minuet in G, Christian Petzold", 75, "anna-magdalena-04.mid", 0.5, at_speed(96, (0, 96)),
         pedal=False, gain=0.55),
    Song("prelude_in_c", "Prelude in C, Johann Sebastian Bach", 5, "wtk1-prelude1.mid", 0.5,
         at_speed(66, (0, 76), (136, 140)), left_first=True),
    # The opening theme with its written repeats (A A B B, ending on A), slower than the score's 72
    Song("fur_elise", "Für Elise, Ludwig van Beethoven", 931, "fur_Elise_WoO59.mid", 0.25,
         at_speed(60, (0, 12), (0, 11), (12, 33), (33, 34.5), (13.5, 33), (34.5, 35.25))),
    Song("gymnopedie_1", "Gymnopédie No. 1, Erik Satie", 37, "gymnopedie_1.mid", 1, at_speed(76, (6, 30), (36, 117)),
         melody_only=True, gain=0.5),
    Song("the_entertainer", "The Entertainer, Scott Joplin", 263, "entertainer.mid", 0.25, at_speed(60, (0, 71.25)),
         pedal=False, gain=0.35),
    # Faster per part, as the piece does
    Song("mountain_king", "In the Hall of the Mountain King, Edvard Grieg", 1888,
         "Dans_l_antre_du_roi_de_la_montagne.mid", 0.5,
         [(20, 36, 88), (52, 68, 92), (100, 116, 96), (116, 132, 100), (132, 148, 104), (148, 164, 108),
          (164, 180, 112), (180, 196, 116), (276, 292, 120), (300, 308, 120)],
         melody_only=True, pedal=False, gain=0.45),
    Song("rondo_alla_turca", "Rondo alla Turca, Wolfgang Amadeus Mozart", 108, "KV331_3_RondoAllaTurca.mid", 0.5,
         at_speed(120, (0, 128)), pedal=False, gain=0.35),
    # The opening, then the end of the piece: the two join on the same bar
    Song("clair_de_lune", "Clair de lune, Claude Debussy", 1778, "debussy_Ste_Bergamesq_Clair.mid", 0.25,
         at_speed(75, (0, 36), (261, 322.5)), gain=0.5),
    # With "Tap every note" on: slower, so each note of the melody can be a tile
    Song("prelude_in_c_every", "Prelude in C, every note, Johann Sebastian Bach", 5, "wtk1-prelude1.mid", 0.25,
         at_speed(60, (0, 76), (136, 140)), left_first=True),
    Song("rondo_alla_turca_every", "Rondo alla Turca, every note, Wolfgang Amadeus Mozart", 108,
         "KV331_3_RondoAllaTurca.mid", 0.25, at_speed(60, (0, 64)), pedal=False, gain=0.35),
    # The songs to earn. Lullaby: both verses, without the two bars before the voice starts
    Song("lullaby", "Lullaby, Johannes Brahms", 1037, "Wiegenlied.mid", 0.5,
         at_speed(72, (5.5, 53.5), (5.5, 53.5)), gain=0.45),
    # From the entry of the first violin to the end of the well-known high part, then the last two bars
    Song("canon_in_d", "Canon in D, Johann Pachelbel", 2047, "canon_per_3_violini_e_basso.mid", 0.5,
         at_speed(63, (8, 72), (216, 225)), pedal=False, gain=0.4,
         licence="CC BY 4.0, Michael Fischer v. Mollard, changed"),
    Song("traumerei", "Träumerei, Robert Schumann", 504, "SchumannOp15No07.mid", 0.5, at_speed(72, (0, 97)),
         melody_only=True, gain=0.4),
    Song("prelude_in_e_minor", "Prelude in E minor, Frédéric Chopin", 921, "Chop-28-4a.mid", 0.25,
         at_speed(72, (0, 103)), gain=0.35),
    Song("waltz_in_a_flat", "Waltz in A-flat, Johannes Brahms", 794, "waltz-op39-15.mid", 0.5,
         at_speed(108, (0, 131)), gain=0.3),
]

# Notes of a MIDI file that differ from a printed score: (hand, place in quarter notes, pitch in the file, right
# pitch), and a length in quarter notes where that differs too. A pitch of None in the file adds the note.
FIXES = {
    # Against G. Schirmer's Library vol. 205 (1899), archive.org/details/31761045200615
    "Dans_l_antre_du_roi_de_la_montagne.mid": [
        ("right", 105, 53, 54), ("right", 107, 52, 54), ("left", 123, 50, 48), ("right", 171, 65, 64),
        ("right", 177, 64, 62), ("right", 179, 64, 62), ("left", 185, 50, 49), ("left", 187, 50, 48)],
    # Against E. Fromont's first edition (1905), archive.org/details/suitebergamasque00debu
    "debussy_Ste_Bergamesq_Clair.mid": [
        ("left", 261, 37, 37, 2), ("left", 261, 44, 44, 2), ("left", 266, None, 49, 4),
        ("left", 283.5, 39, 39, 3)],
    # Against Breitkopf & Härtel's Sonaten und Phantasien, archive.org/details/sonatenundphanta12moza
    "KV331_3_RondoAllaTurca.mid": [("right", 39, 84, 84, 1)],
    # Against Breitkopf & Härtel's Robert Schumann's Werke, series VII (1880), digitale-sammlungen.de/view/bsb11461738
    "SchumannOp15No07.mid": [
        ("left", 18, 57, 57, 3.9349), ("left", 21.9349, None, 57, 4.5651), ("right", 31, 64, 64, 1.5),
        ("right", 30.8698, 72, 72, 0.1302), ("right", 31, None, 72, 2), ("right", 41, 67, 67, 1),
        ("right", 42, None, 67, 0.5), ("right", 57, 74, 74, 1), ("right", 58, None, 74, 0.5),
        ("left", 63.5, 58, 58, 0.5), ("left", 64, None, 59, 0.5), ("right", 86, 74, 74, 2.5),
        ("right", 88.5, None, 74, 0.5), ("left", 90, None, 60, 2)],
}


def read_tracks(data):
    """Returns the notes of each track that has some, as (place, length, pitch) in quarter notes."""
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
            if status in (0xFF, 0xF0, 0xF7):  # a meta event has its type first
                i += status == 0xFF
                length = number()
                i += length
                continue
            pitch = data[i]
            i += 1
            if status >> 4 in (0xC, 0xD):
                continue
            velocity = data[i]
            i += 1
            if status >> 4 not in (8, 9):
                continue
            # A key can start again before it is let go, when two voices share it
            if pitch in sounding:
                start = sounding.pop(pitch)
                if tick > start:
                    notes.append((start / division, (tick - start) / division, pitch))
            if status >> 4 == 9 and velocity:
                sounding[pitch] = tick
        tracks.append(sorted(notes))
    return [notes for notes in tracks if notes]


def fix(hands, fixes):
    """Puts wrong notes right. Fails when a note to change is not there."""
    for hand, place, wrong, right, *length in fixes:
        notes = hands[hand == "left"]
        if wrong is None:
            notes.append((place, length[0], right))
        else:
            found = [note for note in notes if abs(note[0] - place) < 1e-3 and note[2] == wrong]
            if not found:
                sys.exit(f"No {hand}-hand note {wrong} at {place}: the fix does not match the file")
            for note in found:
                notes.remove(note)
                notes.append((note[0], length[0] if length else note[1], right))
        notes.sort()


@dataclass
class Note:
    start: float   # seconds
    length: float  # seconds
    place: float   # quarter notes in the score
    pitch: int
    column: str = "L"


def cut(notes, parts):
    """Returns the notes of the parts, one after the other."""
    out, base = [], 0.0
    for first, last, speed in parts:
        second = 60 / speed
        out += [Note(base + (place - first) * second, length * second, place, pitch)
                for place, length, pitch in notes if first - 1e-6 <= place < last - 1e-6]
        base += (last - first) * second
    return out


def moments(notes):
    """Returns the notes grouped by the moment they start."""
    groups = {}
    for note in notes:
        groups.setdefault(round(note.start, 4), []).append(note)
    return sorted(groups.items())


def tiles_of(song, right, left):
    def wanted(start, group):
        place, top = group[0].place, max(note.pitch for note in group)
        if abs(place / song.grid - round(place / song.grid)) > 1e-3:
            return False
        return not (song.melody_only and any(
            other.start < start - 1e-3 and other.start + other.length > start + 1e-3 and other.pitch > top
            for other in right))

    tiles, last = {}, -9.0
    for start, group in moments(right):
        if start - last >= GAP - 1e-3 and wanted(start, group):
            tiles[start] = group
            last = start
    for before, after in zip(sorted(tiles), sorted(tiles)[1:]):
        if after - before > QUIET:
            tiles |= {start: group for start, group in moments(left)
                      if before + GAP < start < after - GAP and len(group) > 1}
    return tiles


def columns(pitches):
    """A higher note goes right, a lower one left, a jump two columns; at the edge it comes back."""
    result, column, previous = [], 3, None
    for pitch in pitches:
        if previous is not None and pitch != previous:
            step = (2 if abs(pitch - previous) >= JUMP else 1) * (1 if pitch > previous else -1)
            target = min(3, max(0, column + step))
            column = target if target != column else column - step
        previous = pitch
        result.append(column)
    return result


def switch_repeats(starts, tops, where):
    """Alternates a run of 4 or more tiles in a row with the same top pitch in one column: the even places
    move to the nearest column that has no tile directly before or after them. One finger then need not tap
    6 times a second at 150%, and the flashing stays under the limit (checked by the host test
    flashes_everySong_atEverySpeed_staysUnderTheLimit in app/src/test/cpp/rules_test.cpp).
    Returns the new columns, 0 to 3."""
    result = list(where)
    n = len(starts)
    i = 0
    while i < n:
        j = i
        while j + 1 < n and tops[j + 1] == tops[i] and result[j + 1] == result[i]:
            j += 1
        if j - i + 1 >= 4:
            own = result[i]
            for k in range(i + 1, j + 1, 2):
                before = result[k - 1]
                after = result[k + 1] if k + 1 < n else None
                for candidate in (own - 1, own + 1, own - 2, own + 2, own - 3, own + 3):
                    if 0 <= candidate <= 3 and candidate != own and candidate not in (before, after):
                        result[k] = candidate
                        break
        i = j + 1
    return result


# Tiles that move although the repeat rule leaves them: at 150% that part has too many tiles in one column
# (found with the host test flashes_everySong_atEverySpeed_staysUnderTheLimit).
# (song name, start in seconds): the new column, 1 to 4.
COLUMN_MOVES = {("rondo_alla_turca", 14.75): 2}


def convert(song):
    """Returns the text of a song file, and the number of tiles."""
    hands = read_tracks((MIDI / song.midi).read_bytes())
    if song.left_first:
        hands.reverse()
    first, *others = hands
    hands = [first, sorted(note for track in others for note in track)]
    fix(hands, FIXES.get(song.midi, []))
    right, left = (cut(hand, song.parts) for hand in hands)
    tiles = tiles_of(song, right, left)
    starts = sorted(tiles)
    tops = [max(note.pitch for note in tiles[start]) for start in starts]
    where = switch_repeats(starts, tops, columns(tops))
    for i, start in enumerate(starts):
        move = COLUMN_MOVES.get((song.name, round(start, 4)))
        if move is not None:
            where[i] = move - 1
    if any(b - a < GAP - 1e-3 for a, b in zip(starts, starts[1:])):
        sys.exit(f"{song.name}: two tiles less than {GAP} s apart")
    if any(a != b and c == d for a, b, c, d in zip(tops, tops[1:], where, where[1:])):
        sys.exit(f"{song.name}: two different notes in a row in one column")
    for start, column in zip(starts, where):
        for note in tiles[start]:
            note.column = str(column + 1)

    text = [f"# {song.title}. From Mutopia {song.mutopia} ({song.licence}) by tools/midi_to_song.py.",
            "# start length pitch column (1-4: a tile; L: plays by itself)"]
    if not song.pedal:
        text.append("pedal off")
    if song.gain != 0.6:
        text.append(f"gain {song.gain}")
    # Notes of one tile must have the same start in the file too
    for note in sorted(right + left, key=lambda note: (round(note.start, 4), note.column == "L")):
        start = round(note.start, 4)
        if note.column != "L":
            start = min(starts, key=lambda tile: abs(tile - start))
        text.append(f"{start:.4f} {note.length:.4f} {note.pitch} {note.column}")
    return "\n".join(text) + "\n", len(starts)


def main():
    SONGS_FOLDER.mkdir(parents=True, exist_ok=True)
    for song in SONGS:
        text, tiles = convert(song)
        (SONGS_FOLDER / f"{song.name}.txt").write_text(text, encoding="utf-8", newline="\n")
        print(f"{song.name}: {tiles} tiles")


if __name__ == "__main__":
    main()
