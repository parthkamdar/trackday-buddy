# Status

Updated: 2026-10-28 · Machine: ubuntu · Branch: main

## Now

**Capture is working on real hardware.** A 30-second bench session on the Note 10
produced 33,472 records, clean, no losses: accel and gyro at 500 Hz, mag 100 Hz,
baro 10 Hz, SESSION_START/END markers present. 35 tests and lint green.

**The probe must be re-run outdoors** before its profile is usable — see below.

## Done

- Scope and plan — [00](00-principles.md), [10](10-product-spec.md),
  [11](11-engineering.md), [12](12-working-agreement.md)
- Background research — [01](01-how-they-work.md)–[05](05-rea-playbook.md)
- ADRs [0001](decisions/0001-kotlin-core-over-python-analyser.md),
  [0002](decisions/0002-raw-log-format.md),
  [0003](decisions/0003-live-lap-board.md)
- Repo skeleton: Gradle 9.8.2 wrapper (sha256-pinned), version catalog, four modules
- `:format` — tdblog container, writer, reader, device profile, session manifest
- `:core` — WGS84/ENU geodesy, `Metric` (Known | Suppressed), session summariser
- `:replay` — `tdb inspect` and `tdb synth`
- `:format` — `.tdbtrack` model and a RaceChrono `.rcz` importer. Coordinates in an
  `.rcz` are **decimal minutes × 100,000** (Racelogic's VBOX serial convention, which
  fits given how much RaceChrono interoperates with VBO); bearings are millidegrees,
  widths millimetres, and a bearing of 0 means unset. Two other readings also yield
  valid coordinates and one lands 50 km away, so a test pins the encoding.
- `:replay` — `tdb import-track`; `./tdb` wrapper that finds a JDK and rebuilds the
  CLI on demand, so neither a clean build nor an unconfigured shell breaks the
  documented commands
- `:app` — capability probe, capture service, throwaway capture activity; **builds**,
  debug APK 3.7 MB, lint clean
- CI: JVM job (no SDK) + Android job with lint; Android-free check; degraded-session
  smoke test
- 34 tests + lint, green from a cold build with caches disabled

## In flight

`tracks/aruani-grid.tdbtrack` is imported and has **"New trap"** assigned as the
start/finish — 12.877388, 77.743318, 15 m wide, bearing 271°, one-way. That was Parth's
pick, matching the reasoning that a tuned width and a real bearing beat a 50 m default.
Worth a glance at the map link before the first timed session, since a wrong line gives
plausible lap times measured from the wrong place. The other trap
("New trap (1)", type 3, 50 m, no bearing) stays unclassified.

One thing **unverified**, which matters:

- **The GNSS write path has never been exercised.** The only successful capture so far
  was a bench test indoors, so it contains zero `GnssFix` and zero `GnssMeasurement`
  records. The IMU path is proven at 500 Hz; the GNSS path is only proven as far as the
  probe, which reads the same APIs but writes nothing to a log. A few minutes of static
  capture outdoors closes this, and it needs no bike and no track.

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
| Satellites / C/N0 | 44 seen, max 45.0 dB-Hz |
| Chipset | Broadcom BCM4775 |
| Thermal at idle | status 0, headroom 0.59 → 0.61 |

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

- **Lean angle ±1.5° looks achievable.** 500 Hz gyro is at the top of what doc 03
  assumed, not the bottom. This was the most at-risk target.
- **TDCP velocity is worth building**, since ADR is actually available — doc 03 §2
  treated that as unlikely on a phone.
- **L5 matters at Aruani Grid**, where fences and buildings are close.
- **GNSS at 1 Hz confirms the thesis**: all the dynamics between fixes come from the
  IMU, which is the whole reason for the ESKF.
- The gyro's missing FIFO means a scheduling stall loses samples outright. The writer
  thread must never block, and this is a thing to watch in the phase-6 thermal work.

## Next

1. **Outdoors with the Note 10, in one trip, in this order:**
   a. **Run capability probe** standing still with open sky. Wait for
      `Acquired after Ns` → `Measuring…` → the report. Roughly 1–2 minutes. **The probe
      writes no session log**, so riding during it records nothing.
   b. **Start capture**, *then* ride for a few minutes, then **Stop capture**. This is
      the part that produces a fixture, and moving data is worth far more than
      stationary: speed, heading, lean and real GNSS dynamics all at once.
   Neither step needs daylight.
2. **Re-run the probe outdoors on the Note 10** with the current build. The stored
   profile was captured before `HIGH_SAMPLING_RATE_SENSORS` was declared, so its sensor
   table says 200 Hz when the truth is 500 Hz. The GNSS half is sound; the IMU half is
   not. Then run it on the Pixel 10 for a best-case reference. on the Note 10 and the Pixel 10, 30 s outdoors.
   *This is what makes the accuracy targets in [10](10-product-spec.md) real; they are
   provisional until it runs.* The answers that change plans: raw-measurement rate,
   L1+L5, valid carrier phase, gyro max rate, `SensorDirectChannel`.
3. **Capture fixture #1 at Aruani Grid**, with RaceChrono running alongside. Pull it,
   `tdb inspect` it, commit it under `tests/fixtures/` via LFS with expected results.
   This closes the Phase 0 gate.
4. Then Phase 1: ingest, timestamp alignment, ENU session frame, lap detection against
   a hand-placed line — target ±0.1 s vs RaceChrono on the same ride.

## Blocked / needs a real ride

- Every accuracy gate in [11 §5](11-engineering.md).
- Thermal and battery viability of the Note 10 — a bench probe cannot answer this, only
  a real session at ambient temperature in direct sun.
- All five track definitions. Aruani Grid and Velocity must come from learn-from-a-ride.

## Open questions

- Note 10 vs Pixel 10 as primary. The probe plus fixture #1 decide it on evidence.
- Reference receiver for the [11 §5](11-engineering.md) gates: buy one, or validate
  against RaceChrono plus the internal consistency gates only?
- Whether to recover existing RaceChrono sessions from app storage. Parth's data, his
  call; no build dependency. See [05](05-rea-playbook.md).
- `:app` will need androidx eventually (Compose, phase 9). Keep it out until then —
  right now `:core` is its only dependency and that is worth preserving.
- compileSdk/targetSdk 36 while 37 exists; lint warns about both. Deliberate for now —
  a targetSdk bump changes runtime behaviour and deserves its own tested step, not a
  drive-by. The warnings are left visible rather than suppressed so they do not rot.

## Field notes

- **The Note 10 has no SIM.** This does not affect accuracy — GNSS is receive-only and
  a fix is a fix. What a network buys is A-GNSS: cached ephemeris that cuts time to
  first fix from 30–60 s to a few seconds. The phone has Wi-Fi at home, and that cached
  assistance stays useful for a few hours, so going online before leaving makes
  acquisition at the track quick. We read `GPS_PROVIDER` directly and never the fused
  or network provider, so no Wi-Fi or cell positioning enters the data.
- **Night makes no difference.** GNSS is radio, not optical. Ionospheric delay is
  slightly lower at night and the phone runs cooler. Sky view is what matters.

## Toolchain on this machine (ubuntu)

`./gradlew` needs `JAVA_HOME`, and this machine has none set — the JDK was installed to
`~/.local/opt` without touching any shell profile. `./tdb` works regardless; `./gradlew`
does not until a profile line is added. See [dev-setup.md](dev-setup.md).


JDK 17.0.21 Temurin and Gradle 9.8.2 under `~/.local/opt/` (no sudo, both
checksum-verified). Android SDK at `~/Android/Sdk` — platform 36, build-tools 36.0.0,
platform-tools. `local.properties` points at it and is gitignored.

The Mac needs the same three; see [dev-setup.md](dev-setup.md). Only the JDK and the
Android SDK are real installs — Gradle comes from the wrapper.
