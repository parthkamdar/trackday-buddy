# Before Aruani — ten minutes, at home

Row 0 is the one that cannot be done later. Everything else can be done in the car
park; the imagery cannot, because downloading it needs signal and Aruani has none.

## Install

```bash
cd ~/Projects/trackday-buddy && ./gradlew :app:assembleDebug :app:lintDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk && adb shell dumpsys package com.trackdaybuddy.app | grep versionName
```

## 0 — Download the track maps. **On wi-fi, before you leave.**

Actions tab → **Download track maps**.

| | What to look for | Why it matters |
|---|---|---|
| 0 | it reports `✓ 1 on this phone: Aruani` | this is the only chance. Framed on the track rather than on the session, so one download covers every session of the day ([ADR 0012](../decisions/0012-a-backdrop-is-framed-on-the-track-not-on-the-screen.md)) |

**The Android fetch has never once completed on this phone.** The cache directory was
created and stayed empty; the map reported `Unable to resolve host "api.mapbox.com"`
because the device had no network all evening. If this button fails, tell me what it
says — the failure text is written to be useful.

## 1 — Record two minutes outdoors, moving

Walk or ride. It does not matter where. Stop the recording and open **Check last
session**.

| | What to look for | Why it matters |
|---|---|---|
| 1 | **THIS SESSION RECORDED** is green, with a duration and a fix count | if this is red, nothing below is worth reading |
| 2 | **WHAT YOU RODE** appears, with a distance and a top speed | this is the whole point of today's work |
| 3 | distance is roughly right for what you did | the first real check of the Doppler integration outside a simulator |
| 4 | top speed is plausible — not 3× what you did | a single bad fix becoming the headline is the failure mode |
| 5 | no figure reads `—` that obviously should not | a dash means suppressed; the footnotes say why |
| 6 | no cell contains a literal `%` | `.format` binding has bitten three times |

## 2 — Open the map

| | What to look for | Why it matters |
|---|---|---|
| 7 | **a satellite photograph appears behind your line** | never seen on a phone. Needs row 0 to have run, or signal |
| 8 | your line sits **on the road you were actually on**, not beside it | the one failure that does not throw. See the note below — the projection itself is confirmed; what is not is how the phone scales the image into the view |
| 9 | the footer credits Mapbox / OpenStreetMap / Maxar | `attribution=false` is only lawful because this is drawn |
| 10 | turn flight mode on, kill the app, reopen the map | **the paddock test.** If the photo comes back offline, Aruani is covered. If it does not, row 0 did not work |
| 11 | the line is still readable against the photo | it is dimmed for this reason; say if it is not enough |

**If row 8 fails, tell me before you ride.** A map that puts your line in the wrong
place is worse than no map, because it looks authoritative.

What has been checked, so you know what you are actually testing: the framing and the
projection were rendered over the real Mapbox image on the desktop, with the same two
functions the phone calls (`BackdropFrame.of`, `MercatorView.cover`), and the line
follows the roads for the full 1.8 km. **What that does not cover** is the phone's own
part: fitting the image into the view rectangle, and `unproject` turning a touch back
into a ground position (unit-tested, never tapped). Those are rows 8 and 12.

## 3 — Place a start/finish

Still outdoors, on a session where you went round something twice.

| | What to look for | Why it matters |
|---|---|---|
| 12 | tapping over the satellite image puts the line **where you tapped** | the projection's inverse — new today, tested only on the JVM |
| 13 | the verdict under it says WORKS, or says why not | placing a line that does not time the ride is the failure it exists to catch |
| 14 | after saving, the debrief's **Lap data** tab shows the table with Δ to best | new today |
| 15 | tapping a lap opens that lap alone on a map, with its own figures | new today. Checked against a synthetic Aruani session, never against a real one |

## At the track

The capture protocol from [ADR 0008](../decisions/0008-build-and-validation-are-separate-tracks.md)
still stands, and today changes nothing about it:

- two minutes stationary first, for the noise floor
- N clean laps
- one lap with the phone somewhere deliberately wrong
- one deliberately slow lap
- **RaceChrono running throughout**, and export its session to CSV afterwards —
  [10 §10](../11-engineering.md)'s comparison gate has no fixture yet because no
  RaceChrono *session* export exists

One extra, because of today: **note your bike's own trip meter at the start and end
of each session.** It is the only independent check on the distance figure that exists,
it costs nothing, and it is what turns `DISTANCE_RIDDEN` from an observation into a
validated metric.

## What today did not fix

- Every corner metric is still suppressed. `MetricValidation.VALIDATED` is empty and
  tomorrow is what starts draining it ([ADR 0008](../decisions/0008-build-and-validation-are-separate-tracks.md)).
- The lap table and the lap page have been checked on the Note 10 only against a
  **synthetic** 6-lap Aruani session. The times matched `tdb laps` exactly, but
  synthetic data never surprises anyone.
- The 34 rows in [phase8-screens.md](phase8-screens.md) are still unwalked. They cover
  sunlight readability, tap targets and table wrapping — none of which any test here
  can answer.
- `20261030-102245` recorded **24 dropouts and 83 unusable fixes in 9½ minutes**, with
  12 m typical accuracy. The second commute that day managed 2 dropouts and 8 m. If
  tomorrow's sessions look like the first one, the breast pocket is blocking sky and
  that is worth knowing early — check the first session before the second one starts.
