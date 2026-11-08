# Three pieces of tooling for the 2026-11-09 road ride

Branch `claude/magical-cohen-774a6d`, three commits, nothing merged and nothing pushed
to `main`.

Gate: `:core:test :format:test :replay:test :app:testDebugUnitTest checkNoAndroidAll`
green, **all four modules named in the run**, 636 tests, 0 failures (`main` was 619; the
17 added are the new report tests). Counted from the JUnit XML, per module:
core 402, format 88, replay 90, app 56.

`:app` is included conditionally on the Android SDK being found, and in this worktree it
was **not** — `local.properties` is gitignored and so does not exist in a fresh
worktree. The first gate run here silently skipped `:app` exactly as the brief warned.
Writing `local.properties` with `sdk.dir=/home/parth/Android/Sdk` fixed it. Worth knowing
for any future worktree session.

---

## 1. A second installable instance of the app — built, installed and launched on the Note 10

A **`probe` build type** in [app/build.gradle.kts](app/build.gradle.kts), not a product
flavour, so every existing Gradle task name is unchanged and the gate's
`:app:testDebugUnitTest` still exists. `initWith(debug)`, `applicationIdSuffix ".probe"`,
`versionNameSuffix "-probe"`, debug signing config set explicitly.

The label comes from a manifest placeholder — `android:label="${appLabel}"` in
[app/src/main/AndroidManifest.xml](app/src/main/AndroidManifest.xml), with
`"@string/app_name"` in `defaultConfig` and `"tdb probe"` in the probe build type. No new
source set, no new resource file.

```
./gradlew :app:assembleProbe
```

**Verified on hardware** (Galaxy Note 10, SM-N970F, over adb):

| | normal | probe |
|---|---|---|
| package | `com.trackdaybuddy.app` | `com.trackdaybuddy.app.probe` |
| label | `trackday-buddy` | `tdb probe` |
| versionName | `0.1.0-phase0+d528bda-dirty.a13947d0` | same `-probe` |

Both installed at once, both with their own launcher entry
(`com.trackdaybuddy.app/.MainActivity` and
`com.trackdaybuddy.app.probe/com.trackdaybuddy.app.MainActivity`). The probe build was
launched and its process started with no `FATAL` or `AndroidRuntime` entry in logcat.

Not verified: a Pixel. None was connected.

It registers the same three things because it is the same code — `CaptureService` does
`requestLocationUpdates`, `registerGnssMeasurementsCallback` and
`registerGnssNavigationMessageCallback`, and the probe build changes none of it. **I did
not confirm by recording a session with it**, only that it installs and starts.

**One thing to do before riding.** A new package id means a new runtime permission grant:
the probe install currently has `ACCESS_FINE_LOCATION: granted=false`. Either grant it in
the app on first launch, or:

```bash
adb shell pm grant com.trackdaybuddy.app.probe android.permission.ACCESS_FINE_LOCATION && adb shell pm grant com.trackdaybuddy.app.probe android.permission.ACCESS_COARSE_LOCATION
```

---

## 2. `tdb ride` now names its method and prints both

The brief was right, and the cause was slightly different from "stale footnote in the
report". The sentence is appended **unconditionally in `core`**, at
`core/src/main/kotlin/com/trackdaybuddy/core/session/SessionDigest.kt:243`, to every
digest — not in `replay/`. `core/.../session/` was off limits, so:

- [RideReport.kt](replay/src/main/kotlin/com/trackdaybuddy/replay/RideReport.kt) prints a
  new `HOW FAR, BOTH WAYS` block: chord sum and Doppler integration, each with its
  uncertainty, the difference between them as a signed distance and a ratio, and which
  provider stream they came from.
- It **suppresses** the false core note by prefix and says in a KDoc that this is a
  workaround covering one report only.
- The headline `distance` row is now labelled `chord sum`. **Which number is canonical is
  unchanged** — the report states what the pipeline returns and says explicitly that this
  is not a claim that the chord sum is the better one.
- When the two disagree by more than both uncertainties together — which is the case on
  `road-bangalore-pocket-r3` — it says so, because a reader trusting the ± would
  otherwise conclude the methods agree.

On the fixture from the brief:

```
WHAT YOU RODE
  distance        7.270 km  ±0.315   chord sum
...
HOW FAR, BOTH WAYS
  chord sum       7.270 km  ±0.315   positions differenced, standstill gated
  Doppler         6.684 km  ±0.014   the receiver's own speed channel, integrated
  they differ by  +0.586 km   chord reads 108.8 % of Doppler
  measured from   gps/LocReq, 1439 usable fixes of 1444
  The gap is larger than both uncertainties together, so at least one of
  the two ± figures understates its error.
```

Both figures match `tdb providers` on the same log to the last printed digit, and a test
pins the chord sum against `SessionDigest.distanceM` exactly — so if the digest ever
changes method again, the test fails rather than the label going quietly stale.

`tdb debrief` prints the same block, because it now hands `RideReport` the whole
`Session` rather than a pre-computed digest.

### Still owed in `core` (I did not touch it)

Delete the note at `SessionDigest.kt:243`. Every other caller of `SessionDigest.of`
— **the phone's debrief included** — still prints the false sentence. `RideReportTest`
asserts that core still emits it, so that test will fail and tell you to drop the
workaround when the real fix lands.

---

## 3. `tdb versus` — two of our own logs side by side

A new command rather than a mode of `compare`:
[Versus.kt](replay/src/main/kotlin/com/trackdaybuddy/replay/Versus.kt), in `tdb help`.
`compare` is specifically our lap times against another system's lap list, and bolting a
second `.tdblog` onto it would have made one command answer two unrelated questions.

```bash
./tdb versus a.tdblog b.tdblog            # --provider gps|fused|gps-legacy, default gps
```

Prints for both logs, with B as a percentage change from A on every row: chord km and
Doppler km each with ±, chord/Doppler, top speed, mean moving speed, moving seconds, fix
count, usable count, rate Hz, dropouts, median satellites, median horizontal accuracy.
Plus each session's device and build from its manifest, each one's wall-clock window, and
the overlap between them.

**Alignment: whole-session totals only, deliberately.** `elapsedRealtimeNanos` counts
from each phone's own boot, so the two logs' timestamps are not on one axis. GNSS time is
the only honest axis and the per-fix record does not carry it — it is in the `GnssClock`
records, and pairing those to fixes is its own piece of work (`ExportRow.utcMillis` has
the same limitation and says so). So nothing is aligned, and the report says that in as
many words, including the consequence: a route ridden slightly differently by the two
phones is indistinguishable here from a receiver measuring it differently. The wall-clock
times are printed from each manifest so you can see the two sessions were the same ride;
they are used for nothing else.

**Provider:** one stream, named once, the same on both sides. Comparing one phone's `gps`
against the other's `FUSED_PROVIDER` would produce a difference that is purely an
artefact of the choice.

The report also says plainly that neither side is a reference.

### Trajectory overlay — done

```bash
./tdb map a.tdblog --overlay b.tdblog --out both.svg [--track t.tdbtrack] [--satellite]
```

The overlay is built in **the first session's ENU frame**, and both rides are framed
together by unioning their bounds, so neither is cropped and both are at one scale. A
second scene with its own frame would have placed the second ride relative to where *it*
started and drawn a divergence that was not there. A test overlays a session on itself and
asserts the two line sets are byte-identical, which is the only version of this check that
a near-miss cannot pass.

Colour means **which log**, not speed — two speed-coloured lines over each other cannot be
told apart, and the question an overlay answers is about identity. Cyan is the base log,
orange the overlay, each named in a legend, with `colour is which log, not speed` beside
them. A single-ride map is unchanged and still coloured by speed.

No Mapbox token was passed anywhere; `--satellite` reads `MAPBOX_TOKEN` or
`.mapbox-token` as before, and I did not test the satellite path.

Rendered from the two committed Aruani sessions as a check. Their trajectories sit about
60–70 m apart at the extremes while their centroids agree to ~10 m — i.e. the two
recordings have large excursions in different directions. That is data, not a projection
bug (the self-overlay test rules the projection out), and it is the kind of thing this
picture exists to show.

---

## Two pre-existing bugs I found, one worked around in `replay/` and one left alone

### `tdb map` threw on every real fixture, before this change

`MapScene.of` takes the session's top speed as `fixes.maxOfOrNull { it.speedMps }`. A
single non-finite speed makes that `NaN`, every `speedFraction` becomes `NaN`, and
`SpeedScale.rgb` calls `roundToInt()` on it:

```
java.lang.IllegalArgumentException: Cannot round NaN value.
    at com.trackdaybuddy.core.map.SpeedScale.rgb(MapScene.kt:249)
```

`track-aruani-s1-20261107` has 3 such fixes out of 2006 and `road-bangalore-pocket-r3`
has them too, so **`tdb map` could not open a single committed real session** — including
every session with the F5 speed collapse, which is exactly what a picture would have
shown. This is on `main`: the crashing line is identical there and I changed nothing in
`core`.

The real fix is in `:core` — either `MapScene` must keep a non-finite speed off the ramp
or `SpeedScale` must not round a `NaN` — and `core/` was off limits. So
[MapSvg.kt](replay/src/main/kotlin/com/trackdaybuddy/replay/MapSvg.kt) checks before it
draws and falls back to one flat grey, with `no speed reported for N of M fixes, so colour
means nothing` in the legend. **It invents no speed**: drawing an unreported speed as
"slowest" would be a measurement nobody made. Both affected sessions now render.

Not fixed, same cause, still visible: the legend of such a session reads `top 0 km/h`,
because `MapScene.topSpeedMps` is the same `NaN`.

### `tdb map`'s console distance was the Doppler integration, labelled as neither

Same class of defect as #2 above, in `MapSvg.pathLengthM`, whose KDoc still asserted that
summing positions "overstates the distance by about a third" — the white-noise claim
`PathLength` now records as wrong. Renamed to `dopplerPathLengthM`, the KDoc corrected,
the printed line now says which method it is, and it prints `no Doppler distance: N of M
fixes carry no speed` instead of the `NaN km` it printed before. The arithmetic is
unchanged: `MapSvg` reads raw `LogRecord.GnssFix` records and never builds a `Session`, so
it has no ENU positions and no standstill gate to apply. What was wrong was the label.

---

## What was wrong in the brief when I checked it

- **"`app/build.gradle.kts` was changed recently and may already carry variant
  structure."** It does not. It carries the `gitStamp`/`treeHash` version stamping and
  the Mapbox token, and `buildTypes` held only `release`.
- **"The footnote appears to have been left stale by the `PathLength` change."** Right
  about the cause, wrong about the location: it is generated in `core`'s `SessionDigest`,
  not held in the report, which is why the honest fix is still owed there.
- **"`main` is at 619 tests."** Confirmed — 636 after this work, and 636 − 619 = the 17
  tests added.

## What I did not do

- No session recorded with either build; the probe install is unproven beyond launching.
- No Pixel touched — none was connected.
- `--satellite` untested, with or without an overlay.
- No per-sample alignment in `tdb versus`, for the reason above.
- Nothing in `docs/`, `core/`, `format/` or `tests/fixtures/`.
