# MusiKeys

A piano game for Android: tap the falling tiles in 4 columns, in time with the music. You play the melody, the rest plays by itself.

I made it for myself and my friends. It's an original game: the look, the note patterns and how you unlock songs are our own, so nothing in it comes from Piano Tiles or another game.

Nine songs are unlocked from the start, and the app keeps your best result of each. Every 3 stars unlock 1 more song of your choice out of 215, with sea shanties among them; you can listen to each of them first. The locked songs stand in a row at the bottom of the song list. Open it to listen to a song and unlock it when you have enough stars. No internet permission, no ads, no payments.

Each song shows how hard it is, as 1 to 3 filled rectangles: Easy asks at most 20 taps in its busiest 10 seconds, Medium at most 30, Hard more. The magnifier left of the order button finds unlocked and locked songs by the start of words in the title or composer, ignoring capitals, accents and punctuation. Nothing you type is saved. The button at the top right of the song list sets the order: most or fewest stars first, A to Z or Z to A, and grouped by level.

The button with three bars in the song list opens your statistics: your best rounds, time played, most played and hardest songs, and your stars. For that the app keeps one line for each round in which you hit a tile: the date and time, the song and its speed, the round, the tiles hit and how many the song has, why it stopped and how long you played. It stays on your phone, in the backup and in a file you save yourself.

Best results, unlocked songs and those lines go into Google's backup, but only from a phone that can encrypt it. The settings are not in that backup. Setting up a new phone from the old one takes everything along.

Settings → **Your progress** saves your progress and settings to a text file, and puts such a file back through Android's own file screens. It needs no permission. The file holds your best results, unlocked songs, every round and the settings you chose. It can be at most 20,971,520 bytes; larger files are not saved or put back. It is plain text and not protected. Putting it back keeps the better result of each song, keeps the songs unlocked in either, and adds the rounds your phone does not have. It replaces only the settings in the file, and they apply at once. A file that is not from MusiKeys, is damaged or has a newer format changes nothing. Closing the file screen without a choice says nothing. The sound buffer size stays local to each phone.

## Install and update

Download `musikeys-{version}.apk` from the [releases page](https://github.com/RMWMStevens/MusiKeys/releases) and open it: Android asks to allow installs from the app you downloaded it with, then installs MusiKeys. To update, download the newer APK and open it too: it installs over the old version and keeps your best results, unlocked songs, statistics and settings. Over USB: `adb install -r musikeys-{version}.apk`.

The releases come from `.github/workflows/release.yml`, started by hand on `main` only (**Actions → Release → Run workflow**). Its `build` job tests and builds with a read-only token and no secrets, and uploads the unsigned APK. Its `release` job runs in the `release` environment, which holds the signing secrets and runs no build code, so a bad plugin can't reach the key. It signs the APK, checks the certificate against the repo variable `MUSIKEYS_CERT_SHA256`, and attaches `musikeys-{version}.apk`, `mapping.txt` (R8's name mapping) and `native-debug-symbols.zip` (the C++ symbols), both for readable crash reports, to a GitHub release. The version code is the workflow's run number, the version name `0.1.{version code}`.

## How a song goes

- The song starts when you tap the first tile, which waits on the red line. Until then no tap or wait can end it.
- Tap when a tile touches the red line, anywhere in its column. A tap counts from 200 ms before the tile is due to 120 ms after it.
- You tap the melody. Where two of its notes come closer than 0.15 seconds, one plays by itself. Where it rests for more than 3 seconds, you tap the left hand's chords.
- A tile with a chord plays all its notes with one tap.
- "Hold long notes" (on at first): a long note has a line along its tile: every note of 1 second or longer, and in a quicker song also one from 0.5 seconds that is at least 1.5 times as long as the song's quick notes. Keep your finger on it until it ends; the last 0.3 seconds are free. Letting go earlier ends the song. Off, one tap is enough.
- After a whole song, "Great job!" offers the same song again, faster: a press anywhere starts the next round, faster than the last by 15% of Normal speed, up to the song's top speed (1.1 to 2 times Normal, so no song flashes too fast; no setting plays it faster). The song list shows your best round of each song under its stars, with the song speed you played it at.
- "Speed-up" in the settings (off at first) makes the song get faster while you play, by 15% of Normal speed at its end.
- A missed tile or a wrong tap ends the song. So does the X, the back gesture, a phone call, another app's music or leaving the app. A message sound does not.
- Stars: from 25% of the tiles 1, from 65% 2, all tiles 3.
- The song speed in the settings (Slow, Normal or Fast) moves the tiles and the judging with the music. At the end of a song you can pick a speed for that song only; it keeps it, whatever the settings say later. At Fast the sound is a little quieter, so the limiter stays clean when many notes ring at once.
- The red line height in the settings (Lowest, Very low, Low, Medium or High) puts the line where your thumbs are comfortable. With a higher line you see each tile for a little less time before you tap it. Its screen shows the tiles falling without sound, so your own music plays on.
- Every song plays at about the same loudness: the app sets each song's level from its notes, so a song added later needs no volume step.
- The timing in the settings shifts the tiles and when a tap counts, kept separate for Bluetooth sound and other sound. Its own screen plays one note a second, to set it by ear.
- Bluetooth mode (on at first): while the sound goes to a Bluetooth device, the notes play by themselves after your first tap, and your other taps only judge.
- Less motion takes away the glow, the fading and every other animation.

## Build

Needs JDK 21, the Android SDK (platform 37), NDK `30.0.16248370`, CMake `4.1.2`, and for the tests a C++ compiler on the computer itself.

```
./gradlew build
```

This builds the debug and release app, runs lint, the Kotlin tests and the C++ tests, and fails if the app asks for any permission. On CI it also fails when the song files no longer match the converter. The app runs on Android 12 and newer, on 64-bit ARM.

## How it is made

- **Rules, clock, mixer** (`app/src/main/cpp/core/`): plain C++, also built and tested on a computer
- **Sound** (`app/src/main/cpp/audio.cpp`): one [Oboe](https://github.com/google/oboe) stream, open while the app is in front
- **Drawing** (`app/src/main/cpp/renderer.cpp`): OpenGL ES 3 on its own thread, asking the screen for 120 frames a second
- **Joins the two** (`app/src/main/cpp/app.cpp`): what Kotlin calls
- **Touch, menus, pictures** (`app/src/main/java/`): a single Activity; Kotlin draws the pictures before a song starts, C++ moves them

The sound callback takes no locks, allocates nothing and logs nothing. While a song plays without a fault, the drawing loop allocates and logs nothing either, but it reads the sound's clock at most every 250 ms (each frame while the phone gives no position), trying the lock without ever waiting for it.

Two faults of a phone are recovered from. A sound position that cannot be right (more than 1 s behind the sound handed over, or 0.1 s ahead of it) is not used: the tiles go on from the last right position, or from the app's own count when there was none. When the drawing is dropped (a frame cannot be shown, or it cannot be set up again), a running song stops and the app builds its drawing and pictures again. When no frame can be shown after that, it waits until the app comes to the front again.

`python tools/midi_to_song.py` makes the song files: from the MIDI files in `tools/midi/`, and from the tunes in `tools/tunes/`, which `tools/tunes.py` describes. With song ids as arguments it makes only those. A piece that needs no code of its own is a JSON file in `tools/pieces/`. The converter prints how much of each tune became tiles, and stops under 95% when the song gives no `reason`. A run without ids also writes `app/src/test/cpp/song_table.h`, which the C++ tests check the files against. A new song also needs a line in `Song.all` (`Song.kt`), its id in the Easy or Hard list there when it is not Medium (the Kotlin tests say which), a line in `THIRD-PARTY.md`, and its maker in the licences text.

The debug build can play a whole song by itself, for speed checks on a phone (`--es song` picks one by its file name):

```
adb shell am start -S -n dev.roelstevens.musikeys.debug/dev.roelstevens.musikeys.MainActivity --ez autoplay true --es song mountain_king
```

It writes one line with the sound numbers to the log when the song ends (`adb logcat -s MusiKeys`): among them the sound buffer's size and how often the sound dropped out, with where in the song the first 5 times were. The buffer starts at 4 bursts (a burst is what the phone takes at once); one that grew stays that size, up to 8, also after a restart. The line also gives how far the sound was behind in ms and how many positions were refused, with where in the song the first one was and its ms. A dropped drawing gives a line of its own with the error code.

The debug build makes the two faults on purpose: `--es fault position` (no sound position for 9 s, then one that counts from 0 again) or `--es fault drawing` (destroys the drawing context after 8 s, or after `--ei after {ms}`).

The debug build also sets best results, so a check need not earn stars: add `--es best "ode_to_joy=100,minuet_in_g=30"` (percentages; `ode_to_joy=100x5@125` also sets best round 5 at speed 125). `--es plays 20000` adds that many made-up rounds to the statistics.

Two more extras set what a check needs: `--es speed 125` (the song speed in the settings: 80 Slow, 100 Normal, 125 Fast; a song with its own speed keeps that) and `--ez bluetooth true` (pretend the sound goes to Bluetooth). `--es bursts 6` sets the buffer size the app remembers (4 to 8).

## Licence

Copyright © 2026 Roel Stevens. All rights reserved: see [LICENSE](LICENSE). The work of others in the app has its own licences: see [THIRD-PARTY.md](THIRD-PARTY.md). Decisions are recorded in [docs/decisions/](docs/decisions/README.md).
