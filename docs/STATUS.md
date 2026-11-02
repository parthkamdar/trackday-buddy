# Status

Updated: 2026-11-02 · Machine: ubuntu · Branch: main · 505 tests green
`main` is **8 commits ahead of `origin/main` and nothing is pushed.**

**This file is where the work is right now, and nothing else.** History is in
`git log`. Measurements are in [16-what-we-measured.md](16-what-we-measured.md).
Decisions are in [decisions/](decisions/). Keep this under ~200 lines: a handoff
nobody reads to the end is not a handoff.

---

## The product, in one read

*The one place in `docs/` that carries product context rather than engineering. The
fuller version — the brief, users, PRDs, competitive analysis, UX flows, the v1
definition of done — is in Notion under
[Track-buddy](https://app.notion.com/p/4078c80ae45380749e59ea407d43779b). An agent
should not need Notion to start work.*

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

**Group A and D landed on 2026-11-02.** The app no longer asserts what it cannot know.
**Lap detection at Aruani is still broken, and the cause is not what the post-mortem
said it was.**

**The correction that matters.** [17 §F3](17-first-trackday-rca.md) blamed the lap
debounce for throwing away genuine crossings. **It did not.** Every candidate crossing
is pinned in `AruaniLapDebounceTest`; the rejected gaps are 135 m, 357 m / 230 m and
346 m against a measured lap of about 500 m, so none of them is a lap, and the new 404 m
floor rejects the same three. Lowering the floor recovers nothing. The cause is **F2**:
across three sessions holding **28 ridden laps the gate test produced 5 / 7 / 3
candidate crossings at all.** The gate is not being crossed, so there was nothing for
the debounce to discard. **A4 fixed a real defect and did not fix lap detection**
([ADR 0015](decisions/0015-the-lap-debounce-comes-from-the-track.md)).

**What the trackday showed.** Full post-mortem in
[17](17-first-trackday-rca.md) — read it before changing anything in capture, lap
detection or the debrief.

- The receiver loses about **70 % of its satellites the moment track riding starts** and
  gets them back when the bike stops: 26 satellites and 6 m accuracy stationary, 9 and
  24 m riding, in all three sessions. Everything else follows.
- **Distance is 30–40 % low and the odometer was right.** RaceChrono's lap tables
  (9.222 / 12.444 / 10.714 km) agree with the trip meter (8.9 / 12.3 / 10.6) to 1–4 %;
  we reported 6.60 / 7.66 / 6.67. While riding we measure 29–34 km/h where the truth is
  about 52. Session 2 alone holds 13 timed laps of an 812 m circuit — at least 10.6 km,
  against our 7.64 — so it does not need RaceChrono's distance to prove.
- **Laps: 3 / 4 / 1 against RaceChrono's 6 / 13 / 9**, with times of 1:28, 2:58 and 5:03
  against a real lap of about a minute.
- **The app printed all of it as fact**, including a lateral acceleration of 2.65 g.

**Ruled out with evidence** (17 §3): our fix request (two apps on one phone saw positions
a median 2.5–8.2 m apart), the quality filter, and the dropouts. Two corrections are
recorded in 17: the speed-attenuation claim in §3, and F3 above.

**The open question is how RaceChrono got it right on the same phone at the same
moment.** Three candidates in 17 §4. **B0 is built and on the phone** — log v3 tags every
fix with its provider, capture registers both `GPS_PROVIDER` and `FUSED_PROVIDER`, and
`tdb providers <session>` runs the identical pipeline over each
([ADR 0014](decisions/0014-record-two-location-providers-at-once.md)). Candidate 2 is
already half-answered: asking `GPS_PROVIDER` for 100 ms changes nothing, because the Note
10 answers at 1 Hz either way. **It needs one ride over a known distance to answer.**

**Verified:** the provider tag end to end, on a bench capture that recorded six fused and
zero GNSS fixes. **Not verified:** both streams populated at once, which needs open sky.

### Decisions already taken

ADRs 0013–0016, in [decisions/](decisions/); one line each on the Notion
[Decisions](https://app.notion.com/p/40b8c80ae4538151a494d02525a4b683) page. The two that
change how you read the code: **0016** — `SessionDigest` never called
`MetricValidation.gate`, so 0010 and 0013 were decorative until it did; **0014** —
`LogWriter.writeGnssFix` had a default provider for an hour and the feature silently
measured nothing.

The three sessions and RaceChrono's exports are **committed as LFS fixtures**, so every
lap-detection change is judged against the real failure case.

### What the app does today

Record → debrief → map, offline. Two debrief tabs, a page per lap, a satellite backdrop
framed on the track, a 24-item checklist. **A session now opens with how far it may be
believed**: Aruani S3 comes back untimeable and its laps are suppressed outright, while
the clean road fixture is unaffected. Nothing printed can exceed 1.5 g.

## Done

Landed 2026-11-02, on `main`, **unpushed**. `git log --oneline origin/main..main` has all
eight commits.

| Ref | What | Where |
|---|---|---|
| A1 | `SessionTrust` — a session says how far it may be believed before anything else; above the thresholds laps are suppressed, not shown unclean | `core/session/SessionTrust.kt`, ADR 0016 |
| A2 | `hasSpeed()` / `hasBearing()` checked; an absent channel reaches `:core` as `NaN`, not `0.0`. Shipped earlier, in `1958005` | `CaptureService`, ADR 0014 |
| A3 | Lateral acceleration out of `OBSERVATIONS`, and a 1.5 g ceiling on every acceleration printed | `MetricValidation`, `SessionDigest`, ADR 0016 |
| A4 | The lap re-trigger floor comes from `TrackFrame.lengthM`. **Does not fix lap detection** — see *Now* | `LapDetector`, ADR 0015 |
| A5 | The mount field is a deliberate choice every session, never pre-filled | `MainActivity` |
| D1 | Backdrop zoom capped at 17, where Mapbox's Aruani imagery actually ends | `core/map/MercatorView.kt` |

Also: `docs/16` corrected — it claimed we never read the fused or network provider, which
stopped being true with ADR 0014, and its second half was never measured at all.

## In flight

**Nothing is half-finished and nothing is uncommitted**, but nothing is pushed either.
Packets 0001–0003 are merged, branches deleted, contract tags kept
(`packet-0002-base`, `packet-0003-base`). Packet 0001's `REVIEW.md` is superseded by
[reviews/phase8-screens.md](reviews/phase8-screens.md).

## Next

The running order is [17 §7](17-first-trackday-rca.md#7-the-roadmap-out). Nothing in
Group A or B needs a trackday; all three sessions are committed fixtures.

**The board in Notion is the source of truth for state and order**
([Roadmap](https://app.notion.com/p/40b8c80ae45380a7a724d11f933b9e02); every item below
carries its Ref there). The list here mirrors it so a session can start without a Notion
round-trip. When one of these lands, move the item on the board as well as editing this
file.

**Group A and D are done** — see *Done* above. What is left, in order. One line each;
the board carries the why and the where.

1. **B0 — ride it.** Built and installed. One ride over a known distance, then
   `tdb providers`. Everything after it waits on the answer, because the fix might be a
   different provider rather than a filter.
2. **B1 — phase 2, TDCP velocity.** The receiver tracks **43 satellites per epoch while
   using 8 in its fix**, so computing velocity ourselves bypasses the collapsed
   solution. The signal is in every log we already have.
3. **B2 — lap detection from path shape**, by correlating the path against itself so a
   common offset cancels. **This is the fix for the lap counts, not A4** — see *Now*.
4. **B3 — a noise-aware gate as the fallback**, widened by the receiver's own reported
   accuracy, so a gate is missed loudly rather than silently.
5. **C2 — a known-distance run.** Ten minutes, and it pairs with B0's ride. It is what
   lets `DISTANCE_RIDDEN` become the first validated metric.
6. **C1 — one placement session, measured.** Breast vs trouser pocket, leathers vs
   textile, satellite count as the readout. 17 §F1 says posture dominates, not which part.
7. **C3 — full-session RaceChrono exports** next time; the 121-second ones test nothing.
8. **D2 — confirm Aruani's day layout is the 812 m OSM loop.** New: the fresh RaceChrono
   export holds **two traps and no track geometry at all**, so the layout seen in
   RaceChrono is the ridden trace, not a stored centreline. Ours is OSM way 956134919.
   Nothing is importable from the `.rcz`.

**Still waiting:** sector markers, the progress view, the fixture-completeness CI
test, a braking model in `tdb synth --track`, and
[reviews/phase8-screens.md](reviews/phase8-screens.md).

## Blocked

Item by item, the board's *Blocked* column and its *Needs* values. What none of them can
say in a cell:

- **Only one accuracy gate of nine is truly blocked** — *reference agreement*, on a
  receiver we do not own. The other eight need no trackday
  ([11 §5](11-engineering.md)); STATUS used to list all nine as blocked and that cost
  build time.
- **No usable RaceChrono session export exists.** The three from 2026-11-01 are in
  `tests/fixtures/reference/` and each stops at 121 s, so phase 10's comparison gate has
  nothing to run against and nothing can be wired in from the screenshots that replaced
  them.

## Open questions

- **Note 10 vs Pixel 10 as primary, and it now leans Pixel.** The spare-that-can-be-
  risked argument died with the mount ([ADR 0004](decisions/0004-no-live-ui-body-carried-phone.md)).
  Every number in [16](16-what-we-measured.md) is a Note 10 number, so switching means
  re-running the probe and re-deriving the targets.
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
- The backdrop letterboxes: the image is shaped by the ground and the view by the phone
  ([ADR 0012](decisions/0012-a-backdrop-is-framed-on-the-track-not-on-the-screen.md)).
  Padding the bounds to a portrait aspect in Mercator would fix it, cache-stably.
  Cosmetic; the map is correct as it is.

## Toolchain

All of it in [dev-setup.md](dev-setup.md): JDK 17.0.21 Temurin and Gradle 9.8.2 under
`~/.local/opt/`, Android SDK at `~/Android/Sdk` (platform 36, build-tools 36.0.0).
`JAVA_HOME` and `PATH` come from `~/.bashrc`, so `./gradlew` works in an interactive
shell; `./tdb` finds a JDK itself, which is why CI calls it.

**The Mac needs the JDK and the Android SDK** — Gradle comes from the wrapper — plus the
two gitignored files: `local.properties` and `.mapbox-token`.
