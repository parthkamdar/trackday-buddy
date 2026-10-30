# Status

Updated: 2026-10-30 · Machine: ubuntu · Branch: main

## Now

**The roadmap was restructured on 2026-10-30
([ADR 0008](decisions/0008-build-and-validation-are-separate-tracks.md)).** Building and
validating are now two tracks that move independently. The old build order put a
trackday — a half-day that comes round once a week — on the critical path of work that
never needed one: the UI was phase 8 of 9 and needs no real data, and eight of the nine
accuracy gates need no circuit. **Every phase now carries a state and a blocker in
[11 §7](11-engineering.md)**; that table is the roadmap, and the running order is under
*Next* below. Metrics ship `Suppressed` until a fixture validates them, so a trackday
turns a metric on by adding a fixture and a gate rather than by starting the work.

**A session was lost on 2026-10-29 and the capture chain is fixed for it
([ADR 0007](decisions/0007-a-capture-that-stops-must-say-so.md)).** A drive to the
office recorded nothing: the service held a wake lock and a "Recording" notification
for sixty-eight minutes over a thirty-two byte file. The writer's frame limit was 8 KiB
while the reader's was 1 MiB, the Note 10's manifest is 8191 bytes, and the mount note
the rider typed that day was 26 characters longer than the one before it. The writer
thread threw on the session's first record and died; nothing noticed, and nothing could
stop it. All three faults are fixed: one frame limit shared by writer and reader, a
dead writer ends the capture and raises a failure notification, and there is always a
reachable Stop control — in the notification and as an enabled button in the app.
Verified on the Note 10 with the exact mount note that broke it: 34 s, 37,639 records,
integrity clean, both stop paths end the service. The real device profile is now a
committed fixture (`format/src/test/resources/note10-device-profile.json`) so the size
is under CI.

**Scope settled on 2026-10-28 ([ADR 0004](decisions/0004-no-live-ui-body-carried-phone.md)):
no live UI, and the phone is never mounted** — it rides in the inside breast pocket of the
racing suit, because mounts are not allowed at most Indian trackdays. The app records;
the rider looks afterwards. The IMU therefore measures the rider's torso, never the
motorcycle, which kills lean angle and everything else needing bike attitude. What we can
and cannot measure is now settled in [13](13-metrics-feasibility.md), measured rather than
assumed. In exchange, processing offline means we can run the session backwards as well as
forwards, which no live app can do. [10](10-product-spec.md), [11](11-engineering.md) and
[00](00-principles.md) are revised to match: Group B is now corner speed and its
left/right asymmetry, Group C loses peak deceleration, Group D is a stretch goal, the
lap board and live mode are gone, and Phase 2 builds TDCP and the smoother where it
used to build an ESKF.

**A map view is a v1 requirement** ([10 §2.6](10-product-spec.md)), added 2026-10-29.
Riders need to see the track, see their own trajectory on it, and place the start/finish
and sector markers by hand — we refuse to infer a start/finish, so it has to be a human
action, and until now there was nowhere to perform it. `tdb map` is the first version.

**Track outlines come from OpenStreetMap, and that assumption has now been checked.**
Aruani Grid is in OSM as `highway=raceway, sport=karting`: an 812 m closed loop, 65
nodes, 9 m median spacing — a usable outline for a venue never ridden, free, keyless,
and ODbL so it can be bundled. The hardest case, an Indian kart track nobody would
expect to be mapped, already is. The rider's own averaged laps remain the better and
primary source once they exist (P6).

**Map: satellite backdrop over an OSM data layer**
([ADR 0006](decisions/0006-satellite-backdrop-with-an-offline-data-layer.md), which
partly supersedes 0005). Geometry, timing, sectors and every metric stay on OSM plus the
rider's own laps, and **no value a rider is shown may be computed from or blocked by a
tile**. On top of that, a Google Maps satellite backdrop: $0 and unlimited for the
mobile SDK, and the only way to get a rider's line onto *visible asphalt*, which is what
they actually want from a map. The map degrades to a **track-width ribbon** drawn from
geometry when a tile is unavailable, which is also all the desktop harness ever draws.
The dependency is `:app` only; `:core` and `:format` keep their zero-Android rule.
The remaining cost is a billing account and a restricted API key — one-time setup, and
the only part of the original objection that survived. **Bundling** imagery stays off
the table regardless (Esri, Bing and Mapbox all restrict offline copies, and open
imagery is ~10 m per pixel, one pixel wider than a kart track), but a live tile layer is
a different question and that one is now answered. A rider may also point a track at
their own georeferenced image; we neither supply nor share one.

**Phase 1 is built and tested, except against a real track.** Ingest, timestamp
ordering, the ENU session frame, GNSS fix classification and lap detection against a
hand-placed line all exist in `:core`, with `tdb laps` driving them. On a synthetic
six-lap session it times five laps at 54.998–55.001 s, sigma **2 ms**. What it has not
seen is a real circuit, because neither road fixture contains a lap — that is fixture #2
at Aruani, and it is the only thing between here and the Phase 1 gate.

**Phase 0 is complete. Every path in the capture chain has now run on the bike.**

Two road sessions on 2026-10-28 evening, Note 10, hotspot on throughout:

| | 21:55 | 22:20 |
|---|---|---|
| duration | 5.2 min | **21.7 min** |
| records | 357,696 | **1,505,086** |
| integrity | clean, no losses | clean, no losses |
| accel / gyro | 500.0 Hz, 0.0% jitter | 500.0 Hz, 0.0% jitter |
| GNSS fixes | 305 at 1.00 Hz | 1,294 at 1.00 Hz |
| raw measurements | 13,667 | 59,985 |
| distance / max speed | 1.8 km, 46 km/h | 1.9 km, 57 km/h |
| thermal | status 0 throughout | status 0 throughout |

**The GNSS write path works** — that was the last unproven part of Phase 0, and it is
closed. Dual-band L1+L5, ADR valid, 17–36 satellites used, no dropped records in
1.86 million.

Phase 1 can start. What is still unknown is the *track* case, not the capture case: four
hours, direct sun, a rigid mount and 100+ km/h. See **What the ride data showed** below
for the two findings that change design, and **Open questions** for the one piece of
metadata this dataset is missing.

**Three phone screens are waiting on your eyes:
[docs/reviews/phase8-screens.md](reviews/phase8-screens.md)**, 34 rows, about twenty
minutes on the Note 10. The debrief, the map and the placing flow have never been seen
on a phone — 412 tests say the arithmetic is right and not one says a thumb can hit
the buttons. Three rows are flagged in the file as the ones most likely to fail: the
corner table wrapping, the map's hard-coded pixel sizes on a 400 dpi screen, and the
tap target having no finger-size tolerance.

**Phase 8: §2.6 is done, and the phone can now make a track.** The debrief (Layers
1–3), the map, and **placing a start/finish by touching the map** all run on the Note
10. Touch a spot, and the line is faced along the direction of travel, sized from the
session's own GPS accuracy, and immediately used to time the ride it came from — the
lap count is the answer to "is this line right", and it appears before the rider is
asked to keep it. What remains of phase 8 is sector markers, the progress view, and
the CSV/VBO export out with the executor as packet 0003.

## Done

- Scope and plan — [00](00-principles.md), [10](10-product-spec.md),
  [11](11-engineering.md), [12](12-working-agreement.md)
- Background research — [03](03-accuracy-playbook.md); 01, 02, 04 and 05 moved to Notion
- ADRs [0001](decisions/0001-kotlin-core-over-python-analyser.md),
  [0002](decisions/0002-raw-log-format.md),
  [0003](decisions/0003-live-lap-board.md) *(superseded)*,
  [0004](decisions/0004-no-live-ui-body-carried-phone.md),
  [0005](decisions/0005-osm-geometry-over-google-maps.md) *(partly superseded)*,
  [0006](decisions/0006-satellite-backdrop-with-an-offline-data-layer.md),
  [0007](decisions/0007-a-capture-that-stops-must-say-so.md),
  [0008](decisions/0008-build-and-validation-are-separate-tracks.md)
- Repo skeleton: Gradle 9.8.2 wrapper (sha256-pinned), version catalog, four modules
- `:format` — tdblog container, writer, reader, device profile, session manifest
- `:core` — WGS84/ENU geodesy, `Metric` (Known | Suppressed), session summariser
- `:replay` — `tdb inspect` and `tdb synth`
- `:format` — `.tdbtrack` model and a RaceChrono `.rcz` importer. Coordinates in an
  `.rcz` are **decimal minutes × 100,000** (Racelogic's VBOX serial convention, which
  fits given how much RaceChrono interoperates with VBO); bearings are millidegrees,
  widths millimetres, and a bearing of 0 means unset. Two other readings also yield
  valid coordinates and one lands 50 km away, so a test pins the encoding.
- `:replay` — `tdb fixes` and `tdb imu` dump GNSS and inertial channels as CSV, raw and
  unfiltered, so a number that looks wrong in `inspect` can be chased to its source.
  `tdb inspect` now reports a thermal-status histogram and warns when a session was
  recorded while throttling.
- **Phase 1: ingest and lap detection.** `:core` gains `SessionIngest` (stages 1–2),
  `FixClassifier`, and `LapDetector`; `:replay` gains `tdb laps`. Three decisions in the
  detector come straight from the RaceChrono failure above: a one-way gate rejects
  wrong-way crossings; **distance, not time, debounces**, because a rider stopped on the
  line covers no ground; and a crossing only counts if the bike was *measurably* moving,
  which is speed against the receiver's own reported accuracy rather than a guessed
  threshold. Crossing times are solved inside the 1 Hz interval under a linear speed
  ramp — and the solve is discarded when the speeds disagree with the ground covered,
  which is what a GNSS glitch looks like.
  **Two real bugs surfaced while testing.** `TrackMap.lineGeometry` projected timing
  lines at sea level while the session frame sat at 900 m; the vertical lever arm shifted
  the gate sideways by 1.4e-10 m, which is nothing until a fix lands exactly on the line
  and falls the wrong side of it — a lost lap, silently. And the speed-based
  interpolation placed a crossing 0.75 s early when the position jumped, because it
  trusted a speed profile that did not match the distance covered.
  **On real data:** the 21.7-minute road fixture ingests with 1282 of 1294 fixes usable,
  12 rejected past 32 m, two dropouts found, and **the frame anchored at fix 18** — the
  first eighteen were too poor to build a session on, exactly the cold-start rubbish the
  origin rule exists for. No laps, correctly: the rider was 15 km from the Aruani line.
- **`tdb map --satellite`** puts a Mapbox satellite image behind it, verified end to
  end on 2026-10-29: the 21.7-minute road session renders at zoom 17 with the trajectory
  landing on the actual streets ridden, which is the check that the Web Mercator overlay
  is correct. Mapbox is the provider (a card-free account works); Google Maps SDK is the
  fallback. The token comes from `MAPBOX_TOKEN` or a gitignored `.mapbox-token`, never
  from an argument, and the SVG embeds image bytes rather than the request URL so a map
  can be shared without leaking it. With no token the map still draws from geometry.
  **Worth noting what the backdrop reveals:** GNSS error becomes visible. Where the
  trajectory leaves the road you are looking at the 8–24 m position bucket from the
  findings above, rather than reading about it.
- **`tdb map`** draws a session as SVG: trajectory coloured by speed, every fix shown as
  a dot so the 1 Hz sampling is visible, and a track file's timing lines laid over it.
  The geometry is in `:core` (`core/map/TrackMap.kt`) so the phone's map view and the
  harness's SVG will agree — a map that disagrees with the timing is worse than no map,
  because it looks authoritative. Tested: a gate runs across the direction of travel and
  not along it, both axes draw at one scale, north is up, and a missing bearing is
  reported rather than invented.
- `:replay` — `tdb import-track`; `./tdb` wrapper that finds a JDK and rebuilds the
  CLI on demand, so neither a clean build nor an unconfigured shell breaks the
  documented commands
- `:app` — capability probe, capture service, throwaway capture activity; **builds**,
  debug APK 3.6 MB, lint clean
- **Fixtures.** Both road sessions and the device profile are committed under
  `tests/fixtures/sessions/` via LFS, with a test that pins the summariser against the
  21.7-minute one — record counts, channel rates, fix and epoch counts, dual-frequency,
  ADR, and the thermal histogram. Until now every test ran on synthetic records, which
  can only ever prove the plumbing, because we wrote them.
  **`git-lfs` was not installed on this machine**, while `.gitattributes` has promised
  LFS storage for `tests/fixtures/**/*.tdblog` since Phase 0 — so the first fixture
  commit would have gone into git history as a 34 MB blob, silently and permanently.
  Installed to `~/.local/bin` without sudo, the same way as the JDK; see
  [dev-setup.md](dev-setup.md). The fixture tests now skip with an explanatory message
  when they find a pointer instead of a session, rather than failing as a decoder bug.
- **Executor delegation is set up.** `AGENTS.md` is the standing contract for the
  executor (Antigravity), `.handoff/` holds packet briefs, and
  `scripts/guard-packet.sh` fails any `packet/*` branch that touches a test, a track
  file, the principles or the ADRs. **The guard was verified by breaking it on purpose**
  — edited a test, edited a track file, and went outside an allowlist, all three
  rejected; a legitimate in-allowlist change passed; a non-packet branch is skipped. A
  guard that has never fired may be broken rather than satisfied. It runs in CI on every
  push, which needs `fetch-depth: 0` because it diffs against the base branch.
- **`tdb make-track` — a timing line on any loop you have ridden**, which is what makes
  road testing possible at all. The two track-creation paths both assume a circuit, so
  until now the only way to exercise lap detection was a half-day trip to Aruani. Now:
  ride a block of streets, point at one spot on it, get a track file. The rider says
  *where* — an inferred start/finish gives plausible lap times measured from the wrong
  place, and that rule does not bend for a test loop. What is derived is what a rider
  cannot judge: the line's bearing from the path actually ridden rather than the
  receiver's heading (10 deg median error), and the gate width from the session's own
  reported accuracy. It then **times the ride it was just placed from**, and on a bad
  result says which failure it is — a lap at double length is a missed crossing, a lap at
  half is a gate catching the loop twice — then **sweeps widths over that same session**
  and names one that works, because a formula guessed 54 m where 65 m was needed.
  See [14-road-testing.md](14-road-testing.md).
- **The synthetic circle's heading was 90 deg wrong** and had been since it was written.
  It wrote the angle round the circle where the field means the tangent to it. Nothing
  noticed because nothing read the field until a gate had to be pointed along the
  direction of travel. Fixed, and the test now checks it against the analytic tangent.
- **Every build now says which commit it came from.** `versionName` carries
  `git describe`, the app prints it under the title, and `CaptureService` already
  stamped `versionName` into every session manifest — so a log recorded months from now
  names the source that wrote it. Before this, two installs were indistinguishable on
  the device and "is the new build actually on the phone?" had no answer, which is a bad
  property for a project whose next step is always "install it and go ride".
- **[15-android-build-and-install.md](15-android-build-and-install.md)** — building,
  installing, pulling sessions, reading the phone's crash log, and adb over Wi-Fi,
  written for someone who has not done Android before. Every command in it was run
  against the Note 10.
- CI: JVM job (no SDK) + Android job with lint; Android-free check; degraded-session
  smoke test
- 102 tests + lint, green from a cold build with caches disabled

- **Phase 3: the `(s,n)` track frame and automatic sectors.** `:core` gains
  `TrackFrame` (stage 8 — project a position onto the centreline and get distance
  along the lap and offset to the side), `AutoSectors` (corners and straights from
  curvature alone), `TrackTrace` (every fix of every lap in track coordinates) and
  `SectorTiming`. `:replay` gains `tdb track`, which reports a track file's corners,
  straights and sectors without needing a session — the question after every
  `import-osm` and every `make-track`.
  **Three decisions worth knowing.** The curvature threshold is `2π / lapLength`, the
  curvature of a circle with this lap's circumference, so a kart track and a circuit
  need no separate tuning; a test runs the same shape at 200 m and 1200 m a side and
  fails if the corner count changes. Sector boundaries go in the **middle of the
  longest straights**, because a boundary inside a corner makes the sector time depend
  on the line the rider took. And sector times take their first and last edge from
  `LapDetector`'s solved crossings rather than from the nearest fix — at 1 Hz that was
  costing a full second a lap, twenty times the whole lap-time accuracy target.
  **On the real Aruani file:** 809 m round, 9 corners, tightest 10 m radius, no
  straight over 110 m. It reports 2 sectors rather than 3 and says why — the track has
  only two straights long enough to put a boundary on.

- **Phase 4: corner phases and the metric table.** `:core` gains `CornerPhases` (the
  brake point, the apex and the exit inside a corner the track already bounded),
  `CornerMetrics` (the corner × lap table plus per-corner scatter and left/right
  asymmetry) and `MetricValidation`. `:replay` gains `tdb corners`.
  **The corner's extent comes from the track and what happens inside it from the lap.**
  Keeping those apart is the point: a speed-thresholded corner would move when the
  rider improved, and no two laps would be comparable. Nothing compares speeds against
  a figure in km/h either — "did the speed really change" is asked against the
  receiver's own reported accuracy, so the same code behaves on a better phone and
  under a worse sky. A flat-out lap correctly finds no braking, including with 0.8 m/s
  of injected noise.
  **`MetricValidation` is [ADR 0008](decisions/0008-build-and-validation-are-separate-tracks.md)
  as a type.** `VALIDATED` is empty, so all fourteen metrics come back
  `Suppressed("not checked against a reference at a track yet")`, and a test fails the
  day one of them reaches a rider without a fixture behind it. The raw measurements
  stay available to the harness, which is what lets the maths be developed now and
  turned on later by adding a fixture and a gate.
  **On a synthetic Aruani session:** 9 corners, 7 clean laps, brake-point scatter from
  ±5 to ±23 m. Several corners report braking *after* turn-in — correct for this data,
  because `tdb synth --track` sets speed from curvature and has no braking model, so
  its rider brakes in the corner. The report says "43 m AFTER turn-in" rather than a
  negative "before", because for a beginner that is a finding rather than an error.
  **A synthetic rider that brakes before the corner would make the next fixture
  better**; worth adding to `tdb synth` before the next road ride.

- **Phase 5: the debrief.** `:core` gains `DebriefBuilder` — stage 12, turning a
  session into three sentences — and `:replay` gains `tdb debrief`. Layer 1 is at most
  three findings ranked by time cost; Layer 2 is the session card (best lap,
  theoretical best, the gap, clean laps, consistency, every lap with its reason).
  **The ranking rule is the design.** Findings that can be priced in seconds outrank
  findings that cannot, and nothing invents a conversion to climb the list — brake-point
  scatter in metres does not become seconds without assuming how the rider would
  otherwise have ridden. Four kinds of finding: time lost at a corner against the
  rider's own best pass, left/right asymmetry, brake-point scatter, and lap-time
  scatter (priced as the time riding every lap like the best one gives back).
  **Every finding is currently withheld**, and the report says so rather than printing
  an empty page — a debrief showing nothing would otherwise be indistinguishable from
  a session with nothing wrong in it. On the synthetic Aruani session: 11 findings
  made, 11 withheld, all waiting on a fixture.
  **A bug the real run caught that the tests had not.** A concatenated format string
  formats only its last literal, so `%.2f` reached the page verbatim. It has a test now.
  An earlier version of this entry also blamed `Lap.index` for laps printing from 2;
  that was wrong. `LapDetector` ends with `mapIndexed { i, lap -> lap.copy(index = i + 1) }`,
  so `Lap.index` has always been the 1-based position a rider counts. Numbering the
  debrief by list position is the same thing by another route.

- **Phase 8, Layers 1–3: the debrief on the phone.** `DebriefActivity`, opened from a
  Debrief button on each session row. The three things, the session card, every lap
  with its reason, and the corner table — the first screen in this app a rider reads
  rather than operates. What it shows is decided in `app/ui/DebriefScreen.kt`, which
  has no Android types and has 16 JVM tests; the activity turns that into views and
  does nothing else. The pipeline runs on a background thread, because a 20-minute
  session is 1.5 million records and an ANR in the paddock is the worst place for one.
  **One wiring, three callers.** `core/debrief/DebriefPipeline.kt` holds the stage
  order — laps, frame, segmentation, trace, corner table, sectors, findings — and
  `tdb debrief`, `tdb corners` and the phone all call it. They used to assemble it
  separately, which is exactly how a phone and a harness come to disagree about the
  same session.
  **`TrackMatch` moved into `:core`** for the same reason: the proximity arithmetic
  that picks which track a session was ridden at existed twice, once in `MainActivity`
  and once at the command line, and neither copy was tested.
  **A suppressed metric renders as a dash, not as its sentence.** Every corner metric
  is currently suppressed for the same reason; printing that reason thirty-six times
  down a page buries the two things that *are* known. The footnote carries it once.
  **An empty debrief distinguishes three cases** that would otherwise render alike:
  nothing was measured, everything measured was withheld, and everything measured was
  fine. A rider who rode six identical laps is told so.

- **`tdb synth --track X out.tdblog` wrote a session log over `X`.** Every command in
  the CLI found its input with `args.firstOrNull { !it.startsWith("--") }`, which takes
  the *value of the first option* whenever an option comes first — so the track file
  became the output path, and the first thing `synth` does to an output path is
  truncate it. It destroyed `tracks/aruani-grid.tdbtrack`; `git checkout` brought it
  back. Two fixes: `replay/Args.kt`, a parser that is told which options take a value
  (there is no way to infer it — `--satellite out.svg` and `--track out.svg` are the
  same two tokens), now used by `synth`, `corners`, `debrief`, `track`, `fixes` and
  `imu`; and `refuseToClobber`, which stops `synth` writing over any existing file that
  is not a `.tdblog`. 15 tests, the first of which is that exact command line.

- **Phase 8, the map view.** `MapActivity` and a `MapView` that draws a `MapScene`:
  the track at its width, the ride coloured by speed with every fix as a dot, and the
  timing gates. No tiles, no network. ADR 0006 permits a satellite backdrop later and
  requires that no value a rider is shown depends on one, so the width ribbon is the
  whole map and it works in a paddock with no signal.
  **`core/map/MapScene.kt` is the point of it.** Three renderers now draw the same
  scene — the phone, `tdb map`, and `tdb map --satellite` — and none of them decides
  anything. Projection, the assumed 7 m track width, the speed normalisation and the
  caveats are settled once in `:core`. Doc 10 §2.6 already said a map that disagrees
  with the timing is worse than no map because it looks authoritative; two renderers
  each working it out separately is how that happens.
  **Three honesty rules are now structural rather than remembered.** Speed colour is
  relative to the session's own top speed, so a slow session cannot render as a
  failure. Every fix is a dot, because at 1 Hz and 100 km/h the 28 m between two of
  them is interpolation. And the caveats ride on the scene — the width is an
  assumption, a gate with no bearing is drawn dashed and labelled — so a renderer
  cannot forget to show them. 18 tests.
  **The bounds include the timing lines.** Aruani's RaceChrono import carried a second
  trap 24.7 m off the track, in the infield. Finding that is one of the reasons the map
  exists, and a scene framed only on the ride would crop it out.

- **Phase 8: placing a start/finish by hand, on the phone.** The writing half of
  §2.6. Touch the map, and `core/track/StartFinishPlacement.kt` snaps the point onto
  the ridden path, faces the gate along the direction of travel, sizes it from the
  session's own median reported accuracy, then **times the ride it was just placed
  from** and reports the lap count before the rider is asked to keep it. Saved tracks
  go to the device, and `TrackStore` reads bundled and rider-made tracks through one
  door with the rider's own winning on an id clash — they placed it on their own ride
  at their own circuit, which is the thing our bundled guess is being corrected by.
  **152 lines moved out of `tdb make-track` into `:core`**, so a line placed at the
  desk and a line placed on the phone are the same line.
  **A hole in the shipped self-check closed on the way.** `make-track` only swept for
  a better gate width when the lap distances already disagreed — but a gate that
  misses every *second* crossing produces laps of exactly double length, consistently,
  and passes every spread check while half the session is gone. The only way to know
  is to try other widths, which costs milliseconds, so `verify` now always does and
  has a `MISSES_LAPS` verdict for it. Found by a test that expected a 2 m gate to
  fail and was told it worked.
  **A clean simulator cannot find that class of bug**, which is worth remembering:
  with no position noise every fix lands exactly on the path and a 1 m gate times a
  session perfectly. The test had to inject 8 m of noise before the failure existed.

- **Session export (packet 0003).** `tdb export <session> --format csv|vbo [--track
  <t>] [-o <out>]`. CSV is ours — SI units, the unit in every column name, `Locale.ROOT`,
  and an **empty cell** where a value does not exist, because a zero in `s_m` reads as
  the start/finish line. VBO is Racelogic's, which is what Circuit Tools, Track Attack
  and most overlay tools import, and is the cheapest way for a rider's data to leave
  this app.
  **The trap was the coordinate convention.** VBO stores minutes and counts longitude
  **positive west**, so every longitude in an Indian session comes out negative. An
  exporter writing signed decimal degrees produces a file every tool loads without
  complaint and draws mirrored, sixty times too small, in the wrong hemisphere. Six
  tests on that one sign, and the implementation got it right.
  **Only usable fixes are exported**, with the rejected count in the file's own notes:
  ingest already decided a 96 m fix is not a position, and the receiving tool has no
  way to know. UTC comes from the manifest's two-clock link; GPS time from `GnssClock`
  would be better and is deliberately not in this packet.

## What the ride data showed

Analysed with `tdb inspect`, `tdb fixes` and `tdb imu` over both sessions.

### 1. Horizontal accuracy is quantised, speed accuracy is not

Across 1,294 fixes, `horizontalAccuracyM` takes **nine distinct values** and no others:

```
3, 4, 6, 8, 12, 16, 24, 32, 48, 96 m      (a ladder of roughly 1.5x steps)
```

`verticalAccuracyM` is mostly a flat 3.00. But `speedAccuracyMps` is continuous —
0.40, 0.42, 0.47, 0.65, 1.27 — and so is `bearingAccuracyDeg`.

Both degrade under motion, and the moving numbers are the honest ones: speed accuracy
median **0.58 m/s** while riding against 0.18 m/s stopped, heading **10°**, position
bucket 8–24 m against 6–8 m. This was a night ride between buildings, close to the worst
case for multipath; a kart track with open sky should be markedly better, but not until
measured.

So the Broadcom chipset reports position accuracy as a **coarse quality bucket, not an
error estimate**. The median "8.00 m" in `tdb inspect` is a bucket label; true error is
very probably much better. Two consequences, both load-bearing:

- **Never feed `horizontalAccuracyM` into the filter as a measurement variance.** It
  cannot carry that meaning. It is usable as a three-or-four-level quality gate and
  nothing finer.
- **The Doppler channel is the one with a real covariance**, which is what doc 03 §1
  assumed on other grounds. This moves TDCP from "worth building" to "the main event".

### 2. The accelerometer scale is correct to ~0.02%

Mean |a| over settled 100 s blocks: **9.765–9.797 m/s²**. Local gravity at 12.98°N and
900 m is **9.780 m/s²**. That validates units, axis scaling and the whole write path at
once, and it is the cheapest standing check we have — `tdb imu` emits a magnitude column
for exactly this.

### 3. The first gyro sample of a session is garbage

Sample 0 of the 22:20 session reads **17.96 rad/s** — 1,029 °/s, and *above the
sensor's own ±17.45 rad/s range*. A registration transient, not a reading. Everything
after it is sane. **Any consumer of the IMU must discard leading samples.** Less
consequential than it was now that no attitude filter runs on this data, but it is a
property of the capture and it will bite whatever reads it next.

### 4. Vibration sits at 5–20 Hz, with almost nothing above 50 Hz

Accelerometer spectra over two 15 s stretches at 30–55 km/h: energy 5–20 Hz is **~60x**
that of 20–50 Hz, and 100–250 Hz is negligible. No clipping anywhere — peak 41.5 m/s² of
78.45 available, gyro peak 8.8 rad/s of 17.45.

500 Hz is therefore comfortable, with real headroom. **But both rides were body-carried**
— session 1 in a trouser pocket, session 2 in a thigh bag — so this is the spectrum of a
mechanically isolated phone, not of one bolted to a motorcycle. It cannot stand in for
the mounted case. See finding 6.

### 6. Neither ride can yield a lean angle, and we can measure by how much

Taking the 1-second mean of the accelerometer gives the gravity direction: vibration
averages out, orientation remains. Restricted to **seconds where GNSS says the bike was
stopped**, any change in that direction is the phone moving relative to the bike —
cornering and braking are excluded by construction.

| | stationary seconds | median change per second | p90 | max |
|---|---|---|---|---|
| session 1, trouser pocket | 30 | **14.5°** | 57.4° | 67.2° |
| session 2, thigh bag | 929 | **1.09°** | 11.6° | 54.0° |

A rigidly mounted phone at rest should show a small fraction of a degree. The pocket was
tumbling. The thigh bag is an order of magnitude better and still moves more in one
second than the entire ±1.5° lean-angle budget in [10](10-product-spec.md).

**Lean angle, the headline metric, requires a rigid mount. No filter recovers bike roll
from a phone rotating independently of the bike**, because the information is not in the
data. What survives body carriage is everything GNSS-derived — lap and sector times,
speed, line, braking points — which is all of Phase 1 and most of Phase 2. Both sessions
are fully usable for that work.

Worth noting as a fallback rather than a plan: lean can also be estimated kinematically
from speed and path curvature alone, `atan(v²/gR)`, with no IMU attitude at all. It
ignores rider hang-off, camber and suspension, so it is a coarser number with a wider
uncertainty — but it degrades honestly and would let a bag-carried phone still say
something. Worth a decision in Phase 4, not before.

**The mount is now a required field** on the capture screen, remembered between
sessions. A session that does not say how the phone was held cannot be compared with any
other, and these two only revealed it because the question was asked afterwards.

### 5. The probe under-reported the fix rate by half — fixed

The 21:55 profile says `measuredFixRateHz: 0.48`. Both capture sessions say **1.00 Hz**,
from identical `requestLocationUpdates` calls. The probe was wrong, not the receiver.

Cause: fixes and measurement epochs shared one observation window, and that window began
at *whichever arrived first*. A receiver emits raw measurements as soon as it is tracking
satellites, seconds before it has enough of them to solve a position — so the window
opened on the first measurement epoch and then divided 15 fixes by a 29 s span that
began ~14 s before the first fix existed. Exactly half, which is what made it look real.
`timeToFirstFixSeconds: 7.85` was mislabelled for the same reason: it was time to first
*measurement*.

Each channel now gets its own first-to-last span, and TTFF is stamped from the first
actual fix. This is the third probe bug of the same family — a measurement that is wrong
in a plausible direction and has no test. Phase 1 should give the probe a replayable
fixture so these stop being found by eye.

## What a real RaceChrono session at Aruani showed

Seen 2026-10-29, from a previous Aruani session on Parth's own phone. **RaceChrono's lap
detection failed on it, and not subtly.**

| | |
|---|---|
| session distance, its own figure | 9.224 km |
| Aruani lap length (OSM) | 812 m |
| **laps actually ridden** | **~11.4** |
| **laps RaceChrono reported** | **3** |

Its own per-lap distances give it away: lap 1 is 3.686 km (4.5 laps counted as one), lap
2 is 5.445 km (6.7 laps counted as one). And the **"Best lap" and "Optimal lap" of
0:32.07 are 5 metres of travel** — 0.56 km/h, the bike standing still near the trap,
triggering it repeatedly. Every headline number on that session summary is wrong.

This is the clearest evidence yet for the project's premise, and it sharpens two things:

- **Lap detection is the whole game, and it is not a solved problem we are re-doing.**
  A commercial app with years of use gets it wrong at a kart track. Phase 1's ±0.1 s
  gate against RaceChrono needs a session where RaceChrono itself worked, or the
  comparison is meaningless — worth checking its lap list looks sane before trusting it
  as a baseline.
- **It is almost certainly the trap, not the timing.** A 50 m wide bidirectional trap
  with no bearing, sitting off the racing line, will catch a bike in the paddock and
  miss crossings at speed. Our refusal to infer a start/finish, the derived trap width
  in [10 §2.5.1](10-product-spec.md), and the one-way flag all exist for this failure —
  and here it is in the wild.

## In flight

**Packet 0003 — session export — came back and is merged.** `tdb export <session>
--format csv|vbo` works; a real Aruani session exports 359 rows of VBO with latitude
772.6 minutes north and longitude −4664.5 minutes, which is 77.74 **east** written the
way VBOX wants it. Gates all green, diff entirely inside the allowlist, and `RESULT.md`
declared three guesses of which all three were sound — including the half-open lap
interval `start <= t < end`, which is the one that keeps a fix out of two laps at once.
**Two things fixed on `main` afterwards, neither the executor's fault.** `Export.kt`
hand-rolled its own positional-argument scan, because `replay/Args.kt` landed on `main`
after the packet branched; it now uses the shared parser, with a test that the command
cannot be made to treat a `--track` value as the session. And an earlier entry in this
file wrongly blamed `Lap.index` for a lap-numbering bug — the executor read the code
instead and got it right.

**Packet 0002 — the comparison harness — came back and is merged** (`635f4a2`).
Guard clean, 30 tests green, full check green, diff inside the allowlist. `RESULT.md`
flagged three guesses honestly and two were real: the even-length median took the
upper middle rather than the mean of the middle pair, and the source name took the
last preamble line (the device) rather than the venue. Both fixed on `main` in
`14b69db` with tests, because neither case was pinned by the contract — my omission,
not the executor's. **What this says about the model:** the executor's own report was
the thing that found both. A diff and a green gate would not have.

**Superseded — the packet while it was out:** Branch
`packet/0002-compare-harness`, contract tagged `packet-0002-base`, thirty failing
tests across `:format`, `:core` and `:replay`. It builds `tdb compare`: read another
system's lap list, align it with ours by sequence rather than by clock, and report the
deviation against the competitive-baseline gate in [11 §5](11-engineering.md). `main`
stays green — the contract is on the branch, which is the rule from packet 0002
onwards. The `compare` subcommand is registered in `Main.kt` on that branch so the
packet and the parallel `:core` work never touch the same file.

**No RaceChrono session export exists yet.** `tests/fixtures/tracks/track_aruani_1.rcz`
is a *track* share. The CSV reader is written against documented column names and
matches them by alias for that reason; the first real export is expected to need one
line changed. Get one on the next road ride by running both apps and exporting
RaceChrono's session to CSV. Until then the gate cannot be wired into CI.

**Packet 0001 — the testing screen, three tabs — is done and merged. `main` is green.**
Merged 2026-10-29 (`7f1c8e9`), acceptance, guard, `check`, APK and lint all green.
`REVIEW.md`'s 30 rows are **not walked yet** — that is Parth's, on the device, and it
is the only part of 0001 that is still open. Four things the executor guessed are in
`.handoff/packets/0001-testing-ui-tabs/RESULT.md`; the one worth a look is that tapping
a session runs its summary and then switches you to the Logs tab.

**Known and deliberately not fixed:** the capture writer loop spins on
`while (running.get() || queue.size() > 0)` with no blocking wait, so it burns CPU
whenever the queue is briefly empty. Not what caused the lost session, but it is a
battery cost over four hours and should become a bounded blocking take
([ADR 0007](decisions/0007-a-capture-that-stops-must-say-so.md)).

**The repo is published** at `https://github.com/parthkamdar/trackday-buddy`, with LFS
pointing at the same endpoint. The Mac can clone it, and an executor can take a packet
branch without sharing this working tree. An earlier version of this file said there
was no remote; that was wrong.

**The handoff model changed on 2026-10-29, and 0001 was grandfathered.** From packet
0002 the contract — stubs, failing tests, brief, allowlist — is the **packet branch's
own first commit**, tagged, with the tag name in a `BASE` file the guard reads. `main`
never goes red. Putting failing tests on `main` means it cannot tell you the difference
between "a packet is open" and "something broke", which is the only thing a green main
is for. 0001 kept its contract on `main` because the executor was already working when
the rule changed, which is why `main` was red from the handoff until the merge closed
it. Packet 0002 onward will not do that.

**A green gate is no longer the whole of acceptance.** Packets whose result a person
has to look at carry a `REVIEW.md`: a numbered checklist walked on the real device by
Parth, not by Claude. 0001's has 30 rows and names the two things most likely to be
wrong — the timer surviving a rotation, and whether a failed step is distinguishable
from a passed one in sunlight.

**Three bugs in the guard were found while making this change**, all by tests written
for the new behaviour: a `BASE` naming a commit the repository did not have passed
silently because `rev-parse --verify` accepts anything shaped like a SHA and the failed
`git diff` then read as "no changes"; a failing diff was indistinguishable from a clean
one for the same reason; and **the executor could edit its own allowlist**, because
`AGENTS.md` had always said `.handoff/` was off limits and `protected-paths` never
enforced it. The guard suite is 20 cases, up from 12.

What is already on main is the contract, not the screen: `SessionCatalog` in `:core`
(a session list from the filename and last-modified, never by opening a 34 MB file),
`StepState` in `:app` (idle / running / done / failed, with success and failure as
separate types so they cannot render alike by accident), and `:app`'s first JVM unit
tests. The screen itself — Actions, Logs, Sessions — is the executor's.

Everything else below is standing context. What follows is standing context: decisions that are settled but
worth not relitigating, and one known limitation we chose to live with.

`tracks/aruani-grid.tdbtrack` is imported and has **"New trap"** assigned as the
start/finish — 12.877388, 77.743318, 15 m wide, bearing 271°, one-way.

**Corroborated against OpenStreetMap on 2026-10-29, so this is no longer an open
question.** Aruani Grid is in OSM as an 812 m closed `highway=raceway` loop. Measured
against that centreline:

| trap | distance from centreline | bearing | width |
|---|---|---|---|
| **"New trap"** (assigned) | **2.8 m** — on the track | 271° | 15 m, tuned |
| "New trap (1)" | **24.7 m** — off the track | none | 50 m, RaceChrono's default |

2.8 m on a ~7 m kart track puts it on the racing surface; 24.7 m puts the other one in
the infield. Combined with the assigned trap being the only one carrying a bearing, a
tuned width and a one-way flag, the assignment is right. Strictly this proves the trap
is *on the track* rather than specifically at the start/finish — but the other candidate
is an untouched default sitting off the circuit, so there is nothing left for it to be.
The first Aruani session settles it visually anyway.

**The thermal channel logs status only, not headroom** — a step function that reads 0
right up until the phone is already throttling, where headroom is the continuous 0–1
ratio that shows it coming. **Deliberately not fixed**: a track session is 20–30 minutes
and the phone comes out of the suit and charges between runs, the 21.7-minute fixture
held status 0 throughout, and `tdb inspect` reports the histogram so throttling would
show up in the data afterwards. Worth doing when the log format is opened for another
reason; not worth opening it for this. See **Next**.

### What the first `:app` build turned up

Recorded because two of these will recur:

1. **A crash on the primary capture device.** `GnssMeasurementRequest.Builder
   .setIntervalMillis` is API 33; it was guarded at API 31. The Galaxy Note 10 ends at
   **API 31**, exactly in the gap, so both the probe and the capture service would have
   thrown `NoSuchMethodError` on the phone this project is built around. Now branched
   three ways: API 33 (full tracking + interval), API 31 (full tracking only), below
   that the deprecated registration. **Android lint found this, not a test** — which is
   why `abortOnError` is on and lint runs in CI.
2. **FINE location without COARSE.** Since Android 12 the permission dialog offers a
   precise/approximate toggle; requesting FINE alone can silently yield approximate
   location, which would produce quietly useless lap times. Both are now requested.
3. **AGP 9 compiles Kotlin itself** — the `org.jetbrains.kotlin.android` plugin is gone,
   and `:app` has no `kotlin { }` block.
4. **Plugins must be declared once at the root** with `apply false`, or a versioned
   request in a subproject fails against an unversioned classpath entry.
5. Six dead `SDK_INT >= 29` guards removed (minSdk is 29, so they could never be false).
6. **Capture crashed the process on every attempt, and had never worked.** Android 12
   refuses sensor sampling above 200 Hz without `HIGH_SAMPLING_RATE_SENSORS`, and
   `SENSOR_DELAY_FASTEST` is 0 µs, which counts as "above 200 Hz". `registerSensor`
   threw `SecurityException` on the main thread inside `onStartCommand`, killing the
   process after the writer had already opened the log — eight session files, six of
   them zero bytes, two containing a manifest and a single thermal record. The
   permission is now declared, registration asks for the sensor's own `minDelay`
   instead of the magic 0, and registration failure is a logged capture error that
   aborts the session cleanly rather than an uncaught throw. Found by reading the
   phone's crash buffer, not by any test here.
7. **The probe under-reported the IMU by 2.5x.** Without that same permission,
   Android 12+ clamps the `minDelay` it reports to 5000 µs — so the probe measured a
   500 Hz IMU as a 200 Hz one, silently and with no error, and the lean-angle target
   would have been revised down on the strength of it. The profile now records whether
   the permission was held.
8. **The probe would have lied on a cold start.** It measured for a fixed 30 s from
   launch, but a cold GNSS acquisition outdoors routinely takes 30–60 s — so it would
   have reported "no raw measurements, single band, no carrier phase" about a perfectly
   capable phone, and the accuracy targets would have been revised down against a
   phantom. Now two-phase: wait to acquire (up to 120 s), *then* measure for 30 s. Time
   to first fix is reported separately, and if acquisition never happens the rates come
   back null with a loud "NEVER ACQUIRED" rather than zero.

## What the Note 10 actually is

Measured 2026-10-28. The GNSS half came from a real outdoor probe run and is good; the
IMU half had to be re-derived from a capture, because the probe under-reported it.

**GNSS — better than assumed.**

| | |
|---|---|
| Raw measurements | **yes**, full tracking accepted |
| Rate | **1.0 Hz** — no free high-rate mode |
| Bands | **dual: L1 1575.42 MHz + L5 1176.45 MHz** |
| Carrier phase (ADR) | **available** — TDCP velocity is on the table |
| Constellations | GPS, GLONASS, Galileo, BeiDou, QZSS |
| Satellites / C/N0 | 47 seen, max 46.3 dB-Hz; **17–36 used** while riding |
| Chipset | Broadcom BCM4775 (2016) |
| Time to first fix | **7.8 s** cold, with Wi-Fi A-GNSS — the hotspot plan works |
| Reported h-accuracy | **quantised to a 1.5x ladder**, not an error estimate |
| Reported speed accuracy | continuous; **0.58 m/s moving**, 0.18 m/s stopped |
| Reported heading accuracy | continuous; **10° median while moving**, p90 26° |
| Thermal at idle | status 0, headroom 0.59 → 0.62 |

**IMU — 500 Hz, not the 200 Hz the probe first reported.**

| | |
|---|---|
| Accelerometer | 500 Hz (2000 µs), FIFO 3000 |
| Gyroscope | 500 Hz (2000 µs), **FIFO 0 — no hardware buffer** |
| Magnetometer | 100 Hz |
| Barometer | 10 Hz (doc 02 had assumed ~25) |
| `SensorDirectChannel` | **not supported on any sensor** |

Timestamps are very regular: interquartile range ~0.1 µs at 500 Hz. But the tail is not
flat — accel showed a worst interval of 4.7 ms against a 2.0 ms median. `tdb inspect`
now reports worst-gap alongside jitter for exactly this reason.

### What this means for the accuracy targets

- **TDCP velocity is now the whole ballgame**, not a nice-to-have. ADR is available,
  which doc 03 §2 treated as unlikely on a phone. With no IMU attitude, carrier-phase
  velocity plus a backward smoother is the only thing standing between one 1 Hz fix and
  the next, and every Group A and B target depends on it.
- **L5 matters at Aruani Grid**, where fences and buildings are close.
- **The 500 Hz IMU is now largely surplus.** It was the case for the ESKF; with the
  phone in a pocket it cannot be used for attitude or position. Keep logging it — it is
  cheap, it is raw, and braking-onset detection still uses it — but nothing load-bearing
  rests on it any more.
- The gyro's missing FIFO means a scheduling stall loses samples outright. The writer
  thread must never block, and this is a thing to watch in the phase-6 thermal work.

## Two findings that change how laps are measured

Both came out of simulating a session on Aruani's real OSM geometry on 2026-10-29, with
the position noise the Note 10 actually reports.

### Distance must come from speed, never from summing positions

Adding up the straight lines between fixes is the obvious method and is badly wrong once
the positions are noisy — noise does not cancel when lengths are added, because a random
walk is longer than the line through it. Measured on a simulated 809 m lap:

| position noise | summing the gaps | integrating speed |
|---|---|---|
| 0 m (perfect) | −1.3% | **+0.1%** |
| 2 m | +0.5% | **+0.1%** |
| 5 m | +10.7% | **+0.1%** |
| **8 m — what the Note 10 reports while moving** | **+30.8%** | **+0.1%** |

This is [03 §1](03-accuracy-playbook.md) — Doppler speed is the primary channel, not
position — with a number attached for the first time.

**It means a figure already reported here was wrong.** The 21.7-minute road session was
described as 2.56 km; it is **1.92 km**, and the pocket session is 1.82 km rather than
2.1 km. Both were overstated by about a third by exactly this effect. Corrected above,
and pinned by a test that also checks the wrong method still fails, so the reason stays
on record.

### A timing gate must be sized for the receiver, not just the track

[10 §2.5.1](10-product-spec.md) said trap width scales with track width. That is half the
rule. A gate also has to be wide enough that a noisy position still lands inside it, and
Aruani's imported 15 m trap is not. Eight laps simulated, laps correctly detected:

| gate width | 5 m noise | 8 m noise | 12 m noise |
|---|---|---|---|
| 20–25 m | 7 of 7 | 6 | 4 |
| 30–35 m | 7 of 7 | 7 of 7 | 6 |
| **40–45 m** | **7 of 7** | **7 of 7** | **7 of 7** |
| 50–60 m | 7 of 7 | 7 of 7 | 5 |

Too narrow and crossings are missed, merging two laps into one — at 15 m and 8 m noise,
that produced a 1:41 "lap" of 1608 m, correctly flagged as too long but still wrong. Too
wide and the gate starts catching the circuit somewhere else.

**`tracks/aruani-grid.tdbtrack` is now 42 m**, the middle of the working window, with
20 m of clearance to the nearest other part of the track measured from the OSM
centreline. **The line has not moved** — only its length — so lap times are unaffected;
what changes is whether a crossing is seen at all.

It also means RaceChrono's 50 m default, which this project called "nonsense on a 7 m
kart track", is better reasoned than it looked: it is sized for the receiver. The
criticism was right about the tarmac and wrong about the measurement.

## Phase 2's capture blocker — RESOLVED 2026-10-29 by log format v2

Found 2026-10-29 while scoping Phase 2. **We log carrier phase but not the two things
needed to use it.**

TDCP recovers velocity by differencing each satellite's carrier phase between epochs.
The change in range to satellite *i* is `-e_i · Δr + cΔdt`, so solving for the motion
`Δr` needs the **line-of-sight unit vector `e_i`** to every satellite, and a consistent
**receiver clock**. We log `accumulatedDeltaRangeM` and `adrState` — the hard-won part —
and neither of the two things that turn them into a velocity:

| needed | Android source | logged? |
|---|---|---|
| satellite azimuth / elevation → LOS vectors | `GnssStatus` | **no** |
| receiver clock (`timeNanos`, `fullBiasNanos`, `biasNanos`, drift) | `GnssClock` | **no** |

Satellite geometry could alternatively come from broadcast ephemeris, which means
decoding `GnssNavigationMessage` or downloading IGS products — both far more work than
logging the azimuth and elevation the receiver already computes.

**The consequence is about timing, not difficulty.** A session recorded without these is
permanently unusable for TDCP: the information is not in the file and cannot be
recovered. So if the Aruani session is captured on the current build, it will time laps
and draw maps and be useless for Phase 2 — and Aruani is a two-hour round trip.

**Fixed.** Format v2 adds `GNSS_STATUS` (per-satellite azimuth, elevation, C/N0, flags)
and `GNSS_CLOCK` (time, biases, drift, leap second, and the hardware discontinuity
count that says when phase continuity broke). Thermal headroom rode along. The reader
branches on the file's own version, so the two committed v1 fixtures keep reading.

`tdb inspect` now prints a **RAW GNSS PROCESSING** block saying whether a session can
support carrier-phase work, and says loudly when it cannot — a property of the recording,
not of the code.

**Capture the Aruani session on this build or later.** A v1 recording is permanently
limited to the chipset's own position solution.

## Next

**The capture chain now works on the phone, and that is new as of 2026-10-29 evening.**
The capability probe has run (profile saved 16:17), and a capture recorded 34 s /
37,639 records, integrity clean, accel and gyro at 500.0 Hz with 0.0% jitter, manifest
intact. That run was indoors on a desk, so `tdb inspect` still says **NOT READY** —
no carrier phase without sky. Whether the Note 10 delivers ADR under the open sky is
therefore still the open question, and it is the next thing to find out.

Getting there cost a session: see *Now* and
[ADR 0007](decisions/0007-a-capture-that-stops-must-say-so.md).

Shipped overnight 2026-10-28 → 29, for the record:

1. **Log format v2** — satellite geometry, receiver clock, thermal headroom. The thing
   that would otherwise have made the Aruani fixture useless for Phase 2.
2. **Pre-flight check** — location permission and whether GPS is actually on, free
   storage, battery, thermal, device profile. Warns rather than blocks.
3. **Check last session** on the phone — the `:core` summariser against the most recent
   file, so "did that just record properly" needs no laptop.
4. **Lap times on the phone**, against tracks bundled as app assets, with the track
   chosen by proximity and the distance reported so a session is never quietly timed
   against a circuit in another city.
5. **Micro-sectors** — where in the lap the time went, not just how much. Equal slices
   of distance, derived from the lap just ridden, with the loss trimmed to the stretch
   that actually cost the time.
6. **`tdb import-osm`** — pulls a circuit outline from OpenStreetMap and merges it into
   an existing track file. Aruani now carries its 65-point centreline, and the map draws
   the track at width.
7. **A simulator that rides a real track** — `tdb synth --track`, with `--hz` and
   `--noise`. A circle is fine for checking arithmetic and useless for finding what the
   two entries above found.
8. **Distance from speed, and a gate sized for the receiver** — see the section above.
   Both found by the simulator, neither visible on a clean circle.

**The order to build in — restructured 2026-10-30
([ADR 0008](decisions/0008-build-and-validation-are-separate-tracks.md)).** Building and
validating are now separate tracks. The phase table with per-phase state and blockers is
[11 §7](11-engineering.md). This list is the running order.

**On the phone, next time it is picked up:**

1. **Record two minutes outdoors.** Then *Check last session* and *Lap times*.
   What this proves: that `GNSS_STATUS` and `GNSS_CLOCK` actually arrive on the Note 10.
   `tdb inspect` should say **READY** where every previous session says NOT READY.
2. **Check the reported distance against a known 200 m.** The distance method changed on
   2026-10-29 and is only verified against a simulator. Three minutes of walking settles it.
3. **A road loop, with RaceChrono running alongside.** See
   [14-road-testing.md](14-road-testing.md). This single ride unblocks phase 2, four
   accuracy gates and the comparison harness. It is the highest-value hour available.

**On the desktop, in parallel — none of it waits for a ride:**

1. **Phase 10, the comparison harness.** `tdb compare --ours X --racechrono Y`.
   Build it before the next trip, not after, and shake it down on the road loop.
2. **Phase 8, the rest of it.** Layers 1–3 are done; the map view and the progress
   view are not. Export is out as packet 0003.
3. **The fixture-completeness check.** A CI test asserting the log schema carries every
   field every later phase needs, run before the phone leaves the house.
4. **A braking model in `tdb synth --track`.** Its rider takes speed straight from
   curvature and therefore brakes *in* the corner, which makes every corner fixture
   less useful than it could be.

**Then Aruani**, for the five things only a circuit gives — listed in
[11 §7](11-engineering.md). Run RaceChrono alongside and glance at its lap list before
trusting it as a baseline: on 2026-10-17 at this same track it reported 3 laps of an
11-lap session. Capture fixture #2 and commit it.

## Blocked / needs a real ride

Short list. Most of what used to sit here was not actually blocked — see
[ADR 0008](decisions/0008-build-and-validation-are-separate-tracks.md).

- **Everything built on 2026-10-29 is unverified on hardware.** It compiles, 102 tests
  pass and lint is clean, but the new GNSS callbacks have never run under open sky.
  Every serious bug this project has had — the API-31 crash, the `HIGH_SAMPLING_RATE`
  `SecurityException`, the probe's clamped IMU rates — compiled and passed tests first.
  Two minutes in the garden settles it.
- **Phase 2 (TDCP)** needs one outdoor session carrying carrier phase. A road ride, not
  a trackday.
- **One accuracy gate of nine** — *reference agreement* — needs a reference receiver we
  do not own. The other eight do not need a trackday; see [11 §5](11-engineering.md).
- **Thermal and battery viability of the Note 10**, and the phase 6 gate: four hours at
  ambient temperature in direct sun. No bench can answer it.
- **Phase 9 (Group D line scatter)** is blocked on evidence that it is measurable at all
  from a pocket-carried phone.
- **The five bundled track files.** Aruani Grid and Velocity must come from
  learn-from-a-ride.

## Open questions

- **Note 10 vs Pixel 10 as primary, and it now leans Pixel.** The Note 10 was chosen as
  a spare that could be risked on a bike. Nothing is clamped to a bike any more
  ([ADR 0004](decisions/0004-no-live-ui-body-carried-phone.md)), so the argument for a
  sacrificial handset is gone, and a daily phone brings a SIM, a newer GNSS chipset and
  an IMU worth probing. **Every number in "What the Note 10 actually is" below is a Note
  10 number**, and the accuracy targets rest on them — so switching primary device is
  not free, it means re-running the probe and re-deriving those targets. The probe plus
  fixture #2 still decide it on evidence; the point is that the evidence should now
  include the Pixel.
- Reference receiver for the [11 §5](11-engineering.md) gates: buy one, or validate
  against RaceChrono plus the internal consistency gates only?
- Whether to recover existing RaceChrono sessions from app storage. Parth's data, his
  call; no build dependency. See the REA playbook in Notion.
- `:app` will need androidx eventually (Compose, phase 9). Keep it out until then —
  right now `:core` is its only dependency and that is worth preserving.
- compileSdk/targetSdk 36 while 37 exists; lint warns about both. Deliberate for now —
  a targetSdk bump changes runtime behaviour and deserves its own tested step, not a
  drive-by. The warnings are left visible rather than suppressed so they do not rot.

## Field notes

- **The Note 10 has no SIM — that is this device's property, not the product's.**
  Most riders will use their daily phone with a SIM, and since the phone rides in a
  pocket rather than clamped to the bike, there is no reason to keep a sacrificial
  handset for it. **Nothing may assume airplane mode**
  ([ADR 0006](decisions/0006-satellite-backdrop-with-an-offline-data-layer.md) —
  an earlier version of this note got generalised into a product constraint and drove a
  map decision the wrong way).
  No SIM does not affect accuracy — GNSS is receive-only and a fix is a fix. What a
  network buys is A-GNSS: cached ephemeris that cuts time to first fix from 30–60 s to a
  few seconds, measured at **7.8 s** here over Wi-Fi. On a phone with a SIM it is simply
  always quick. We read `GPS_PROVIDER` directly and never the fused or network provider,
  so no Wi-Fi or cell positioning enters the data either way.
  **Confirmed on 2026-10-28:** with a hotspot connected, first fix came in **7.8 s**.
- **Night makes no difference.** GNSS is radio, not optical. Ionospheric delay is
  slightly lower at night and the phone runs cooler. Sky view is what matters.

## Toolchain on this machine (ubuntu)

`JAVA_HOME` and `PATH` are now exported from `~/.bashrc`, so `./gradlew` works in an
interactive shell. `./tdb` never needed it and still does not — it finds a JDK itself,
which is why CI calls it. See [dev-setup.md](dev-setup.md).

JDK 17.0.21 Temurin and Gradle 9.8.2 under `~/.local/opt/` (no sudo, both
checksum-verified). Android SDK at `~/Android/Sdk` — platform 36, build-tools 36.0.0,
platform-tools. `local.properties` points at it and is gitignored.

The Mac needs the same three; see [dev-setup.md](dev-setup.md). Only the JDK and the
Android SDK are real installs — Gradle comes from the wrapper.
