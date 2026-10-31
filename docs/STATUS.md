# Status

Updated: 2026-10-31 · Machine: ubuntu · Branch: main · 460 tests green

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

**2026-10-31 is a trackday at Aruani.** The sessions it produces are the first real
track data this project has ever had, and eight of the nine accuracy gates have been
waiting for them.

### Picking this up on the Mac

```bash
git pull --rebase && git lfs pull
```

Two gitignored files do not travel with the repo and both are needed:

- `local.properties` — Android SDK path.
- `.mapbox-token` — a public `pk....` token. Without it everything builds and the map
  draws from geometry; there is simply no satellite backdrop
  ([dev-setup](dev-setup.md), [12 §5](12-working-agreement.md)).

Then pull the sessions off the phone —
[15 §Getting sessions off the phone](15-android-build-and-install.md) — and work
through *Next* below, which is ordered.

### What the app does today

Record → debrief → map, all on the phone, all offline.

- **Debrief has two tabs.** *Lap data*: four tiles, then a table of lap / time / Δ to
  best / top speed / distance, every row tappable into that lap's own page — its
  trajectory alone on the map, with its figures under it. *Raw data*: the capture
  report, the suppressed findings, the corner table, the limitations.
- **Figures need no laps.** `SessionDigest` computes from fixes alone and
  `forSpan` gives each lap its own, so one lap is a benchmark instead of three
  ([ADR 0010](decisions/0010-the-road-ride-is-the-instrument.md)). `tdb ride` is the
  same thing on the desktop.
- **The map carries a satellite backdrop**, framed on the *track* so one download at
  home serves every session of a day in a paddock with no signal
  ([ADR 0012](decisions/0012-a-backdrop-is-framed-on-the-track-not-on-the-screen.md)).
  Aruani's image is on the Note 10 as of 2026-10-30 23:49.
- **Actions → Trackday checklist**: 24 instructions, ticked as you go.
- **Every coaching metric is still suppressed.** `MetricValidation.VALIDATED` is empty
  and today is what starts draining it. Observations ship; claims about technique do
  not, and a test fails if one is moved across that line.

### Verified on the Note 10, and not

**Verified:** both debrief tabs, the tiles, the lap table, a lap's page and its map
(against a synthetic 6-lap Aruani session — times match `tdb laps` exactly). The
satellite backdrop drawing offline from cache, track ribbon on the tarmac. *Download
track maps* reporting `✓ 1 on this phone: Aruani`. The Mercator registration, rendered
over real imagery on the desktop: the line is on the roads for 1.8 km.

**Not verified:** `unproject` — tapping the map over imagery to place a start/finish.
Unit-tested, never tapped; row 12 of
[reviews/pre-trackday.md](reviews/pre-trackday.md). Aruani does not need it (its line
is imported from `track_aruani_1.rcz`); a new venue does. Nor is anything about
sunlight, gloves or tap targets — [reviews/phase8-screens.md](reviews/phase8-screens.md),
34 rows, still unwalked.

## In flight

**Nothing is half-finished and nothing is uncommitted.** Packets 0001–0003 are merged,
branches deleted, contract tags kept (`packet-0002-base`, `packet-0003-base`). Packet
0001's `REVIEW.md` is superseded by [reviews/phase8-screens.md](reviews/phase8-screens.md).

## Next

**Today, at Aruani.** Actions → *Trackday checklist*. The capture protocol is
[ADR 0008](decisions/0008-build-and-validation-are-separate-tracks.md): two minutes
stationary, N clean laps, one lap with the phone somewhere deliberately wrong, one
deliberately slow lap, RaceChrono running throughout. **Note the bike's trip meter at
the start and end of every session** — it is the only independent check on distance
that exists.

**On the Mac, in this order, the moment the sessions are off the phone:**

1. **`tdb inspect`.** Expect **READY** where every previous session says NOT READY.
   That is the first proof `GNSS_STATUS` and `GNSS_CLOCK` arrive on the Note 10, which
   phase 2 depends on entirely.
2. **`tdb laps --track tracks/aruani-grid.tdbtrack` against RaceChrono's own lap
   list.** The first real test of lap detection at a short kart circuit, which is the
   reason this project exists. Expect disagreement and find out who is right.
3. **Trip meter against `tdb ride`.** This is what turns `DISTANCE_RIDDEN` from an
   observation into a validated metric — the first entry in
   `MetricValidation.VALIDATED`, and the first thing that ever leaves `Suppressed`.
4. **Commit two fixtures via LFS:** the best session, and RaceChrono's CSV session
   export. The second does not exist yet in any form and phase 10's gate is blocked on
   it.
5. **Phase 2 (TDCP)**, now unblocked.

**On the Mac, needing nothing from the track:**

- The rest of phase 8: sector markers on the map (equal splits of lap length,
  adjustable), and the progress view.
- A fixture-completeness CI test: the log schema carries every field every later phase
  needs, checked before the phone leaves the house.
- A braking model in `tdb synth --track`. Its rider takes speed straight from
  curvature and so brakes *in* the corner, which makes every corner fixture weaker
  than it should be.

## Blocked

- **Phase 2 (TDCP)** needs one outdoor session carrying carrier phase. A road ride, not
  a trackday.
- **One accuracy gate of nine** — *reference agreement* — needs a reference receiver we
  do not own. The other eight do not need a trackday; see [11 §5](11-engineering.md).
- **Thermal and battery viability of the Note 10**, and the phase 6 gate: four hours in
  direct sun. No bench can answer it.
- **Phase 9 (Group D line scatter)** needs evidence it is measurable at all from a
  pocket-carried phone.
- **The five bundled track files.** Velocity must come from learn-from-a-ride.
- **No RaceChrono *session* export exists.** `tests/fixtures/tracks/track_aruani_1.rcz`
  is a track share. Phase 10's gate cannot be wired into CI until one exists — export
  today's to CSV.

## Open questions

- **Note 10 vs Pixel 10 as primary, and it now leans Pixel.** The Note 10 was chosen as
  a spare that could be risked on a bike. Nothing is clamped to a bike any more
  ([ADR 0004](decisions/0004-no-live-ui-body-carried-phone.md)), so that argument is
  gone. Every number in [16](16-what-we-measured.md) is a Note 10 number and the
  accuracy targets rest on them, so switching is not free — it means re-running the
  probe and re-deriving the targets.
- Reference receiver for the [11 §5](11-engineering.md) gates: buy one, or validate
  against RaceChrono plus the internal consistency gates only?
- compileSdk/targetSdk 36 while 37 exists. Deliberate — a targetSdk bump changes
  runtime behaviour and deserves its own tested step.

## Known and deliberately not fixed

- The capture writer loop spins instead of blocking on the queue — a battery cost over
  four hours ([ADR 0007](decisions/0007-a-capture-that-stops-must-say-so.md)).
- The thermal channel logs status, not headroom. `tdb inspect` reports the histogram,
  so throttling shows up afterwards. Worth doing when the log format is next opened.
- `:app` has no Compose. Phase 8's screens use plain framework views, matching the rest
  of the app and carrying no build risk. Compose arrives when a screen needs it.
- The backdrop letterboxes. The image is shaped by the ground and the view by the
  phone, so a wide circuit in a tall view leaves black bands
  ([ADR 0012](decisions/0012-a-backdrop-is-framed-on-the-track-not-on-the-screen.md)).
  Padding the bounds to a portrait aspect in Mercator would fix it and stay
  cache-stable. Cosmetic; the map is correct as it is.

## Toolchain

`JAVA_HOME` and `PATH` come from `~/.bashrc`, so `./gradlew` works in an interactive
shell. `./tdb` finds a JDK itself, which is why CI calls it. See
[dev-setup.md](dev-setup.md).

JDK 17.0.21 Temurin and Gradle 9.8.2 under `~/.local/opt/`, both checksum-verified.
Android SDK at `~/Android/Sdk` — platform 36, build-tools 36.0.0, platform-tools.

**The Mac needs the same three**; see [dev-setup.md](dev-setup.md). Only the JDK and
the Android SDK are real installs — Gradle comes from the wrapper. Plus the two
gitignored files named under *Now*: `local.properties` and `.mapbox-token`.
