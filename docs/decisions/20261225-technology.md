# Technology

Source: the first playable game, and fixes from playing. Only Roel's decisions are here.

## 1. Measure first, or build at once?

**Decision:** build the first playable version on the fastest technology at once (Roel, 2026-12-25).

**Alternatives**
- **Build at once (chosen):** no throwaway work; the numbers come from the game itself.
- A bare test app first: numbers before any game code, but Roel has to help measure.

**Why:** speed and smoothness come first, and Roel does not want to measure anything. **Undo:** easy.

## 2. Which language makes the sound?

**Decision:** C++ with Google's sound library Oboe (Roel, 2026-12-25).

**Alternatives**
- **C++ with Oboe (chosen):** Google's advice for the lowest delay; a second language in the app.
- Kotlin only: one language, but no source shows it is as fast.

**Why:** Google's advice goes before an all-Kotlin app when it has a valid reason. **Undo:** a rewrite of the sound part.

## 3. How to fix the crackle in In the Hall of the Mountain King?

**Decision:** fix the likely cause, a sound buffer that grows only after dropouts, without measuring first (Roel, 2026-12-27).

**Alternatives**
- **Fix it at once (chosen):** the app now keeps the size the buffer grew to.
- Measure first on the phone over USB.
- Leave it out.

**Why:** not said. **Undo:** easy.

## 4. What to build for tiles that stand still while the music plays, with the cause on that phone not proven?

**Decision:** repair both weak spots: the app recovers by itself from a wrong sound position and from a dropped drawing, and the log names which it was (Roel, 2026-12-27).

**Alternatives**
- **Repair both (chosen):** also covers the one that was not the cause.
- Only better logging first: smaller, but the bug stays until it happens again.

**Why:** not said. **Undo:** easy.

## 5. What to do about the crackle in Bridal Chorus, with the cause on that phone not proven?

**Decision:** fix both weak spots now: a larger sound buffer from the start, and a smooth volume dip on loud chords instead of bending them (Roel, 2026-12-28). Taps sound a few ms later.

**Alternatives**
- **Fix both now (chosen):** if it still crackles, the cause is something else.
- Measure on the phone first: surer, but the fix waits.
- Only the chords: a crackle from dropouts stays.

**Why:** not said. **Undo:** easy.
