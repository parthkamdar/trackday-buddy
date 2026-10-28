# 11 — Engineering

Subordinate to [00-principles.md](00-principles.md). This supersedes the stack section
of [04-architecture.md](04-architecture.md), which assumed a Python desktop analyser
written before P1 and P5 existed.

---

## 1. The decision that shapes everything

**The processing core is one Kotlin library that runs unchanged on the phone and on the
desktop.**

The original plan was a thin Android logger plus a fat Python analyser. P1 and P5 kill
it: the rider must get their debrief in the paddock, on the phone, with no laptop. But
we still need the thing Python was for — the ability to iterate on the maths a hundred
times against a recorded session without going to a track.

The resolution is a **pure-JVM core with a desktop replay harness**:

```
            ┌─────────────────────────────────────────┐
            │  :core   pure Kotlin/JVM, zero Android  │
            │  geo · gnss · track · laps · corners    │
            │  · metrics · debrief                    │
            └────────────┬───────────────┬────────────┘
                         │               │
          ┌──────────────▼──────┐   ┌────▼──────────────────────┐
          │ :app  (Android)     │   │ :replay  (JVM CLI)        │
          │ capture · UI        │   │ run core over fixtures,   │
          │ on-device debrief   │   │ emit metrics + plots, CI  │
          └─────────────────────┘   └───────────────────────────┘
```

What this buys:

- **One implementation of the maths** (derived rule 2). No research-code/app drift.
- Filter development happens in a JVM test loop measured in seconds, against real
  recorded rides, with no emulator and no bike.
- Every accuracy claim is a unit test, and CI runs it on every commit.
- If iOS ever happens, `:core` is already Android-free — a Kotlin Multiplatform move,
  not a rewrite.

Python stays available in `notebooks/` for exploration and plotting. **No logic that
ships is ever written in Python.** Anything learned in a notebook is ported to `:core`
with a test before it counts.

---

## 2. Modules

| Module | Type | Contains |
|---|---|---|
| `:core` | Kotlin/JVM library, no Android deps | ENU geodesy, TDCP velocity, trajectory filter + RTS smoother, track model and map building, map-view geometry (projection and timing-line placement, shared by the phone's canvas and the harness's SVG), lap/sector/micro-sector detection, corner segmentation, metric computation, debrief ranking |
| `:format` | Kotlin/JVM | the raw log schema (protobuf), reader/writer, `.tdbtrack` JSON, CSV and VBO export |
| `:replay` | Kotlin/JVM CLI | runs `:core` over a recorded session, prints metrics, writes plots, used by tests and by us |
| `:app` | Android | sensor capture service, UI (Compose), Room catalogue, calls `:core` for the debrief |

`:core` and `:format` must never gain an Android dependency. A CI check enforces this —
it is the single most important structural rule in the repo.

---

## 3. Capture (`:app`)

- **Clock:** `SystemClock.elapsedRealtimeNanos()` is the only clock. `SensorEvent
  .timestamp` and `Location.getElapsedRealtimeNanos()` are both expressible in it.
  Wall-clock time is recorded once per session, as metadata, and never used for
  arithmetic.
- **GNSS:** `LocationManager` for fixes at the fastest available rate, plus
  `GnssMeasurementsEvent`. On Android 12+ use `GnssMeasurementRequest.Builder` with full
  tracking enabled and `intervalMillis = 0`. Log raw measurements and the chipset's own
  fix; the pipeline decides later which to trust.
- **IMU:** accelerometer and gyroscope at the fastest rate the device supports, via
  `SensorDirectChannel` where available (hardware FIFO, shared memory, low jitter), else
  `SENSOR_DELAY_FASTEST` with batching. Barometer and magnetometer at their natural rate.
- **Threading:** capture callbacks on a dedicated `HandlerThread`; a lock-free ring
  buffer; a single writer thread doing sequential appends. Any ring-buffer overrun is a
  hard, logged, surfaced error — never a silent drop (non-functional requirement).
- **Log format:** length-prefixed protobuf records, one file per session, plus a JSON
  manifest (device, sensor inventory, rates, app version, track id, calibration). Every
  record carries its sensor id and raw timestamp, **uncorrected**. Protobuf because we
  need schema evolution: a v1 session must still be readable by v3 code.
- **Durability:** append-and-flush at a bounded interval so a crash loses at most a
  second. The reader tolerates a truncated final record.
- **Thermal and power:** no screen, no analysis, no video, no network during capture.
  Register a thermal listener and record thermal status into the log, so we can prove
  whether throttling affected a session instead of guessing.

---

## 3.1 Device profiles

Two target devices, and the pipeline must be explicit about which it is reading.

| | Galaxy Note 10 (primary) | Pixel 10 (fallback) |
|---|---|---|
| Role | the spare phone that actually rides in the pocket | backup, and the better-case reference |
| Android | 12, API 31 — `setFullTracking` yes, `setIntervalMillis` **no** (that is API 33) | current |
| GNSS | **measured:** raw measurements yes, full tracking accepted, 1.0 Hz; dual-band L1 (1575.42) + L5 (1176.45); **carrier phase (ADR) available**; GPS/GLONASS/Galileo/BeiDou/QZSS; 44 sats, max C/N0 45 dB-Hz; Broadcom BCM4775 | not yet probed |
| IMU | **measured:** accel and gyro **500 Hz** (2000 µs); mag 100 Hz; baro 10 Hz | not yet probed |
| Caveats | gyro has **no FIFO** (`fifoMaxEventCount = 0`) so there is no hardware buffer to absorb a scheduling stall; **no `SensorDirectChannel`** on any sensor, so that phase-6 idea is off the table here | — |
| Known risks | 2019 hardware: degraded battery, weaker thermal headroom in 40 °C sun | none significant |

Measured on 2026-10-28. Two notes that matter more than the numbers:

- **The IMU rate depends on a permission.** Android 12+ clamps the `minDelay` it reports
  to 5000 µs unless the app holds `HIGH_SAMPLING_RATE_SENSORS`. The first probe ran
  without it and reported 200 Hz for a 500 Hz IMU — silently, with no error. The profile
  now records whether the permission was held, and a profile without it is not to be
  trusted.
- **GNSS stays at 1 Hz even with full tracking accepted.** There is no free high-rate
  mode to find here. With the phone in the rider's pocket the IMU cannot fill the gaps
  either — its orientation relative to the bike is unknown ([ADR 0004](decisions/0004-no-live-ui-body-carried-phone.md)) —
  so what bridges one fix to the next is carrier-phase velocity and a backward smoother,
  not inertial propagation.

Nothing above is assumed in code. **A device capability probe is the first thing built**
and it is a shipped diagnostic, not a one-off script: raw GNSS measurement availability
and actual rate, carrier-phase (ADR) availability, constellations and bands, duty-cycling
behaviour with and without full tracking, IMU maximum rate and jitter,
`SensorDirectChannel` support, barometer presence, thermal headroom under load.

Its output is a **device profile** committed alongside each fixture, and the pipeline
reads it rather than guessing. Two consequences that matter:

- **Per-device sensor latency offsets** are calibrated and stored per profile. The Note
  10 and the Pixel 10 will not report timestamps the same way, and a 20 ms error is 0.8 m
  of position error through the filter.
- **Accuracy targets in [10-product-spec.md](10-product-spec.md) are provisional until
  the probe runs on the Note 10.** If it turns out to be single-band with aggressive duty
  cycling, the targets get revised down in writing before any code depends on them. We do
  not quietly miss a published target.

The Note 10's age is a real product risk, not a detail: a phone that thermally throttles
or dies 15 minutes into a session fails completely regardless of the maths. Thermal
status is logged during capture specifically so we can prove whether a session was
affected.

## 4. Processing (`:core`)

Fixed, ordered pipeline. Each stage is independently testable and each writes its output
so a later stage can be re-run without redoing the earlier ones.

```
 raw log
   └─▶ 1. ingest + timestamp alignment      (per-sensor latency offsets, monotonic sort)
   └─▶ 2. ENU projection                    (one origin per session, metres from here on)
   └─▶ 3. GNSS solution selection           (Doppler velocity primary; raw/TDCP when available;
                                             C/N0 and L5 weighting; multipath rejection)
   └─▶ 4. (removed — mounting estimation)   the phone rides in the rider's pocket, so there
                                             is no phone→bike rotation to solve: it changes
                                             continuously.  See ADR 0004.
   └─▶ 5. trajectory filter forward         (position/velocity/clock from GNSS; no IMU
                                             attitude, so no inertial propagation; baro for
                                             the vertical channel)
   └─▶ 6. RTS smoother backward             (the offline advantage — halves error, removes lag)
   └─▶ 7. track map build / registration    (average own laps → centreline; per-lap bias removal)
   └─▶ 8. (s, n) projection                 (track-relative frame)
   └─▶ 9. lap + sector + micro-sector times (zero-crossing solved on the continuous state)
   └─▶ 10. corner segmentation              (curvature from the map; phases from the state)
   └─▶ 11. metrics table                    (corner × lap × phase)
   └─▶ 12. debrief ranking                  (time cost × confidence → three sentences)
```

**There is no live mode.** Every session runs the whole pipeline, offline, after the
fact ([ADR 0004](decisions/0004-no-live-ui-body-carried-phone.md)). That is a
simplification — one entry point, one code path, no consistency problem between a live
number and a debrief number — and it is also where the accuracy comes from, since stage
6 is only possible when the whole session is already recorded.

Every stage output carries covariance or an explicit confidence. Stage 12 will not emit
a finding whose confidence is below threshold (P4).

---

## 5. Accuracy gates

Per P4, every accuracy claim is an executable test. These run in CI over fixture
sessions on every commit. A regression here fails the build.

| Gate | Criterion |
|---|---|
| **Determinism** | identical input → bit-identical output, across JVM and Android, across runs |
| **Lap-time stability** | re-processing a session with the input window shifted by ±N samples changes any lap time by < 10 ms |
| **Closed-loop drift** | the smoothed trajectory for one lap returns to its start within 5 m |
| **Speed integration** | distance from integrating the speed trace over a lap matches the mapped lap length within 0.5 % |
| **Reference agreement** | lap times vs a reference receiver on the same session: consistent offset, σ < 30 ms |
| **Competitive baseline** | lap times vs RaceChrono on the same session: consistent offset, σ < 50 ms |
| **Suppression honesty** | on a deliberately degraded fixture (GNSS gaps injected), affected metrics are suppressed rather than reported |
| **No-Android check** | `:core` and `:format` have zero Android dependencies |
| **Golden regression** | full metrics table over each fixture matches a committed golden file |

The reference receiver is a development test instrument only (P2).

### Fixtures

Real recorded rides, committed via Git LFS under `tests/fixtures/`. Target set:

- one clean full session at Aruani Grid (short track, 25+ laps), with simultaneous
  RaceChrono data
- one clean session at a full circuit (MMRT or Kari), to prove the parameters really are
  scale-derived and not tuned to a kart track
- one session with deliberate GNSS degradation (pit buildings, a bridge, a phone in a bag)
- one short session on an unknown loop, for learn-from-a-ride
- one interrupted/truncated session, for crash recovery
- one hot-weather session with recorded thermal throttling

A fixture is not just data — each one is committed with its expected results.

---

## 6. Conventions

- **Kotlin**, JDK 17, Gradle with the wrapper and a version catalog (`libs.versions.toml`).
  Identical builds on Ubuntu and macOS; nobody installs anything by hand beyond a JDK
  and the Android SDK.
- **Units in names.** `speedMps`, `leanDeg`, `brakePointM`, `tNanos`. No bare `speed`.
  Unit confusion is the most common source of silent wrongness in this domain.
- **SI internally, rider units at the edge.** km/h and degrees only in the UI layer.
- **All geometry in ENU metres.** Latitude/longitude exist only at ingest and export.
  No trigonometry on degrees, ever.
- **Immutable data classes** through the pipeline; no mutable shared state in `:core`.
- **Errors are values.** A metric is `Value(x, uncertainty)` or `Suppressed(reason)`.
  There is no third option and no nullable-double-meaning-unknown.
- **Tests:** JUnit 5, golden files for pipeline stages, property tests for the geometry.
- **CI:** GitHub Actions — `:core` + `:format` tests, replay regression over fixtures,
  the no-Android check, lint, and an `:app` assemble. Must pass identically on both
  machines.

---

## 7. Build order

Each phase ends with something testable and a committed fixture.

| Phase | Deliverable | Gate |
|---|---|---|
| **0** | Device capability probe; repo skeleton, modules, CI, log schema, `:replay` CLI, and a throwaway capture activity that writes a real raw log | probe run on both phones; a real ride at Aruani Grid recorded and replayed end-to-end |
| **1** | Ingest, ENU, GNSS selection, lap detection against a hand-placed line | lap times within ±0.1 s of RaceChrono on the same ride |
| **2** | TDCP carrier-phase velocity + forward filter + RTS smoother | closed-loop drift and speed-integration gates pass; smoothed speed beats raw Doppler on the same fixture |
| **3** | Map building, `(s,n)`, auto sectors, micro-sector delta | lap-time stability gate; delta trace is smooth and reproducible |
| **4** | Corner segmentation + metrics table (Groups A–C) | golden regression over all fixtures |
| **5** | Debrief ranking → Layer 1 and 2 | findings are stable across re-runs and across adjacent sessions |
| **6** | Capture service hardened: thermal, battery, integrity, crash safety | non-functional requirements measured over a full four-hour trackday |
| **7** | Track management: learn-from-a-ride, `.tdbtrack` import/export, five bundled tracks | a kart loop we have never seen is learned in 3 laps, with a sane auto-derived trap width and sectors |
| **8** | UI: debrief Layers 1–3, **the map view ([10 §2.6](10-product-spec.md))**, progress view, CSV + VBO export | v1 definition of done; a start/finish line can be dragged onto a learned outline and every past session at that venue re-times against it |
| **9** | Group D line scatter, if it validates at all | corner line scatter reproducible across sessions, else dropped to v1.1 |

Phases 1–5 are desktop work against recorded data. The phone is only needed to capture
fixtures. That is the whole point of the replay harness.

---

## 8. Repo layout

```
trackday-buddy/
├── CLAUDE.md                  # context for Claude Code on either machine
├── README.md
├── docs/
│   ├── 00-principles.md       # binding
│   ├── 01..05-*.md            # background research (pre-constraints)
│   ├── 10-product-spec.md
│   ├── 11-engineering.md      # this file
│   ├── 12-working-agreement.md
│   ├── STATUS.md              # living: where we are, what's next
│   └── decisions/             # ADRs, NNNN-title.md
├── core/                      # :core
├── format/                    # :format
├── replay/                    # :replay
├── app/                       # :app
├── tracks/                    # bundled .tdbtrack files
├── tests/fixtures/            # recorded sessions (Git LFS) + expected results
├── notebooks/                 # exploration only, never load-bearing
├── gradle/libs.versions.toml
└── .github/workflows/
```
