# MusiKeys

A piano game for Android: tap the falling tiles in 4 columns, in time with the music. You play the melody, the left hand plays by itself. MusiKeys is the working name.

The first version holds one song, Für Elise, and keeps your best result. No internet permission, no ads, no payments.

## How a song goes

- Tap when a tile touches the red line, anywhere in its column. A tap counts when a tile there is due within 120 ms.
- A missed tile or a wrong tap ends the song. So does the X, the back gesture, a phone call or leaving the app.
- Stars: from 25% of the tiles 1, from 65% 2, all tiles 3.

## Build

Needs JDK 21, the Android SDK (platform 37), NDK `30.0.16248370`, CMake `4.1.2`, and for the tests a C++ compiler on the computer itself.

```
./gradlew build
```

This builds the debug and release app, runs lint, the Kotlin tests and the C++ tests, and fails if the app asks for internet access. The app runs on Android 12 and newer, on 64-bit ARM.

## How it is made

| Part | Where | What it does |
|---|---|---|
| Rules, clock, mixer | `app/src/main/cpp/core/` | Plain C++, also built and tested on a computer |
| Sound | `app/src/main/cpp/audio.cpp` | One [Oboe](https://github.com/google/oboe) stream, open while the app is in front |
| Drawing | `app/src/main/cpp/renderer.cpp` | OpenGL ES 3 on its own thread, at 120 frames a second |
| Joins the two | `app/src/main/cpp/app.cpp` | What Kotlin calls |
| Touch, menus, pictures | `app/src/main/java/` | A single Activity; Kotlin draws each picture once, C++ moves them |

The sound callback takes no locks, allocates nothing and logs nothing. The same holds for the drawing loop while a song plays.

The song file is made from a MIDI file by `python tools/midi_to_song.py`.

The debug build can play a whole song by itself, for speed checks on a phone:

```
adb shell am start -S -n dev.roelstevens.musikeys.debug/dev.roelstevens.musikeys.MainActivity --ez autoplay true
```

It writes one line with the sound numbers to the log when the song ends (`adb logcat -s MusiKeys`).

## Licence

Copyright © 2026 Roel Stevens. All rights reserved: see [LICENSE](LICENSE). The work of others in the app has its own licences: see [THIRD-PARTY.md](THIRD-PARTY.md). Decisions are recorded in [docs/decisions/](docs/decisions/README.md).
