# Status

Updated: 2026-11-02 · Machine: ubuntu · Branch: main · 465 tests green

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

**The first trackday happened on 2026-11-01 and every headline number was wrong.**
The post-mortem is [17-first-trackday-rca.md](17-first-trackday-rca.md) — read it
before changing anything in capture, lap detection or the debrief. In short:

The receiver loses about **70 % of its satellites the moment track riding starts** and
gets them back when the bike stops — 26 satellites and 6 m accuracy stationary, 9
satellites and 24 m riding, in all three sessions. Everything else follows.

**Distance is 30–40 % low and the odometer was right.** RaceChrono's own lap tables
(9.222 / 12.444 / 10.714 km) agree with the trip meter (8.9 / 12.3 / 10.6) to 1–4 %;
we reported 6.60 / 7.66 / 6.67. While riding we measure 29–34 km/h where the truth is
about 52. It does not need RaceChrono's distance to prove: session 2 holds **13 timed
laps of an 812 m circuit**, which is at least 10.6 km, and we recorded 7.64.

**Lap timing produced 3 / 4 / 1 laps against RaceChrono's 6 / 13 / 9**, with times of
1:28, 2:58 and 5:03 against a real lap of about a minute. At 24 m noise on a circuit
that fits in a 168 × 143 m box, a 42 m gate cannot be crossed reliably — and the
re-trigger filter made it worse by deriving the minimum lap length from the crossings
it had already failed to find.

**The app printed all of it as fact**, including a lateral acceleration of 2.65 g.

**Ruled out with evidence** (17 §3): our fix request (two apps on one phone saw
positions a median 2.5–8.2 m apart), the quality filter, and the dropouts. One
correction is recorded there: an earlier claim that speed did not sag under poor signal
came from a test that excluded the fixes in question.

**The open question is how RaceChrono got it right on the same phone at the same
moment.** Three candidates in 17 §4. **B0 is built and on the phone**: log format v3
tags every fix with its provider, capture registers both `GPS_PROVIDER` and
`FUSED_PROVIDER`, and `tdb providers <session>` runs the identical pipeline over each
and prints them side by side
([ADR 0014](decisions/0014-record-two-location-providers-at-once.md)).

**It needs one ride to answer.** Record over a route whose distance you know, then run
`tdb providers`. Candidate 2 is already half-answered: asking `GPS_PROVIDER` for 100 ms
changes nothing — the Note 10 answers at 1 Hz either way.

**Verified:** the provider tag end to end. A bench capture indoors recorded six fused
fixes and zero GNSS fixes, and the tool reported exactly that. **Not verified:** both
streams populated at once, which needs open sky.

### Decisions already taken

- [ADR 0013](decisions/0013-an-observation-is-a-channel-the-receiver-reports.md):
  lateral acceleration leaves `OBSERVATIONS`. ADR 0010's exemption was one metric too
  wide, and that is how 2.65 g reached a rider.
- [ADR 0014](decisions/0014-record-two-location-providers-at-once.md): log v3 records
  both providers, never merged. Also: `hasSpeed()`/`hasBearing()` are checked, and
  `LogWriter.writeGnssFix` has no default provider — it had one for an hour and the
  feature silently measured nothing.
- The three sessions and RaceChrono's exports are **committed as LFS fixtures**, so
  every lap-detection change is judged against the real failure case.

### What the app does today

Record → debrief → map, offline. Two debrief tabs, a page per lap, a satellite backdrop
framed on the track, a 24-item checklist. All of it runs. None of it is trustworthy on
a session like 2026-11-01's, and nothing in it says so — that is A1.

## In flight

**Nothing is half-finished and nothing is uncommitted.** Packets 0001–0003 are merged,
branches deleted, contract tags kept (`packet-0002-base`, `packet-0003-base`). Packet
0001's `REVIEW.md` is superseded by [reviews/phase8-screens.md](reviews/phase8-screens.md).

## Next

The running order is [17 §7](17-first-trackday-rca.md#7-the-roadmap-out). Nothing in
Group A or B needs a trackday; all three sessions are committed fixtures.

**The board in Notion is the source of truth for state and order**
([Roadmap](https://app.notion.com/p/40b8c80ae45380a7a724d11f933b9e02); every item below
carries its Ref there). The list here mirrors it so a session can start without a Notion
round-trip. When one of these lands, move the item on the board as well as editing this
file.

**Group A — stop the app asserting things it cannot know.** A day's work, and it is
the difference between a bad day and a misleading one.

1. **A1 — a session trust verdict.** `SessionTrust` in `:core` from the accuracy, fix
   loss and satellite count already logged. Above the threshold the debrief leads with
   "this session's position data is too poor to time", laps are suppressed rather than
   shown unclean, and the map carries a warning. Session 3 should have hit it.
2. **A3 — lateral acceleration out of `OBSERVATIONS`**, plus a 1.5 g ceiling on every
   acceleration printed ([ADR 0013](decisions/0013-an-observation-is-a-channel-the-receiver-reports.md)).
3. **A2 — `hasSpeed()` / `hasBearing()` guards** in `CaptureService`, `speedKnown` /
   `bearingKnown` through `:format` and `:core`. Log format bump. An absent channel
   must never arrive as `0.0`.
4. **A4 — derive the lap debounce from the track's length**, not from the median gap
   between crossings found. The current rule rejected genuine laps at 857 m and 1069 m
   on an 812 m circuit.
5. **A5 — stop pre-filling the mount field.** All three sessions are labelled "In
   pants pocket" from a stale preference.

**Group B — get a usable velocity at all.** Reordered 2026-11-02: lap timing is
downstream of this, and an algorithm cannot recover distance the input never held.

6. **B0 — ride it.** Built and installed. One ride over a known distance, then
   `tdb providers <session>`. Everything in Group B after this waits on the answer,
   because it might be a different provider rather than a filter.
7. **B1 — phase 2, TDCP velocity.** `tdb inspect` reports the receiver **tracking 43
   satellites per epoch while using 8 in its fix**. Computing velocity from the raw
   measurements bypasses the chipset's collapsed solution. The signal is already in
   every log we have.
8. **B2 — lap detection from path shape**, not an absolute gate: find the lap period by
   correlating the path against itself, so a common position offset cancels.
9. **B3 — a noise-aware gate as the fallback**, widened by the receiver's own reported
   accuracy, so a gate is missed loudly rather than silently.

**Group C — fix the input.** Worth more than B, and cheap.

10. **C1 — one placement session, measured.** Breast pocket vs trouser pocket, leathers
   vs textile, satellite count as the readout. 17 §F1 says riding posture dominates; it
   does not say which part.
11. **C3 — full-session RaceChrono exports** next time. The 121-second ones cannot be
    wired into CI, and the lap tables that resolved 17 §4 exist only as screenshots.

**Still waiting:** sector markers, the progress view, the fixture-completeness CI
test, a braking model in `tdb synth --track`, and
[reviews/phase8-screens.md](reviews/phase8-screens.md).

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
- **No usable RaceChrono session export exists.** The three from 2026-11-01 are in
  `tests/fixtures/reference/` and each stops at 121 s, so phase 10's comparison gate
  still has nothing to run against.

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
