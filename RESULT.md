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

---

# Addendum, 2026-11-08: `tdb map` drew every provider stream as one line

Asked for by the integrating session after it ran the gate on this branch. One commit on
the same branch. Gate re-run with `local.properties` present: green, all four modules
named, **640 tests, 0 failures** (core 402 / format 88 / replay 94 / app 56 — the 4 new
ones are in `MapOverlayTest`).

## The report was right. I measured it myself before changing anything

`MapSvg` reads raw `LogRecord.GnssFix` records and had no mention of `provider` anywhere.
On a v3+ log that is one record per epoch **per registered provider**. Counted directly
off the committed fixtures:

| fixture | raw records | epochs | per provider |
|---|---|---|---|
| `track-aruani-s1-20261107` | 2006 | 682 | gps 662, gps/legacy 662, FUSED 682 |
| `road-bangalore-pocket-r3-20261106` | 2907 | 1589 | gps 1444, FUSED 1463 |
| `road-bangalore-pocket-r1-20261106` | 1482 | 792 | gps 695, FUSED 787 |
| `track-aruani-s1-20261101` | 1012 | 1012 | gps 1012 (single-provider) |
| `road-bangalore-pocket-20261028` | 305 | 305 | gps 305 (single-provider) |

So `tdb map` said 2006 where `tdb versus` said 662 for the same session, and the drawn
line was an interleave of up to three streams.

**One correction to the reported magnitudes.** Measuring the within-epoch spread as a
distance in metres rather than by coordinate equality:

| fixture | multi-record epochs | >0.10 m | >0.50 m | >1 m | >5 m | max |
|---|---|---|---|---|---|---|
| `track-aruani-s1-20261107` | 662 | 122 | 60 | 21 | 0 | **2.1 m** |
| `road-bangalore-pocket-r3-20261106` | 1318 | 229 | 227 | 222 | 129 | **34.3 m** |
| `road-bangalore-pocket-r1-20261106` | 690 | 61 | 59 | 55 | 36 | **59.1 m** |

The "123 epochs" count was almost exactly right (122 above 0.10 m), but "roughly 1–2 m"
holds only for the Aruani log — only 21 of those epochs exceed 1 m there. **On the road
logs it is much worse than reported:** 129 epochs on r3 spread by over 5 m and one by
34 m; r1 reaches 59 m. Those are the logs most like what two phones produce on a road,
which is tomorrow.

## What changed, in `replay/` only

[MapSvg.kt](replay/src/main/kotlin/com/trackdaybuddy/replay/MapSvg.kt):

1. `--provider gps|fused|gps-legacy`, **defaulting to `gps`** — the same spelling, the
   same parser (`ProviderLabel`) and the same default as `tdb versus` and `tdb ride`. An
   unknown name exits 2 rather than being ignored.
2. The console line prints the count **after** filtering with the provider named, and the
   raw total beside it, so it reconciles with `tdb versus`:
   `662 gps/LocReq fixes of 2006, …`. It also says when other streams went undrawn.
3. The provider is in the **SVG legend** too — `1444 gps/LocReq fixes at 1 Hz · top 74
   km/h` — because the picture is the artefact looked at a week later, and a trajectory
   that does not name its receiver cannot be reconciled with any number.
4. `--overlay` filters both sides to the same provider, for the reason `versus` gives.
5. A log with no fix for the chosen provider exits 1 and names what it does hold:
   `no FUSED_PROVIDER fixes in road-bangalore-pocket-20261028.tdblog` / `it holds:
   gps/LocReq 305` / `pick one with --provider gps|fused|gps-legacy`. Every log before
   format v3 carries no provider byte and reads back as `gps`, so this path is ordinary.

Four tests in [MapOverlayTest.kt](replay/src/test/kotlin/com/trackdaybuddy/replay/MapOverlayTest.kt).
The important one pins map's drawn count, read back out of the SVG legend, to the count
`Versus.Side.of` reports for the same provider, **for all three providers** on
`track-aruani-s1-20261107` — pinned across the two commands rather than to a literal, so
the thing asserted is that they agree rather than that a fixture has a particular size.
It skips when git-lfs has not been pulled, like `AruaniDopplerClosureTest`; verified it
really runs here (662 / 682 / 662 of 2006).

## The NaN-speed question — answered, not fixed

**It does not fall to a third. On the road logs it falls to zero, because every
non-finite speed is a `FUSED_PROVIDER` record.**

| fixture | gps | gps/legacy | FUSED | total |
|---|---|---|---|---|
| `road-bangalore-pocket-r3-20261106` | **0** | — | **49** | 49 |
| `road-bangalore-pocket-r1-20261106` | **0** | — | **32** | 32 |
| `track-aruani-s1-20261107` | **1** | 1 | 1 | 3 |

So the `49 of 2907` on r3 is entirely one stream, and it is not the stream we consume.

What that already changes, today, with no further work: `tdb map` on
`road-bangalore-pocket-r3` now draws a **proper speed-coloured trajectory** — 310
distinct stroke colours, no grey fallback, Doppler distance 6.75 km instead of `NaN km`.
Filtering fixed the symptom the grey fallback existed for, on every road log.

On the Aruani v3 log it does not: the `gps` stream carries 1 non-finite speed out of 662,
and one bad fix still turns the whole map grey. That is the `:core` bug unchanged —
`MapScene.topSpeedMps` is `fixes.maxOfOrNull { it.speedMps }` and one `NaN` poisons it —
and it is a stronger argument for fixing it in core than before, because the fallback is
now triggered by a single fix rather than by a stream that should never have been there.

**I did not change the grey-fallback legend wording.** It already states the count it is
reacting to (`no speed reported for N of M fixes`), which after filtering is the honest
and much more informative number — 1 of 662, rather than 49 of 2907 across three
interleaved streams. If core stops poisoning the ramp on one bad fix, the fallback stops
firing on that log at all and the wording question goes away.

## One more instance of the same blind spot — reporting, not fixing

`tdb fixes` (`replay/.../Fixes.kt`) dumps a CSV of every `LogRecord.GnssFix` with no
provider column and no filtering, so on a v3 log its CSV is the same three-stream
interleave with nothing in it to separate them. Same defect class, same file tree, not in
what I was asked for — flagging rather than widening the change.

Also note: `tdb map`'s Doppler figure (6.75 km on r3) still differs from `tdb ride`'s
(6.684 km) by ~1 %. That is expected and documented in the function's KDoc — `MapSvg`
never builds a `Session`, so it has no standstill gate and no ingest rejection. Not a
disagreement about method; a disagreement about population.
