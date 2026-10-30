# Before Aruani — ten minutes, tonight or in the car park

Two things shipped today that you have never seen on a phone: the **WHAT YOU RODE**
block in the debrief, and the **satellite backdrop** behind the map. Both are built
against tests and neither has been looked at on a screen.

Everything here needs one short recording and a few taps. Do it before you need it.

## Install

```bash
cd ~/Projects/trackday-buddy && ./gradlew :app:assembleDebug :app:lintDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk && adb shell dumpsys package com.trackdaybuddy.app | grep versionName
```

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
| 7 | **a satellite photograph appears behind your line** | never seen on a phone; needs signal the first time |
| 8 | your line sits **on the road you were actually on**, not beside it | the one failure that does not throw. See the note below — the projection itself is confirmed; what is not is how the phone scales the image into the view |
| 9 | the footer credits Mapbox / OpenStreetMap / Maxar | `attribution=false` is only lawful because this is drawn |
| 10 | turn flight mode on, kill the app, reopen the map | the cache. If the photo comes back offline, the paddock is covered |
| 11 | the line is still readable against the photo | it is dimmed for this reason; say if it is not enough |

**If row 8 fails, tell me before you ride.** A map that puts your line in the wrong
place is worse than no map, because it looks authoritative.

What has been checked, so you know what you are actually testing: the Web Mercator
projection was rendered over the real Mapbox image for `20261030-113701` on the
desktop, and the trajectory follows the road for the full 2.9 km with no visible
offset — fast down the main straight, slowing into the office car park. The phone
calls the same `WebMercator.toImagePixels`. **What that does not cover** is the
phone's own part: scaling the image into the view rectangle, the 28-pixel margin
matching on both sides, and `unproject` turning a touch back into ground position
(unit-tested, never tapped). Those are rows 8 and 12.

## 3 — Place a start/finish

Still outdoors, on a session where you went round something twice.

| | What to look for | Why it matters |
|---|---|---|
| 12 | tapping over the satellite image puts the line **where you tapped** | the projection's inverse — new today, tested only on the JVM |
| 13 | the verdict under it says WORKS, or says why not | placing a line that does not time the ride is the failure it exists to catch |
| 14 | after saving, the debrief shows laps **and each lap's own top speed and distance** | the per-lap absolutes, also new today |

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
- The 34 rows in [phase8-screens.md](phase8-screens.md) are still unwalked. They cover
  sunlight readability, tap targets and table wrapping — none of which any test here
  can answer.
- `20261030-102245` recorded **24 dropouts and 83 unusable fixes in 9½ minutes**, with
  12 m typical accuracy. The second commute that day managed 2 dropouts and 8 m. If
  tomorrow's sessions look like the first one, the breast pocket is blocking sky and
  that is worth knowing early — check the first session before the second one starts.
