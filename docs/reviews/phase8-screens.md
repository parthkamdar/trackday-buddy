# Review — phase 8's three screens

For you, on the Note 10. Three screens landed without ever being seen on a phone:
the **debrief**, the **map**, and **placing a start/finish** on it. 412 tests say the
arithmetic is right. Not one of them says a thumb can hit the buttons, or that any of
it is readable in sunlight, which is where it gets used.

I do not tick these. I cannot see the screen, and a verdict on something I have not
observed is a guess wearing the clothes of a verification.

About twenty minutes, plus a ride if you want rows 26–31.

## Before you start

```bash
./gradlew :app:assembleDebug :app:lintDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk && adb shell dumpsys package com.trackdaybuddy.app | grep versionName
```

You need **one session on the phone with laps in it**. The two road fixtures have none
— they are point-to-point rides, not loops. If the phone has no lapped session, rows
1–19 still work but will say "no laps", which is the correct answer and not a useful
test. Record two minutes of circuits round a block first, or push a session across:

```bash
adb push tests/fixtures/sessions/road-bangalore-thighbag-20261028.tdblog /sdcard/Android/data/com.trackdaybuddy.app/files/sessions/
```

**Do this part outdoors.** Everything from row 20 is about a line placed on real
positions, and an indoor session has none worth placing on.

## What I most expect to be wrong

Worth knowing before you start, so you look at them properly rather than past them.

- **Row 7.** The corner table is one `TextView` per line in a vertical stack, with no
  column alignment. On a 1080-wide screen with nine corners I think it wraps and turns
  into mush.
- **Row 12.** Nothing on the map is scaled to screen density. The fix dots are 2.6 px
  and the gate lines 5 px — hard numbers, not `dp`. On the Note 10 at ~400 dpi they may
  be close to invisible.
- **Row 22.** The tap target is a bare pixel. There is no finger-size tolerance and no
  zoom, so on a 1 km track one pixel is about a metre and your thumb covers thirty.

## The debrief

| # | Do this | It should |
|---|---|---|
| 1 | Sessions tab | Every row now has **two** buttons: `Debrief` and `Map`. Both are reachable with a thumb without stretching. |
| 2 | Tap `Debrief` on a lapped session | A new screen opens at once saying it is reading. It does not freeze, and it does not sit blank. |
| 3 | Wait for it | The screen fills. Note roughly how long — if it is over ~10 s on a 20-minute session, say so. |
| 4 | Read the top | Track name, then session filename under it. The track is the one you actually rode at. |
| 5 | **THREE THINGS** | Right now this should say *nothing to show* and then explain that findings were made and none may be shown. **An empty section with no sentence is a bug** — that is the whole point of it. |
| 6 | **SESSION** | Laps clean, best, theoretical, on the table, consistency. Consistency reads as a sentence about not being validated, not as a blank or a zero. |
| 7 | **CORNERS** | One row per corner: direction, radius, lap count. Under each, min / exit / brake as `—`. **Does this read as a table, or has it wrapped into mush?** This is the row I expect to fail. |
| 8 | **WHAT THIS CANNOT TELL YOU YET** | Present, and the sentences are in plain English. No `NOT_VALIDATED`, no underscores, no enum names anywhere. |
| 9 | Scroll to the bottom and back | Smooth. Nothing cut off at either end. |
| 10 | Take it outside into the sun | Can you read the three-things text at arm's length? That is the one piece that matters in a paddock. |
| 11 | Rotate the phone | It survives. Whatever it does, it does not crash. |
| 12 | Press back, open a different session | The second debrief is that session's, not the first one's left over. |

## The map

| # | Do this | It should |
|---|---|---|
| 13 | Tap `Map` on the same session | Opens, says it is reading, then draws. |
| 14 | Look at the track | A pale band at track width with a dashed centreline, not a hairline. **Can you see the dots along your own line?** This is the row I expect to fail. |
| 15 | Look at your own line | Coloured blue through yellow. Yellow is where you were quickest *this session*, not an absolute scale. |
| 16 | Find the start/finish | A red line across the track. Any other gate is amber. |
| 17 | Look for a dashed gate | If one is dashed, its label says `(no bearing)`. Aruani's import has one. |
| 18 | Bottom-left | A scale bar with a round number of metres, and `N ↑` at the right. |
| 19 | Under the map | The caption line, then notes: the sampling caveat, the assumed 7 m width, and any attribution. All legible, none cut off. |
| 20 | Compare the shape against what you know of the venue | Does the circuit look like the circuit? North up, corners the right way round, nothing stretched. |

## Placing a start/finish

This is the part that writes a file. It is also the one place the app can produce
something actively wrong, so it gets the most rows.

| # | Do this | It should |
|---|---|---|
| 21 | Tap `Place start/finish` | The button becomes `Cancel`. The note under the map tells you to touch where the line goes. |
| 22 | Tap a spot on a **straight** part of your line | A bright green line appears across it, with an arrow showing the direction of travel. **Did it land where your finger went?** This is the row I expect to fail. |
| 23 | Check the arrow | It points the way you were actually riding. If it points backwards, stop and tell me — everything downstream depends on it. |
| 24 | Read the headline | A lap count and a lap distance, e.g. `7 laps, 809 m each`. **That number is the answer**: if the laps are right, the line is right. |
| 25 | Read the detail under it | The facing in degrees, the width in metres, and a line saying the width came from this session's own GPS accuracy. |
| 26 | Now tap a spot **in a corner** | It warns you that the spot is in a corner and a gate on a straight does not miss. |
| 27 | Tap somewhere well off your line — the infield, or a building | It warns that the point is N metres from anywhere you rode, and says it moved the line onto your path. |
| 28 | Tap somewhere you were stopped (the start of the session, before you set off) | It refuses, and says you were not moving there. It does **not** place a line. |
| 29 | Go back to a good spot and tap `Save line` | The caption says it saved, and names the file. The green line disappears. |
| 30 | Press back, tap `Debrief` on the same session | The lap times are now measured from **your** line. If the session had no laps before, it has them now. |
| 31 | Press back, `Map` again | Your saved line is drawn in red as the start/finish, in the place you put it. |
| 32 | Place a line a second time and save | It **replaces** the first one. You do not end up with two tracks of the same name. |
| 33 | `Place start/finish`, then `Cancel` without tapping the map | Everything goes back to how it was. `Save line` is greyed out. |
| 34 | Tap the map while **not** in placing mode | Nothing happens. No line, no panel. |

## Afterwards

Pull anything you made and tell me what it looks like:

```bash
adb pull /sdcard/Android/data/com.trackdaybuddy.app/files/tracks/ ./pulled-tracks/
```

Write the row number against anything that failed and what it did instead. "Row 7 wraps
after the second corner" is enough — I do not need a diagnosis, just what you saw.

If a row is wrong because *I* described it wrong rather than because the app is wrong,
that is worth more than the row passing. It means I built something other than what I
thought I was building.
