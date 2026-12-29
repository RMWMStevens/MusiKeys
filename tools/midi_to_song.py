"""Writes the song files of the app.

    python tools/midi_to_song.py                  all songs
    python tools/midi_to_song.py {id} {id} ...    only these

A song comes from one of three places: a Mutopia MIDI file in tools/midi/ (`SONGS` below), such a file with its
settings in tools/pieces/, or our own arrangement in tools/tunes/ (see tunes.py).

A song file has one line per note: start, length (both in seconds), MIDI pitch, and the column 1 to 4 of its
tile, or L for a note that plays by itself. Notes of one tile share their start and column: one tap plays them
all. A key that both hands strike at the same moment sounds once, until the later of the two ends; where one of
the two is a tile, the tile's note stays. The line `pedal off` changes how the song sounds (default: pedal on). The line `top 150` is the song's
top speed in percent (default: 200): a song that fails the flash test in `rules_test.cpp` gets a lower one.
The app sets each song's volume from its notes, so the file holds no gain.

The tiles are the melody: the top voice of the right hand (a note under a longer, higher one that still sounds
is not melody) and the left hand where the song's `tune` says the tune goes on there. A tile holds the whole
chord of its moment. Two tiles stand at least 0.15 s apart. Where the melody is faster, the best choice over
the whole song is taken: the most tiles, then the notes on a beat and the long ones. Grace notes (under 0.07 s)
and the accompaniment play by themselves. Where the melody rests for over 3 s, chords of the left hand on the
song's grid become tiles. The first moment of a song is always a tile.
In a MIDI file the right hand is the first track and all other tracks count as the left hand, unless
`left_first` is set.

At least 95% of a song's melody, grace notes aside, are tiles: below that the converter stops, unless the song
gives its `reason`.

The columns are chosen over the whole song: a higher note goes right and a lower one left as often as 4
columns allow.

A run over all songs also writes app/src/test/cpp/song_table.h, which the tests check the song files against.
"""
import json
import struct
import sys
from bisect import bisect_right
from dataclasses import dataclass, field
from pathlib import Path

from tunes import read_tune

ROOT = Path(__file__).resolve().parent.parent
MIDI = ROOT / "tools/midi"
PIECES = ROOT / "tools/pieces"
TUNES = ROOT / "tools/tunes"
SONGS_FOLDER = ROOT / "app/src/main/assets/songs"

TABLE = ROOT / "app/src/test/cpp/song_table.h"

GAP = 0.15     # seconds: the shortest time between two tiles
FILL_GAP = 0.25  # seconds: and between two chords of the left hand where the melody rests
GRACE = 0.07   # seconds: a shorter note is a grace note and plays by itself
SHARE = 95     # percent of the melody that must be tiles, unless the song says why not
QUIET = 3.0    # seconds without a tile after which the left hand's chords become tiles
JUMP = 3       # semitones from which a tile moves two columns where it can
LONG = 0.4     # seconds from which a note counts as long: where only one of two notes fits, it goes first
TAIL = 1.5     # seconds after the last tile at which the app ends a song (kTail in core/game.h)
RING_OUT = 0.5  # and seconds after the end of a long last tile that is held (kRingOut in core/game.h)
LONG_TILE = 1.0 - 1e-6  # seconds from which every tile can be held (kLongTile in core/song.h)
CROWD = 1.5    # seconds within which a 4th tile of one column flashes too often at 150% speed


@dataclass
class Song:
    name: str          # the song file
    title: str
    mutopia: int       # the piece number on mutopiaproject.org
    midi: str
    grid: float        # a left hand's chord in a rest is a tile on a multiple of this many quarter notes
    parts: list        # what is played: (from, to, quarter notes a minute), places in quarter notes of the file
    left_first: bool = False   # the file's first track is the left hand
    pedal: bool = True         # each note rings at least a second
    licence: str = "public domain"  # of the MIDI file, as the song file says it
    tune: tuple = ()           # (from, to) in quarter notes of the file, where the left hand has the tune
    hands: tuple = ()          # the right and left hand of a tune file, instead of a MIDI file
    beats: frozenset = frozenset()  # of a tune file: the places on a beat
    top: int = 200             # the top speed in percent; a busy song flashes over the limit above it
    reason: str = ""           # why fewer than SHARE percent of its melody are tiles


def at_speed(speed, *ranges):
    return [(first, last, speed) for first, last in ranges]


SONGS = [
    # The second half is repeated
    Song("ode_to_joy", "Ode to Joy, Ludwig van Beethoven", 528, "ode.mid", 0.5, at_speed(88, (0, 64), (32, 64)),
         pedal=False),
    Song("minuet_in_g", "Minuet in G, Christian Petzold", 75, "anna-magdalena-04.mid", 0.5, at_speed(96, (0, 96)),
         pedal=False),
    Song("prelude_in_c", "Prelude in C, Johann Sebastian Bach", 5, "wtk1-prelude1.mid", 0.5,
         at_speed(66, (0, 76), (136, 140)), left_first=True),
    # The opening theme with its written repeats (A A B B, ending on A), slower than the score's 72
    Song("fur_elise", "Für Elise, Ludwig van Beethoven", 931, "fur_Elise_WoO59.mid", 0.25,
         at_speed(60, (0, 12), (0, 11), (12, 33), (33, 34.5), (13.5, 33), (34.5, 35.25)),
         tune=((18.5, 22),), top=150),  # the hands take turns on the high-low part
    Song("gymnopedie_1", "Gymnopédie No. 1, Erik Satie", 37, "gymnopedie_1.mid", 1, at_speed(76, (6, 30), (36, 117))),
    Song("the_entertainer", "The Entertainer, Scott Joplin", 263, "entertainer.mid", 0.25, at_speed(60, (0, 71.25)),
         pedal=False, tune=((4.75, 6.5),)),  # the end of the intro is in the left hand alone
    # Faster per part, as the piece does
    Song("mountain_king", "In the Hall of the Mountain King, Edvard Grieg", 1888,
         "Dans_l_antre_du_roi_de_la_montagne.mid", 0.5,
         [(20, 36, 88), (52, 68, 92), (100, 116, 96), (116, 132, 100), (132, 148, 104), (148, 164, 108),
          (164, 180, 112), (180, 196, 116), (276, 292, 120), (300, 308, 120)],
         pedal=False, top=150),
    Song("rondo_alla_turca", "Rondo alla Turca, Wolfgang Amadeus Mozart", 108, "KV331_3_RondoAllaTurca.mid", 0.5,
         at_speed(120, (0, 128)), pedal=False, top=150,
         reason="Its quick notes come 0.125 s apart, closer than two tiles can stand, also 10% slower."),
    # The opening, then the end of the piece: the two join on the same bar
    Song("clair_de_lune", "Clair de lune, Claude Debussy", 1778, "debussy_Ste_Bergamesq_Clair.mid", 0.25,
         at_speed(75, (0, 36), (261, 322.5))),
    # The songs to earn. Lullaby: both verses, without the two bars before the voice starts
    Song("lullaby", "Lullaby, Johannes Brahms", 1037, "Wiegenlied.mid", 0.5,
         at_speed(72, (5.5, 53.5), (5.5, 53.5))),
    # From the entry of the first violin to the end of the well-known high part, then the last two bars
    Song("canon_in_d", "Canon in D, Johann Pachelbel", 2047, "canon_per_3_violini_e_basso.mid", 0.5,
         at_speed(63, (8, 72), (216, 225)), pedal=False,
         licence="CC BY 4.0, Michael Fischer v. Mollard, changed", top=180),
    Song("traumerei", "Träumerei, Robert Schumann", 504, "SchumannOp15No07.mid", 0.5, at_speed(72, (0, 97))),
    Song("prelude_in_e_minor", "Prelude in E minor, Frédéric Chopin", 921, "Chop-28-4a.mid", 0.25,
         at_speed(72, (0, 103))),
    Song("waltz_in_a_flat", "Waltz in A-flat, Johannes Brahms", 794, "waltz-op39-15.mid", 0.5,
         at_speed(108, (0, 131))),
    # More songs to earn, easiest to hardest
    # Arabesque: the printed repeats played out (the file holds the page order, both endings included):
    # intro, A with its first ending, A again with the second ending, B likewise, then the coda
    Song("arabesque", "Arabesque, Friedrich Burgmüller", 203, "25EF-02.mid", 0.5,
         at_speed(100, (0, 20), (4, 18), (20, 22), (22, 54), (22, 52), (54, 56), (56, 66)),
         pedal=False, top=150),
    # Pathétique: the opening theme (bars 1-16), the F minor part (17-28) and the return (29-36)
    Song("pathetique_slow", "Pathétique Sonata, slow part, Ludwig van Beethoven", 295, "pathetique-2.mid", 0.5,
         at_speed(60, (0, 72)),
         reason="Its quick notes come 0.125 s apart, closer than two tiles can stand, also 10% slower."),
    # Raindrop Prelude: the opening section (bars 1-27), ended where its half notes end (beat 2 of
    # bar 27): the app ends a song 1.5 s after the last tile, so the print's repeated A-flats after it
    # would be cut off
    Song("raindrop_prelude", "Raindrop Prelude, Frédéric Chopin", 471, "Chop-28-15.mid", 0.5,
         at_speed(84, (0, 106)),
         reason="Its quick notes come 0.10 s apart, closer than two tiles can stand, also 10% slower."),
    # Toccata: the opening to the held chord at the start of bar 22, where the print begins a new
    # section (bar 21 itself ends mid-run). The fugue comes later in the file and is left out
    Song("toccata_d_minor", "Toccata in D minor, Johann Sebastian Bach", 1780, "ToccataFugue.mid", 1,
         at_speed(60, (0, 86)), pedal=False,
         reason="Its quick notes come 0.125 s apart, closer than two tiles can stand, also 10% slower.", top=130),
    # Maple Leaf Rag: strains A and B with their written repeats, ending at the printed barline
    # after the second ending (the file's bar grid sits half a beat after the print's)
    Song("maple_leaf_rag", "Maple Leaf Rag, Scott Joplin", 23, "maple.mid", 0.5,
         at_speed(100, (0, 128.5)), pedal=False,
         tune=((12.5, 15), (44.5, 47)), top=150),  # the rising run is in the left hand alone
    # Arabesque No. 1: the opening (bars 1-32); the opening run goes from hand to hand, so it is tapped whole
    Song("arabesque_1", "Arabesque No. 1, Claude Debussy", 1777, "debussy_Arabesque_1.mid", 0.5,
         at_speed(110, (0, 128)), tune=((0, 8),), top=170),
    # Minute Waltz: the A section with its written repeat. The file holds the repeat written out,
    # so this plays to the chord of the second ending, where the print has Fine
    Song("minute_waltz", "Minute Waltz, Frédéric Chopin", 483, "chopin_valse_op64_no1.mid", 1,
         at_speed(133, (0, 155)), pedal=False, top=160),
    # Fantaisie-Impromptu: the allegro opening (bars 4-40), from one bar before the right hand starts
    Song("fantaisie_impromptu", "Fantaisie-Impromptu, Frédéric Chopin", 1693, "chopin_fantaisie-impromptu.mid", 1,
         at_speed(120, (12, 160)), pedal=False,
         reason="Its quick notes come 0.125 s apart, closer than two tiles can stand, also 10% slower.", top=130),
    # Revolutionary Étude: the opening (bars 1-40) at the printed tempo
    Song("revolutionary_etude", "Revolutionary Étude, Frédéric Chopin", 743, "op-10-12-wfi.mid", 1,
         at_speed(160, (0, 160)), pedal=False,
         # The left hand runs alone here: it has the tune
         tune=((2, 7), (10, 15), (32, 39), (69, 79), (108.5, 112), (138, 144)),
         reason="Its quick notes come 0.09 s apart, closer than two tiles can stand, also 10% slower.", top=150),
]

# Notes of a MIDI file that differ from a printed score: (hand, place in quarter notes, pitch in the file, right
# pitch), and a length in quarter notes where that differs too. A pitch of None in the file adds the note; a
# right pitch of None deletes it. A ">" in the hand moves the note to the other hand
FIXES = {
    # Against Peters's sonatas and the Schirmer edition (1923), pages 148-149: the low A-flat of bar 29 is a
    # dotted eighth. The turns of bars 20-21 are not played out, as in the file
    "pathetique-2.mid": [("left", 56, 32, 32, 0.75)],
    # Against the Universal Edition (archive.org/details/31761086240850), printed page 23: the file
    # puts left-hand chord tones in the right-hand track, cuts some tied notes and chords short, and has
    # two wrong pitches, one doubled note and one missing chord note
    "Chop-28-15.mid": [
        ("right>left", 8, 66, 66), ("right>left", 8, 60, 60), ("right>left", 8.75, 68, 68),
        ("right>left", 9, 70, 70), ("right>left", 11, 61, 61), ("right>left", 11, 68, 68),
        ("right>left", 12, 60, 60), ("right>left", 12, 68, 68), ("right>left", 13, 66, 66),
        ("right>left", 14, 61, 61), ("right>left", 14, 65, 65),
        ("right>left", 15, 60, 60), ("right>left", 15, 66, 66),
        ("right>left", 24, 66, 66), ("right>left", 24, 60, 60), ("right>left", 24.75, 68, 68),
        ("right>left", 25, 70, 70), ("right>left", 27, 61, 61), ("right>left", 27, 68, 68),
        ("right>left", 28, 68, 68), ("right>left", 28, 60, 60), ("right>left", 29, 63, 66),
        ("right>left", 84, 66, 66), ("right>left", 84, 60, 60), ("right>left", 84.75, 68, 68),
        ("right>left", 85, 70, 70), ("right>left", 87, 61, 61), ("right>left", 87, 68, 68),
        ("right>left", 88, 60, 60, 2), ("right>left", 88, 68, 68),
        ("right", 89, 60, None), ("right>left", 89, 66, 66),
        ("right>left", 90, 61, 61), ("right>left", 90, 65, 65),
        ("right>left", 91, 60, 60), ("right>left", 91, 66, 66),
        ("right>left", 100, 66, 66), ("right>left", 100, 60, 60), ("right>left", 100.75, 68, 68),
        ("right>left", 101, 70, 70), ("right>left", 103, 63, 63), ("right>left", 104, 66, 66),
        ("left", 0.5, 56, 56, 1), ("left", 3.5, 56, 56, 1), ("left", 48.5, 56, 56, 1),
        ("left", 71.5, 53, 53, 1), ("left", 76.5, 56, 56, 1), ("left", 79.5, 56, 56, 1),
        ("left", 92.5, 56, 56, 1), ("left", 95.5, 56, 56, 1), ("left", 103.5, 56, 56, 1),
        ("left", 8.5, 56, 56, 0.25), ("left", 24.5, 56, 56, 0.25), ("left", 84.5, 56, 56, 0.25),
        ("left", 100.5, 56, 56, 0.25),
        ("left", 33, None, 60, 0.5), ("left", 6, 58, 56),
        ("left", 80, 63, 63, 3), ("left", 80, 66, 66, 3),
        ("left", 93, 61, 61, 3), ("left", 93, 65, 65, 3),
        ("left", 96, 63, 63, 3), ("left", 96, 66, 66, 3)],
    # Against the Durand edition (1904), archive.org/details/deuxarabesquespo00debu, pages 1-2: the file
    # doubles left-hand notes into the right-hand track, has two wrong left-hand pitches and misses one
    # melody note
    "debussy_Arabesque_1.mid": [
        ("right", 0, 61, None), ("right", 3.66667, 59, None),
        ("right", 4, 57, None), ("right", 7.66667, 56, None),
        ("left", 27.5, 47, 49), ("left", 35.5, 47, 49),
        ("right", 123, None, 69, 0.333333)],
    # Against the B. F. Wood edition (plate B.F.W. 5073-10), archive.org/details/31761108753419,
    # pages 72-74: two wrong left-hand pitches in bar 16, one wrong right-hand pitch in bar 19 and one
    # wrong left-hand pitch in bar 34
    "chopin_fantaisie-impromptu.mid": [
        ("left", 60.333333, 54, 51), ("left", 61.66667, 54, 51),
        ("right", 72.25, 80, 76),
        ("left", 132, 49, 52)],
    # Against the old Op. 10 edition (plate V. A. 95), pages 42-43: in bar 27 the two left-hand notes are
    # even sixteenths
    "op-10-12-wfi.mid": [
        ("left", 105.5, 67, 67, 0.25), ("left", 105.875, 65, None), ("left", 105.75, None, 65, 0.25)],
    # Against the Bach-Gesellschaft edition, volume 15, pages 267-268: the fermata chord of bar 12 has
    # F3 and A3 too. The mordents, the trill and the rolled chord of bar 2 are as in the file.
    # The file puts four A3s of the tune in the left hand's track
    "ToccataFugue.mid": [("left", 44, None, 53, 1), ("left", 44, None, 57, 1)]
    + [("left>right", place, 57, 57) for place in (62, 63, 66, 67)],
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
    """Puts wrong notes right. Fails when a note to change is not there, or a note to add already is. A ">"
    in the hand moves the note to the other hand; a right pitch of None deletes the note."""
    for hand, place, wrong, right, *length in fixes:
        source, target = hand.split(">")[0], hand.split(">")[-1]
        notes, others = hands[source == "left"], hands[target == "left"]
        found = [note for note in notes
                 if abs(note[0] - place) < 1e-3 and note[2] == (right if wrong is None else wrong)]
        if wrong is None:
            if found:
                sys.exit(f"The {source}-hand note {right} at {place} is there already: remove the fix")
            notes.append((place, length[0], right))
        elif not found:
            sys.exit(f"No {source}-hand note {wrong} at {place}: the fix does not match the file")
        else:
            for note in found:
                notes.remove(note)
                if right is not None:
                    others.append((note[0], length[0] if length else note[1], right))
        notes.sort()
        others.sort()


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


def on_grid(step, group):
    """Returns whether the moment stands on a whole number of `step` quarter notes."""
    place = group[0].place / step
    return abs(place - round(place)) <= 1e-3


def melody_of(song, right, left):
    """Returns the moments of the melody, in order: the top voice of the right hand, and the left hand where the
    song's `tune` says so. A note under a longer, higher one that still sounds is not melody."""
    melody, sounding = {}, []
    for start, group in moments(right):
        top = max(note.pitch for note in group)
        sounding = [note for note in sounding if note.start + note.length > start + 1e-3]
        if not any(note.pitch > top for note in sounding):
            melody[start] = group
        sounding += group
    for start, group in moments(left):
        if any(first - 1e-6 <= group[0].place < last - 1e-6 for first, last in song.tune):
            melody.setdefault(start, group)
    return sorted(melody.items())


def bonus(song, group):
    """Returns how much a note is worth tapping, where only one of two notes fits: on a beat, long."""
    top = max(group, key=lambda note: note.pitch)
    on_beat = round(group[0].place, 3) in song.beats if song.hands else on_grid(1, group)
    return 3 * on_beat + on_grid(0.5, group) + 5 * (top.length >= LONG)


def most(song, moments_):
    """Returns the tiles out of the moments: as many as fit GAP apart, and among those the most bonus."""
    starts = [start for start, _ in moments_]
    # By how many moments are looked at: ((tiles, bonus), the one taken last, how many were looked at before it)
    best = [((0, 0), None, 0)]
    for i, (start, group) in enumerate(moments_):
        before = bisect_right(starts, start - GAP + 1e-3, 0, i)
        count, extra = best[before][0]
        take = (count + 1, extra + bonus(song, group))
        best.append((take, i, before) if take > best[i][0] else (best[i][0], None, i))
    tiles, at = {}, len(moments_)
    while at:
        _, taken, at = best[at]
        if taken is not None:
            tiles[starts[taken]] = moments_[taken][1]
    return tiles


def tiles_of(song, right, left):
    melody = melody_of(song, right, left)
    # The first moment of the song is a tile, also when it is not the melody's: what follows too soon is none
    first, group = moments(right + left)[0]
    group = dict(melody).get(first, group)
    heard = [(start, notes) for start, notes in melody
             if start >= first + GAP - 1e-3 and max(note.length for note in notes) >= GRACE]
    tiles = {first: group, **most(song, heard)}
    for before, after in zip(sorted(tiles), sorted(tiles)[1:]):
        if after - before > QUIET:
            added = before
            for start, chord in moments(left):
                if added + FILL_GAP - 1e-3 <= start < after - FILL_GAP and len(chord) > 1 and on_grid(song.grid, chord):
                    tiles[start] = chord
                    added = start
    return tiles


def columns(tops, starts):
    """Returns a column, 0 to 3, for each tile: the best choice over the whole song. `starts` is the time of
    each tile. In order of weight:
    - the fewest moves against the melody (a higher note goes right, a lower one left);
    - the fewest jumps of JUMP semitones or more that move only one column;
    - the fewest tiles that are the 4th of their column within CROWD seconds;
    - every other move as small as it can be: 1 column, 2 for a jump;
    - tiles near the middle.
    The same note again keeps its column. A run of 4 or more of one note alternates between two columns, so
    one finger need not tap 6 times a second at 150%. Two different notes in a row are never in one column."""
    runs = []  # (top pitch, how many tiles)
    for pitch in tops:
        if runs and runs[-1][0] == pitch:
            runs[-1] = (pitch, runs[-1][1] + 1)
        else:
            runs.append((pitch, 1))

    def crowded(path, first):
        """Returns how many tiles of the path, from `first` on, have 3 of their column just before them."""
        count = 0
        for i in range(first, len(path)):
            near, j = 0, i - 1
            while j >= 0 and starts[i] - starts[j] < CROWD:
                near += path[j] == path[i]
                j -= 1
            count += near >= 3
        return count

    # By the last three columns: (cost, columns)
    best = {None: ((0, 0, 0, 0, 0), [])}
    previous = None
    for pitch, count in runs:
        options = [[first] * count for first in range(4)]
        if count >= 4:
            options = [[(first, second)[i % 2] for i in range(count)]
                       for first in range(4) for second in range(4) if first != second]
        following = {}
        for cost, path in best.values():
            for option in options:
                wrong, short, crowd, wide, side = cost
                if previous is not None:
                    move = option[0] - path[-1]
                    if move == 0:
                        continue
                    jump = abs(pitch - previous) >= JUMP
                    if (move > 0) != (pitch > previous):
                        wrong += 1
                    elif jump and abs(move) < 2:
                        short += 1
                    else:
                        wide += abs(move) - (2 if jump else 1)
                # The second column of a run is the nearest one where that costs nothing else
                wide += abs(option[1] - option[0]) - 1 if count >= 4 else 0
                side += sum(abs(2 * column - 3) for column in option)
                new = path + option
                crowd += crowded(new, len(path))
                total = (wrong, short, crowd, wide, side)
                key = tuple(new[-3:])
                if key not in following or total < following[key][0]:
                    following[key] = (total, new)
        best, previous = following, pitch
    return min(best.values())[1]


def tune_song(path):
    """Returns the song of a tune file, see tunes.py."""
    header, right, left = read_tune(path)
    speed = float(header["speed"])
    return Song(path.stem, f"{header['title']}, {header['by']}", 0, "", 0.25, at_speed(speed, (0, header["end"])),
                pedal=header.get("pedal") == "on", hands=(right, left), beats=frozenset(header["beats"]),
                top=int(header.get("top", 200)), reason=header.get("reason", ""))


def piece(path):
    """Returns the song of a file in tools/pieces/: a `Song` as JSON, with its fixes and the print checked."""
    data = json.loads(path.read_text(encoding="utf-8"))
    data.pop("print")
    fixes = [tuple(fix) for fix in data.pop("fixes", [])]
    if fixes:
        FIXES[data["midi"]] = fixes
    data["parts"] = [tuple(part) for part in data["parts"]]
    data["tune"] = tuple(tuple(span) for span in data.get("tune", ()))
    return Song(path.stem, **data)


def all_songs(wanted):
    """Returns every song, or only the ones named: then no other file is read."""
    def named(name):
        return not wanted or name in wanted

    known = {song.name for song in SONGS} | {path.stem for path in [*PIECES.glob("*.json"), *TUNES.glob("*.txt")]}
    unknown = sorted(set(wanted) - known)
    if unknown:
        sys.exit(f"No song, piece or tune is called: {', '.join(unknown)}")
    return ([song for song in SONGS if named(song.name)]
            + [piece(path) for path in sorted(PIECES.glob("*.json")) if named(path.stem)]
            + [tune_song(path) for path in sorted(TUNES.glob("*.txt")) if named(path.stem)])


def midi_hands(song):
    hands = read_tracks((MIDI / song.midi).read_bytes())
    if song.left_first:
        hands.reverse()
    first, *others = hands
    hands = [first, sorted(note for track in others for note in track)]
    fix(hands, FIXES.get(song.midi, []))
    return hands


def convert(song):
    """Returns the text of a song file, the number of tiles and the percent of the melody that are tiles."""
    right, left = (cut(hand, song.parts) for hand in song.hands or midi_hands(song))
    tiles = tiles_of(song, right, left)
    starts = sorted(tiles)
    tops = [max(note.pitch for note in tiles[start]) for start in starts]
    melody = [start for start, group in melody_of(song, right, left)
              if max(note.length for note in group) >= GRACE]
    share = 100 * sum(start in tiles for start in melody) / len(melody)
    if share < SHARE and not song.reason:
        sys.exit(f"{song.name}: {share:.1f}% of the melody are tiles, under {SHARE}%: make it up to 10% slower, "
                 "or give its `reason`")
    if share >= SHARE and song.reason:
        sys.exit(f"{song.name}: {share:.1f}% of the melody are tiles: take its `reason` out")
    where = columns(tops, starts)
    if any(b - a < GAP - 1e-3 for a, b in zip(starts, starts[1:])):
        sys.exit(f"{song.name}: two tiles less than {GAP} s apart")
    if any(a != b and c == d for a, b, c, d in zip(tops, tops[1:], where, where[1:])):
        sys.exit(f"{song.name}: two different notes in a row in one column")
    for start, column in zip(starts, where):
        for note in tiles[start]:
            note.column = str(column + 1)

    source = f"Our version of tools/tunes/{song.name}.txt" if song.hands else \
        f"From Mutopia {song.mutopia} ({song.licence})"
    text = [f"# {song.title}. {source} by tools/midi_to_song.py.",
            "# start length pitch column (1-4: a tile; L: plays by itself)"]
    if not song.pedal:
        text.append("pedal off")
    if song.top != 200:
        text.append(f"top {song.top}")
    # Notes of one tile must have the same start in the file too. What starts after the song has ended is left out.
    # A long last tile that is held keeps the song going past TAIL, as `endsAt` in core/game.h does
    held = max(tiles[starts[-1]], key=lambda note: note.pitch).length
    end = starts[-1] + (max(TAIL, held + RING_OUT) if held >= LONG_TILE else TAIL)
    heard = [note for note in right + left if note.start <= end]
    # A key both hands strike at once sounds once, until the longer of the two ends: the tile's note stays
    keys = {}
    for note in sorted(heard, key=lambda note: (round(note.start, 4), note.column == "L")):
        kept = keys.setdefault((round(note.start, 4), note.pitch), note)
        kept.length = max(kept.length, note.length)
    for note in keys.values():
        start = round(note.start, 4)
        if note.column != "L":
            start = min(starts, key=lambda tile: abs(tile - start))
        text.append(f"{start:.4f} {note.length:.4f} {note.pitch} {note.column}")
    return "\n".join(text) + "\n", len(starts), share


def main():
    """Writes every song, or only the ones named. Says per song its length in seconds, tiles, pedal, top speed
    and the percent of its melody that are tiles. A run over all songs writes the tests' table too."""
    SONGS_FOLDER.mkdir(parents=True, exist_ok=True)
    rows = []
    for song in all_songs(sys.argv[1:]):
        text, tiles, share = convert(song)
        (SONGS_FOLDER / f"{song.name}.txt").write_text(text, encoding="utf-8", newline="\n")
        notes = [line.split() for line in text.splitlines() if line[0].isdigit()]
        length = max(float(start) + float(long) for start, long, *_ in notes)
        rows.append(f'{{"{song.name}", {length:.1f}, {tiles}, {str(song.pedal).lower()}, {song.top}}},')
        print(f"{rows[-1]}  // {share:.1f}%")
    if not sys.argv[1:]:
        TABLE.write_text("// Written by tools/midi_to_song.py: {song file, length in seconds, tiles, pedal, "
                         "top speed in percent}\n" + "\n".join(rows) + "\n", encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
