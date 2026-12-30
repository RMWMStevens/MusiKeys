"""Reads the tune files in tools/tunes/: our own piano versions of tunes that are free of rights.

A tune file has header lines, then `---`, then the tune in bars:

    title: Twinkle, Twinkle, Little Star
    by: Traditional
    print: https://...            the printed score the tune was checked against
    speed: 100                    quarter notes a minute
    meter: 4/4
    play: broken, oompah+12       one entry per time through: the left hand's style, and semitones up or down
    pedal: off                    off when left out
    top: 150                      top speed in percent, 200 when left out: lower for a song that flashes
    reason: Too fast ...          only where under 95% of the tune are tiles
    ---
    [C] c4 c4 g4 g4 | [F] a4 a4 [C] g4:2 |

A note is a letter, `#` or `b`, and the octave (c4 is middle C), then `:` and its length in quarter notes when
that is not 1. `r` is a rest, `c4+e4` two notes at once. `[C]`, `[G7]`, `[Am]`, `[F#m7]`, `[Bb]`, `[C/E]` set
the chord of the left hand from that point on. Bars end with `|`. Every bar holds what the meter says, except
the first and the last (a pickup and what is left of it). A tune whose bars differ in length is written as one
long bar, with the whole length as its meter (`59/4`): the bar check is then off.

A piece whose accompaniment matters writes it out: after another `---` comes a voice of every note that is not
tapped, in bars as above and of the same length. Voices that overlap (a held bass under moving notes) each get
their own `---` part. The style `written` plays them and takes no semitones. A voice note
with the place and pitch of a tune note does not sound twice: the tune note takes the longer of the two lengths,
which holds it past the next note of the tune. A length may be a fraction (`1/3` for a triplet eighth).

Every note of the tune is a tile where the notes are far enough apart, see midi_to_song.py. The header
`reason:` says why fewer than 95% of them are. Some tunes write 0.76 and 0.24 (or 1.51 and 0.49) for 0.75 and
0.25: that is how they sound, keep those lengths.

The left hand's styles: `block` (the chord held), `oompah` (low note, chord, second bass note, chord on the
quarter notes), `waltz` (low note, chord, chord), `lilt` (for 6/8: low note, chord, on each half of the bar),
`broken` (eighth notes over the chord), `written` (the voices), `none`. The semitones of `play` move the tune only, not
the chords.
"""
import re
from fractions import Fraction
from pathlib import Path

LETTERS = {"c": 0, "d": 2, "e": 4, "f": 5, "g": 7, "a": 9, "b": 11}
QUALITIES = {"": (0, 4, 7), "m": (0, 3, 7), "7": (0, 4, 7, 10), "m7": (0, 3, 7, 10), "maj7": (0, 4, 7, 11),
             "dim": (0, 3, 6), "dim7": (0, 3, 6, 9), "aug": (0, 4, 8), "sus4": (0, 5, 7), "6": (0, 4, 7, 9)}
STYLES = ("block", "oompah", "waltz", "lilt", "broken", "written", "none")
HEADERS = {"title", "by", "print", "speed", "meter", "play", "pedal", "top", "reason"}
NOTE = re.compile(r"([a-g])([#b]?)(\d)$")
CHORD = re.compile(r"([A-G])([#b]?)([^/]*)(?:/([A-G][#b]?))?$")


def semitone(letter, sign):
    return LETTERS[letter.lower()] + {"#": 1, "b": -1, "": 0}[sign]


def pitch(text):
    match = NOTE.match(text)
    if not match:
        raise ValueError(f"'{text}' is no note")
    letter, sign, octave = match.groups()
    return 12 * (int(octave) + 1) + semitone(letter, sign)


def chord(text):
    """Returns the semitones above C of the low note, and of the notes of the chord."""
    match = CHORD.match(text)
    if not match or match.group(3) not in QUALITIES:
        raise ValueError(f"'{text}' is no chord")
    letter, sign, quality, low = match.groups()
    root = semitone(letter, sign)
    tones = [(root + step) % 12 for step in QUALITIES[quality]]
    return (semitone(low[0], low[1:]) % 12 if low else root % 12), tones


def read_body(body, bar_length):
    """Returns the notes as (place, length, pitch), the chords as (place, chord), the bar starts, the length of
    the pickup and the end."""
    notes, chords, starts, place = [], [], [], 0.0
    bars = [bar.split() for bar in body.split("|")]
    bars = [bar for bar in bars if bar]
    for number, bar in enumerate(bars):
        starts.append(place)
        begin = place
        for token in bar:
            if token.startswith("["):
                chords.append((place, chord(token.strip("[]"))))
                continue
            names, _, length = token.partition(":")
            length = float(Fraction(length)) if length else 1.0
            if names != "r":
                notes += [(place, length, pitch(name)) for name in names.split("+")]
            place += length
        total = place - begin
        inside = 0 < number < len(bars) - 1
        if (inside and abs(total - bar_length) > 1e-3) or total > bar_length + 1e-3:
            raise ValueError(f"Bar {number + 1} holds {total:g} quarter notes, the meter says {bar_length:g}")
    pickup = starts[1] if len(starts) > 1 and starts[1] < bar_length - 1e-3 else 0.0
    return notes, chords, starts, pickup, place


def left_hand(style, chords, starts, pickup, end, bar_length):
    """Returns the left hand's notes under the chords, in the style."""
    if style == "none" or not chords:
        return []

    def at(place):
        current = None
        for start, value in chords:
            if start <= place + 1e-3:
                current = value
        return current

    def low(value):  # C2 to B2
        return 36 + value[0]

    def close(value):  # C3 to B3
        return sorted(48 + tone for tone in value[1])

    notes = []
    bars = [start for start in starts if start >= pickup - 1e-3]
    for bar in bars:
        stop = min(bar + bar_length, end)
        if style == "block":
            changes = sorted({bar, *(start for start, _ in chords if bar < start < stop - 1e-3)})
            for start, after in zip(changes, changes[1:] + [stop]):
                value = at(start)
                if value:
                    notes += [(start, after - start, note) for note in [low(value), *close(value)]]
            continue
        step = {"oompah": 1.0, "waltz": 1.0, "lilt": 0.5, "broken": 0.5}[style]
        count = 0
        while bar + count * step < stop - 1e-3:
            place = bar + count * step
            value = at(place)
            length = min(step, stop - place)
            if value:
                if style == "oompah":
                    if count % 2 == 0:
                        root, fifth = value[1][0], value[1][2]
                        if count % 4 == 0:
                            bass = low(value)
                        elif value[0] != root:  # another low note: then the chord's root
                            bass = 36 + root
                        else:
                            bass = low(value) + (fifth - root) % 12
                        notes.append((place, length, bass))
                    else:
                        notes += [(place, length, note) for note in close(value)]
                elif style == "waltz":
                    if count % 3 == 0:
                        notes.append((place, length, low(value)))
                    else:
                        notes += [(place, length, note) for note in close(value)]
                elif style == "lilt":
                    if count % 3 == 0:
                        notes.append((place, length, low(value)))
                    elif count % 3 == 2:
                        notes += [(place, length, note) for note in close(value)]
                else:  # broken: low, top, middle, top
                    tones = close(value)
                    notes.append((place, length, [tones[0], tones[-1], tones[1], tones[-1]][count % 4]))
            count += 1
    return notes


def read_tune(path):
    """Returns the header of a tune file, and its right and left hand in quarter notes. `header["beats"]` holds
    the places of the tune that are on a beat."""
    head, _, body = Path(path).read_text(encoding="utf-8").partition("\n---\n")
    header = {}
    for line in head.splitlines():
        name, colon, value = line.partition(": ")
        if not colon or name not in HEADERS:
            raise ValueError(f"{path}: '{line}' is no header line")
        header[name] = value
    if header.get("pedal", "off") not in ("on", "off"):
        raise ValueError(f"{path}: pedal is on or off, not '{header['pedal']}'")
    upper, lower = header["meter"].split("/")
    bar_length = int(upper) * 4 / int(lower)
    body, *voices = body.split("\n---\n")
    own = []
    try:
        notes, chords, starts, pickup, end = read_body(body, bar_length)
        for number, voice in enumerate(voices, start=1):
            voice_notes, *_, voice_end = read_body(voice, bar_length)
            if abs(voice_end - end) > 1e-3:
                raise ValueError(f"Voice {number} ends at {voice_end:g}, the tune at {end:g}")
            own += voice_notes
    except ValueError as error:
        raise ValueError(f"{path}: {error}") from None
    for i, (place, length, note) in enumerate(notes):
        same = [other for other in own if abs(other[0] - place) < 1e-3 and other[2] == note]
        if same:
            notes[i] = (place, max(length, *(other[1] for other in same)), note)
            own = [other for other in own if other not in same]
    # The next time through starts on a whole bar
    whole = bar_length * -(-(end - 1e-3) // bar_length)
    right, left, base = [], [], 0.0
    beat = 1.5 if lower == "8" and int(upper) % 3 == 0 else 1.0
    header["beats"] = set()
    for entry in header["play"].split(","):
        style, shift = re.match(r"\s*([a-z]+)\s*([+-]\d+)?\s*$", entry).groups()
        if style not in STYLES:
            raise ValueError(f"{path}: '{style}' is no left-hand style")
        if (style == "written") != bool(voices):
            raise ValueError(f"{path}: voices and the style 'written' go together")
        if style == "written" and shift:
            raise ValueError(f"{path}: 'written' takes no semitones: the voices would not move with the tune")
        right += [(base + place, length, note + int(shift or 0)) for place, length, note in notes]
        header["beats"] |= {round(base + place, 3) for place, _, _ in notes
                            if abs((place - pickup) / beat - round((place - pickup) / beat)) < 1e-3}
        under = own if style == "written" else left_hand(style, chords, starts, pickup, end, bar_length)
        left += [(base + place, length, note) for place, length, note in under]
        base += whole
    header["end"] = base
    return header, sorted(right), sorted(left)
