# Work of others in the app

Every song, sound, font and library in MusiKeys, with its maker, licence and source. The licence texts ship in the app, in `app/src/main/assets/licences/`.

## Song

| Files | What | Maker | Licence | Source |
|---|---|---|---|---|
| `songs/fur_elise.txt` | Für Elise (WoO 59), made from the MIDI file in `tools/midi/` by `tools/midi_to_song.py` | Ludwig van Beethoven; typeset for the Mutopia Project | Public domain | [Mutopia piece 931](https://www.mutopiaproject.org/cgibin/piece-info.cgi?id=931) |

## Piano sound

[Upright Piano KW](https://freepats.zenvoid.org/Piano/acoustic-grand-piano.html) (small set) by the FreePats project, licence CC0 1.0 (`licences/CC0-UprightPianoKW.txt`). The files are unchanged.

`piano/A3vH.flac` `piano/A4vH.flac` `piano/A5vH.flac` `piano/A6vH.flac` `piano/A7vH.flac` `piano/B1vH.flac` `piano/B2vH.flac` `piano/B7vH.flac` `piano/C1vH.flac` `piano/C4vH.flac` `piano/C5vH.flac` `piano/C6vH.flac` `piano/C7vH.flac` `piano/D#2vH.flac` `piano/D#3vH.flac` `piano/D#4vH.flac` `piano/D#5vH.flac` `piano/D#6vH.flac` `piano/D#7vH.flac` `piano/F#1vH.flac` `piano/F#2vH.flac` `piano/F#3vH.flac` `piano/F#4vH.flac` `piano/F#5vH.flac` `piano/F#6vH.flac` `piano/F#7vH.flac`

## Fonts

| Files | What | Maker | Licence | Source |
|---|---|---|---|---|
| `fonts/Marcellus-Regular.ttf` | Marcellus, unchanged | Brian J. Bonislawsky (Astigmatic) | SIL Open Font License 1.1 (`licences/OFL-Marcellus.txt`) | [Google Fonts](https://fonts.google.com/specimen/Marcellus) |
| `fonts/AlegreyaSans-Regular.ttf` `fonts/AlegreyaSans-Bold.ttf` | Alegreya Sans, unchanged | The Alegreya Sans Project Authors | SIL Open Font License 1.1 (`licences/OFL-AlegreyaSans.txt`) | [huertatipografica/Alegreya-Sans](https://github.com/huertatipografica/Alegreya-Sans) |

The licence texts themselves: `licences/CC0-UprightPianoKW.txt` `licences/OFL-Marcellus.txt` `licences/OFL-AlegreyaSans.txt` `licences/Apache-2.0.txt`

## Libraries

| What | Maker | Licence | Source |
|---|---|---|---|
| Oboe 1.11.2 | Google | Apache 2.0 (`licences/Apache-2.0.txt`) | [google/oboe](https://github.com/google/oboe) |
| Frame Pacing (Swappy) 2.3.0-beta01 | Google, The Android Open Source Project | Apache 2.0 | [Android Game Development Kit](https://developer.android.com/games/sdk/frame-pacing) |
| Kotlin standard library 2.2.10, with JetBrains annotations 13.0 | JetBrains | Apache 2.0 | [JetBrains/kotlin](https://github.com/JetBrains/kotlin) |
| libc++ (the C++ standard library of the NDK) | The LLVM Project | Apache 2.0 with LLVM exception | [llvm.org](https://libcxx.llvm.org/) |
| dr_flac 0.13.5, in `app/src/main/cpp/third_party/` | David Reid | Public domain or MIT No Attribution, as the end of the file says | [mackron/dr_libs](https://github.com/mackron/dr_libs) |

## Only for building and testing

The Gradle wrapper (Apache 2.0) is in the repo. JUnit 4 (Eclipse Public License 1.0) is fetched for the tests. Neither is in the app.
