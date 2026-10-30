# Status

Updated: 2026-10-31 · Machine: ubuntu · Branch: main · 456 tests green

**This file is where the work is right now, and nothing else.** History is in
`git log`. Measurements are in [16-what-we-measured.md](16-what-we-measured.md).
Decisions are in [decisions/](decisions/). Keep this under ~200 lines: a handoff
nobody reads to the end is not a handoff.

---

## The product, in one read

*The one place in `docs/` that carries product context rather than engineering. The
rest of the product — the brief, users, PRDs, competitive analysis, UX flows — is in
Notion under Track-buddy. An agent should not need Notion to start work.*

**Who.** Beginner and intermediate riders at Indian trackdays. They pay nothing, they
have no ECU access, and they have no data engineer. Parth is one of them.

**What.** An Android app that records a track session and, afterwards, tells the rider
at most **three things** they could do differently. Not telemetry — coaching. Three
findings beat forty charts.

**The hard constraint that shapes everything.** Phone mounts are not allowed at most
Indian trackdays, so the phone rides in the rider's breast pocket. That means **no live
UI at all** — the app records, the rider looks afterwards — and it means the IMU
measures the *rider's torso*, never the motorcycle. Lean angle, roll rate, trail
braking and every other metric needing bike attitude are therefore impossible, and are
deleted rather than deferred.

**What it measures instead.** Everything GNSS gives: lap and sector times, speed,
corner entry and minimum speed, braking points, left/right asymmetry, consistency.
Doppler speed is the primary channel, not position.

**The promise.** Every number ships with an uncertainty and a suppression rule. A
metric we cannot test does not ship. Right now **every metric is suppressed**, because
none has been checked against a reference at a track — and the app says so rather than
showing a blank page.

**Why it exists.** RaceChrono, on a real Aruani session, reported 3 laps of an 11-lap
ride and a best lap of 32 s that was five metres of travel. Every headline number on
that summary was wrong. Lap detection at a short Indian kart track is not a solved
problem being re-done.

---

## Now

**→ Aruani this morning. The checklist is in the app**: Actions tab → *Trackday
checklist*, 24 items, ticks saved as you go. The imagery is already downloaded.
[reviews/pre-trackday.md](reviews/pre-trackday.md) is the ten-minute check behind it.

**2026-10-31: the backdrop cache had never cached anything, and the reason was the
framing.** The image was requested at the *view's* size, so the cache key depended on
the screen, the orientation and which session was open — no two looks ever asked for
the same file, and the imagery for a circuit could not be downloaded in advance
because the thing it was keyed on did not exist until the session had been ridden. On
the device, `backdrops/` existed and was empty; the map reported `Unable to resolve
host "api.mapbox.com"`. The feature had never once produced an image on the phone.

Now the framing is a pure function of the ground: `BackdropFrame.of` returns the
*track's* bounds whenever the ride is a ride of that track, `MercatorView.cover`
derives the zoom **and the pixel size** from those bounds, and `MapView` fits the
result isotropically into whatever rectangle it has. A track's imagery is one file.
`tdb map --satellite` now calls the same two functions — it used to frame 1000x700 by
its own reckoning, so the desktop and the phone framed the same ride differently and
only one could be checked against the ground
([ADR 0012](decisions/0012-a-backdrop-is-framed-on-the-track-not-on-the-screen.md)).

**Verified end to end on the Note 10**, once wi-fi came back. *Download track maps*
reports `✓ 1 on this phone: Aruani` and writes
`satellite-v9_12.87680_77.74268_z19_865x739.jpg` — the circuit is only ~160 x 190 m
across, so it frames at zoom 19. Opening a session there draws the imagery with the
track ribbon on the tarmac and the footer reading *(cached on this phone)*. That is
the paddock case proved, not argued.
**Still unverified:** `unproject` over imagery — tapping to place a line. Row 12.

**2026-10-31: the trackday checklist is in the app.** Actions → *Trackday checklist*:
24 instructions in five sections, from the night before to before you drive home,
ticked as you go and saved against stable ids so rewording one does not wipe a rider's
place. Instructions only — the reasoning stays in
[reviews/pre-trackday.md](reviews/pre-trackday.md) and ADR 0008. A test holds every
line to 37 characters so none of them wraps, and fails on "because" or "so that".

Adding it found that **the Actions tab had never been scrollable.** Step 4 pushed its
own status line off the bottom of a Note 10, so there was no way to tell whether the
download had worked. It is a `ScrollView` now.

**2026-10-31: the debrief has two tabs, and a lap has a page.** **Lap data** opens on
four tiles (best lap, clean laps, top speed, distance ridden) and a table — lap, time,
Δ to best, top speed, distance — where every row is tappable. **Raw data** is the old
single page: capture report, suppressed findings, corner table, limitations. The split
is not cosmetic: the lap times a rider came for used to sit four screens below a
paragraph about what the pipeline could not do.

Tapping a lap opens `LapDetailActivity` — **that lap's own trajectory** on the map,
with the backdrop, and its figures underneath. The session map draws every lap on top
of every other, which at a kart circuit is one thick smear; one lap at a time is the
only way to see a line. `SessionCache` holds the last session so a rider going in and
out of laps between sessions does not pay a 13 MB ingest each time, and `RiderUnits`
is now the single place SI becomes km/h and g.

**Checked on the Note 10**, against a synthetic 6-lap Aruani session: both tabs, the
tiles, the table, lap 4's page and its map. Lap times match `tdb laps` exactly.

**2026-10-30: a lap had become the unit of everything, and it was never supposed to
be.** Distance, top speed, time moving and peak braking need one pass through a
corner, not ten — but `TrackTraceBuilder.build` takes laps, `CornerPhases.analyse`
takes a lap, and `DebriefPipeline.run` returned **null** when a track had no
start/finish line. So a commute holding 700,000 good records showed a rider nothing.
Nobody decided that; it fell out of building the track case first.

Now: the pipeline never returns null and takes a nullable track, `SessionDigest`
computes from fixes alone, and `SessionDigest.forSpan` gives each lap its own
absolutes so one lap is a benchmark instead of three. **Observations ship while
coaching metrics stay suppressed** — the line is drawn at claims about technique, not
at numbers, and a test fails if a coaching metric is ever added to the exemption
([ADR 0010](decisions/0010-the-road-ride-is-the-instrument.md)). `Metric.meaningful`
suppresses anything whose error bar came out wider than its value: "0.23 g ±1.55" is
the receiver saying it does not know, written in the shape of a number that does. New
command: **`tdb ride <session>`**, which asks for a log and nothing else.

The reason this is an ADR and not a commit: a trackday comes round once a week and a
commute twice a day, so **the frequent ride is the instrument the rare one gets
validated with** — and a pipeline that shows nothing without a track cannot be checked
on the road.

**2026-10-30: the phone draws the backdrop ADR 0006 chose.** With imagery the geometry
projects through Web Mercator (`MercatorView` in `:core`, with its inverse, because the
rider *touches* the map to place a line) — at 13° north the scale factor is 1.027, so
ENU metres drawn straight onto a tile would stretch a 1 km track by 27 m, growing
outward. Token compiled in from the gitignored `.mapbox-token`, `INTERNET` in the
manifest for this and nothing else, every failure path leaving the map as it was
([ADR 0011](decisions/0011-the-phone-draws-a-satellite-backdrop.md)). The caching half
of it was wrong; see the entry above.

**Not verified either way:** `unproject` turning a touch into a ground position. It is
unit-tested and has never been tapped, and it is how a start/finish gets placed at a
new venue. Row 12 of the pre-trackday check.

**2026-10-30: reading a session on the phone had never once worked, and nothing said
so.** `LogReader` used `InputStream.readNBytes` — Java 9, Android API 33 — on an API 31
device, since the first commit. `MainActivity` caught the `NoSuchMethodError` and
printed it into the Logs tab, where it read as a log line rather than as a feature that
did not exist. Fixed, and **`:core` and `:format` now compile against the Java 8 API
surface** ([ADR 0009](decisions/0009-core-and-format-compile-against-androids-api-surface.md)).
Android lint skips those two modules as external dependencies, which is why the guard
that caught the last two API-level crashes was blind to this one.

**2026-10-30: two commutes recorded perfectly and the app said they had not.**
`20261030-102245` holds 706,190 records and 416 fixes, `20261030-113701` holds 581,490
and 419, both dual-band with valid carrier phase, both **READY for TDCP**. Every
debrief now opens with **THIS SESSION RECORDED**; the map no longer frames a track
15 km away (`MapScene.TRACK_TOO_FAR_M`); both screens log their exceptions. The deeper
cause is the entry above.

**Phase 8 is nearly done, and the screens have never been seen on a phone.** The
debrief (Layers 1–3), the map, and placing a start/finish by touching the map all run
on the Note 10 in principle. 412 tests say the arithmetic is right; not one says a
thumb can hit the buttons or that any of it reads in sunlight.

**→ [reviews/phase8-screens.md](reviews/phase8-screens.md) is waiting for you.** 34
rows, ~20 minutes, outdoors, on the Note 10. Three rows are flagged as the ones most
likely to fail: the corner table wrapping, the map's hard-coded pixel sizes at 400 dpi,
and the tap target having no finger-size tolerance.

**Building and validating are separate tracks**
([ADR 0008](decisions/0008-build-and-validation-are-separate-tracks.md)). A trackday
comes round once a week; eight of the nine accuracy gates need no circuit. Metrics ship
`Suppressed` until a fixture validates them, so a trackday turns a metric on by adding
a fixture and a gate rather than by starting the work.

## In flight

Nothing is out with the executor. Packets 0001, 0002 and 0003 are all merged, their
branches deleted, their contract tags kept (`packet-0002-base`, `packet-0003-base`).

**Still open from packet 0001:** its `REVIEW.md`, 30 rows, on the device. Superseded in
practice by the phase 8 review above, which covers the same screens plus the new ones.

## Next

**On the phone, next time it is picked up:**

0. **Actions → *Trackday checklist*.** 24 items, in order, ticks saved. Aruani's
   imagery is already on the phone.
1. **[reviews/pre-trackday.md](reviews/pre-trackday.md), before Aruani.** Ten minutes.
   Row 8 — whether the trajectory lands *on* the road in the satellite image — is the
   one that fails silently and matters most.
2. **Walk [reviews/phase8-screens.md](reviews/phase8-screens.md).** This is the
   highest-value hour available and it needs no trackday.
3. **Record two minutes outdoors**, then *Check last session*. `tdb inspect` should say
   **READY** where every previous session says NOT READY — that proves `GNSS_STATUS`
   and `GNSS_CLOCK` actually arrive on the Note 10, which phase 2 depends on.
4. **Check reported distance against a known 200 m.** The distance method changed on
   2026-10-29 and is only verified against a simulator. Three minutes of walking.
5. **A road loop with RaceChrono running alongside.** See
   [14-road-testing.md](14-road-testing.md). One ride unblocks phase 2, four accuracy
   gates and the comparison harness.

**On the desktop, in parallel — none of it waits for a ride:**

1. **The rest of phase 8:** sector markers on the map (equal splits of the lap length,
   adjustable), and the progress view.
2. **The fixture-completeness check.** A CI test asserting the log schema carries every
   field every later phase needs, run before the phone leaves the house.
3. **A braking model in `tdb synth --track`.** Its rider takes speed straight from
   curvature and therefore brakes *in* the corner, which makes every corner fixture
   weaker than it should be.
4. **Phase 2 (TDCP)** the moment a session with carrier phase exists.

**At Aruani, one thing added by today's work:** note the bike's own trip meter at the
start and end of each session. It is the only independent check on the distance figure
that exists, it costs nothing, and it is what turns `DISTANCE_RIDDEN` from an
observation into a validated metric.

**Then Aruani**, for the five things only a circuit gives — listed in
[11 §7](11-engineering.md). Run RaceChrono alongside and glance at its lap list before
trusting it as a baseline.

## Blocked

- **Phase 2 (TDCP)** needs one outdoor session carrying carrier phase. A road ride, not
  a trackday.
- **One accuracy gate of nine** — *reference agreement* — needs a reference receiver we
  do not own. The other eight do not need a trackday; see [11 §5](11-engineering.md).
- **Thermal and battery viability of the Note 10**, and the phase 6 gate: four hours at
  ambient temperature in direct sun. No bench can answer it.
- **Phase 9 (Group D line scatter)** is blocked on evidence that it is measurable at
  all from a pocket-carried phone.
- **The five bundled track files.** Aruani Grid and Velocity must come from
  learn-from-a-ride.
- **No RaceChrono session export exists yet.** `tests/fixtures/tracks/track_aruani_1.rcz`
  is a *track* share, not a session. Until one exists, phase 10's gate cannot be wired
  into CI. Get one on the next road ride by exporting RaceChrono's session to CSV.

## Open questions

- **Note 10 vs Pixel 10 as primary, and it now leans Pixel.** The Note 10 was chosen as
  a spare that could be risked on a bike. Nothing is clamped to a bike any more
  ([ADR 0004](decisions/0004-no-live-ui-body-carried-phone.md)), so that argument is
  gone. Every number in [16](16-what-we-measured.md) is a Note 10 number and the
  accuracy targets rest on them, so switching is not free — it means re-running the
  probe and re-deriving the targets.
- Reference receiver for the [11 §5](11-engineering.md) gates: buy one, or validate
  against RaceChrono plus the internal consistency gates only?
- Whether to recover existing RaceChrono sessions from app storage. Parth's data, his
  call; no build dependency.
- compileSdk/targetSdk 36 while 37 exists; lint warns about both. Deliberate — a
  targetSdk bump changes runtime behaviour and deserves its own tested step.

## Known and deliberately not fixed

- The capture writer loop spins on `while (running.get() || queue.size() > 0)` with no
  blocking wait, so it burns CPU whenever the queue is briefly empty. Not what caused
  the lost session, but it is a battery cost over four hours and should become a
  bounded blocking take ([ADR 0007](decisions/0007-a-capture-that-stops-must-say-so.md)).
- The thermal channel logs status only, not headroom. A track session is 20–30 minutes
  and the 21.7-minute fixture held status 0 throughout; `tdb inspect` reports the
  histogram so throttling would show up afterwards. Worth doing when the log format is
  opened for another reason.
- `:app` has no Compose. Phase 8's screens use plain framework views, matching the rest
  of the app and carrying no build risk. Compose arrives when a screen needs it.

## Toolchain

`JAVA_HOME` and `PATH` are exported from `~/.bashrc`, so `./gradlew` works in an
interactive shell. `./tdb` never needed it — it finds a JDK itself, which is why CI
calls it. See [dev-setup.md](dev-setup.md).

JDK 17.0.21 Temurin and Gradle 9.8.2 under `~/.local/opt/` (no sudo, both
checksum-verified). Android SDK at `~/Android/Sdk` — platform 36, build-tools 36.0.0,
platform-tools. `local.properties` points at it and is gitignored.

**The Mac needs the same three**; see [dev-setup.md](dev-setup.md). Only the JDK and
the Android SDK are real installs — Gradle comes from the wrapper.
