# Review — the mount question, and the backdrop's sharpness

For you, on the Note 10. Two changes from
[17 §7](../17-first-trackday-rca.md#7-the-roadmap-out): **A5**, which replaces the
pre-filled mount text field with a choice that has to be made every session, and
**D1**, which caps the satellite backdrop at zoom 17.

A5 is the one that needs you. It adds friction to the one screen you use with gloves
nearby, in a paddock, between sessions — and friction added for a good reason is still
friction. The tests prove the gate cannot be bypassed and that nothing is carried over.
**Nothing in them says it is bearable**, and if it is not, it will get worked around,
which puts us back where we started with worse ergonomics.

I do not tick these. I have not seen the screen.

About ten minutes, plus one recording.

## Install

```bash
cd ~/Projects/trackday-buddy && ./gradlew :app:assembleDebug :app:lintDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk && adb shell dumpsys package com.trackdaybuddy.app | grep versionName
```

## What I most expect to be wrong

- **Row 2.** Five stacked radio rows push the Record button further down step 3 than it
  was. On the Note 10 it may now be below the fold, so recording means scrolling first.
  That would be a real regression at the moment you are about to ride.
- **Row 9.** Being asked again between back-to-back sessions is the entire point of A5,
  and it is also exactly the moment you will find it most irritating. Say so if it is.
- **Row 5.** The row height is forced to 56 dp for gloves, which I guessed. I have not
  held it.

## 1 — The mount question

Open the app, **Actions** tab, scroll to step 3.

| # | Do this | It should |
|---|---|---|
| 1 | Look at step 3 on a fresh launch | **Nothing is selected.** Four placements plus *Something else…*, all unchecked. No text in any box. If anything is pre-selected, A5 has failed outright. |
| 2 | Look at where `Start capture` is | Reachable without scrolling, or say that it is not. The button is **greyed out**, with a yellow line above it saying to say where the phone is. |
| 3 | Tap `Start capture` while greyed out | Nothing happens. It does not start a session and then complain. |
| 4 | Tap `Breast pocket` | The hint disappears and `Start capture` becomes live. |
| 5 | **Put a glove on and try the other three rows** | Each row is hittable without aiming. This is the row the design rests on — tell me if it is fiddly. |
| 6 | Tap `Something else…` | A text box appears under the list. `Start capture` goes **back to greyed out** and the hint changes to say to type it. The two hints are different sentences. |
| 7 | Type a space, then delete it | Still greyed out. Whitespace is not an answer. |
| 8 | Type `jacket inside pocket` | Live again. |

## 2 — It must not remember

This is the finding. All three Aruani sessions claim *"In pants pocket"* because a text
field held the last answer and nobody retyped it, and which pocket it really was is now
unknowable.

| # | Do this | It should |
|---|---|---|
| 9 | Pick a placement, record ~30 s, `Stop capture` | On stop, **the list clears itself** and `Start capture` greys out again. You are asked afresh for the next session. |
| 10 | Without reopening the app, pick a different placement and record again | Works, and records the second answer — not the first. |
| 11 | Force-stop the app (`adb shell am force-stop com.trackdaybuddy.app`), reopen it | Nothing selected, nothing typed. |
| 12 | Start a capture, rotate the phone | The choice is **locked** (greyed rows) because it is already in the log — but `■ Stop capture` is still live and still stops it. A running capture with no way to stop it is the 2026-10-29 bug; it must not come back. |
| 13 | Pull the last two sessions and read their mount notes (command below) | **Two different notes**, each the one you picked for that session. The note lives in the manifest inside the `.tdblog`, so this is the only thing that proves the answer actually reached the log. A session printing no `mount` line at all means it did not. |
| 14 | **Say whether this is annoying** | One extra tap per session, on a screen you touch twice a session. If it is worse than that in practice, say so — the fix is a better control, not going back to remembering the answer. |

Row 13, on the laptop with the phone plugged in:

```bash
cd ~/Projects/trackday-buddy && rm -rf /tmp/tdb-mount-check && mkdir -p /tmp/tdb-mount-check && adb shell 'ls -t /sdcard/Android/data/com.trackdaybuddy.app/files/sessions/*.tdblog | head -2' | tr -d '\r' | while read f; do adb pull "$f" /tmp/tdb-mount-check/; done; for f in /tmp/tdb-mount-check/*.tdblog; do echo "== $(basename "$f")"; ./tdb inspect "$f" | grep -i mount; done
```

## 3 — The backdrop

F7: the frame round Aruani fits zoom 19, so that is what was requested, and Mapbox
returned an **upsampled blur** rather than an error. The cap is 17, where the circuit is
sharp. The ceiling is the imagery's, not a preference.

**The cached file on the phone is the old one.** `satellite-v9_12.87680_77.74268_z19_865x739.jpg`,
fetched 2026-10-30, is a zoom-19 request. The cache key contains the zoom, so the
capped request is a different filename and will **download afresh** — which needs
signal. Nothing has been deleted; the z19 file is simply orphaned now.

| # | Do this | It should |
|---|---|---|
| 15 | On wi-fi: **Actions → Download track maps** | Reports Aruani again. It is fetching a new file, not reusing the old one. |
| 16 | `adb shell ls /sdcard/Android/data/com.trackdaybuddy.app/files/backdrops/` | A new `..._z17_...jpg` beside the old `..._z19_...jpg`. Leave both; the old one costs 138 kB. |
| 17 | Open the map on an Aruani session | The photograph is **sharp** — kerbs and track edges crisp, not soft. Compare against your memory of 2026-10-30 if you saw it then. |
| 18 | Look at how much of the circuit is framed | The whole circuit, with a margin. The cap must not have cropped anything — if an edge is cut off, that is a bug, not a trade-off. |
| 19 | Your own line against the photo | Still sits on the track. The image is 4× fewer pixels now, so if the overlay scaling were wrong this is where it shows. |
| 20 | Flight mode, force-stop, reopen the map | The new image comes back offline, footer reading *(cached on this phone)*. The paddock test, again, because the cached file changed. |

## Afterwards

Write the row number against anything that failed and what it did instead. For row 14,
a sentence is enough.

If a row is wrong because I described it wrong rather than because the app is wrong,
that is worth more than the row passing.
