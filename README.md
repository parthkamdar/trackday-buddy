# trackday-buddy

An Android app that turns a phone in your pocket into honest trackday coaching
for **beginner and intermediate riders**.

No external hardware. No subscription. No cloud. Four metrics done properly instead of
forty done loosely.

**Current state: Phase 0 built.** All four modules compile, the debug APK builds, 34
tests and lint are green. Next is physical: run the capability probe, then capture the
first fixture at Aruani Grid. See [docs/STATUS.md](docs/STATUS.md).

```bash
./gradlew check          # :core, :format, :replay - no Android SDK needed
./tdb help
./gradlew :app:assembleDebug :app:lintDebug   # needs an Android SDK
```

---

## Why

RaceChrono and LapTrophy are well-built **1 Hz GPS line-crossing timers**. They do
essentially no sensor fusion, never touch raw GNSS, barely use the IMU, and must run
causally because they display numbers while you ride. RaceChrono's free tier has **no
data export at all**, so your own sessions are locked inside the app.

A phone has a 200–500 Hz IMU sitting idle next to that GPS, and Android has exposed raw
GNSS measurements since Android 7. Fusing them properly — and smoothing backwards over
the session, which a live app structurally cannot do — turns a 1 Hz phone into something
better than a 25 Hz standalone logger.

That is the whole opportunity: **the signal processing they never attempted**, on data
you own, on hardware you already have.

---

## Scope

| | |
|---|---|
| Platform | Android only |
| Sensors | phone hardware only — no external GNSS, OBD, CAN or BLE |
| Discipline | motorcycle track riding on tarmac |
| Audience | 1st to ~30th trackday |
| Tracks | Indian circuits, plus learn-any-track-from-a-ride |
| Principle | accuracy over quantity — every number carries an uncertainty, or it doesn't ship |

Full text, including what is explicitly deleted from scope:
**[docs/00-principles.md](docs/00-principles.md)** — binding, supersedes everything else.

---

## What v1 measures

The phone rides in the rider's pocket — mounts are not allowed at most Indian trackdays
— so the IMU measures the rider, not the motorcycle, and everything below is
GNSS-derived. There is no live UI: the app records, the rider reads afterwards. What
that buys is processing the session **backwards as well as forwards**, which no
real-time app can do.

Three groups, each with a stated accuracy target and a suppression rule.

- **Timing** — lap and sector times, 10 m micro-sector deltas, theoretical best, and
  **consistency** (σ per lap and per sector). For a beginner, repeatability *is* the
  skill, so we lead with it.
- **Corner speed** — minimum and exit speed per corner, and the headline: **left/right
  asymmetry**. Nearly every developing rider is shy on one side and has no idea. Shown
  as a symmetry diagnostic, never gamified.
- **Braking** — brake point and, more usefully, brake-point *consistency*. Where
  beginners lose most of their time.

What we deliberately do **not** claim: lean angle, braking g, racing line to the metre,
RPM or gear. All of them need either bike attitude or hardware a phone does not have.
The honest list, measured rather than assumed, is
**[docs/13-metrics-feasibility.md](docs/13-metrics-feasibility.md)**.

The product is the **session debrief**: three sentences naming a corner and a specific
change.

> Turn 5 costs you 0.41 s a lap — you start braking 18 m earlier than on your own best
> lap here.

Details: **[docs/10-product-spec.md](docs/10-product-spec.md)**

---

## How it's built

```
:core    pure Kotlin/JVM, zero Android deps — geodesy, TDCP carrier-phase velocity,
         trajectory filter + RTS smoother, track map building, lap detection, corner
         segmentation, metrics
:format  raw log schema (protobuf), .tdbtrack JSON, CSV + VBO export
:replay  JVM CLI — runs :core over recorded sessions. Most development happens here,
         against real rides, with no phone and no bike
:app     Android — raw-only capture service, and a debrief to read afterwards
```

One implementation of the maths, running unchanged on the phone and on the desktop. Every
accuracy claim is a CI test over committed fixture sessions.

Details: **[docs/11-engineering.md](docs/11-engineering.md)**

---

## Documents

**The plan**

| | |
|---|---|
| [00 — Principles](docs/00-principles.md) | binding constraints and what's deleted from scope |
| [10 — Product spec](docs/10-product-spec.md) | v1 metrics, functionality, UX, definition of done |
| [11 — Engineering](docs/11-engineering.md) | modules, pipeline, accuracy gates, build order |
| [12 — Working agreement](docs/12-working-agreement.md) | Ubuntu ⇄ macOS workflow and handoff |
| [Dev setup](docs/dev-setup.md) | toolchain, building, capturing and replaying a session |
| [Decisions](docs/decisions) | ADRs |
| [STATUS](docs/STATUS.md) | where the work is right now |

**Background research** (written before the principles; kept for the analysis)

| | |
|---|---|
| [01 — How RaceChrono and LapTrophy work](docs/01-how-they-work.md) | the pipeline, the lap-detection algorithm, the error budget, the free-tier gating |
| [02 — What a phone can measure](docs/02-metric-catalog.md) | the full catalogue, including things now out of scope |
| [03 — Accuracy playbook](docs/03-accuracy-playbook.md) | the twelve levers; most still apply |
| [04 — Original architecture](docs/04-architecture.md) | superseded by doc 11 |
| [05 — REA playbook](docs/05-rea-playbook.md) | question list for the APK teardown |
