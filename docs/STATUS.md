# Status

Updated: 2026-10-28 · Machine: ubuntu · Branch: main

## Now

**Phase 0 complete on the build side.** All four modules compile; `:app` produces a
debug APK; 34 tests and lint are green from a cold build. What remains is physical:
run the probe on both phones, then capture fixture #1.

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
- `:app` — capability probe, capture service, throwaway capture activity; **builds**,
  debug APK 3.7 MB, lint clean
- CI: JVM job (no SDK) + Android job with lint; Android-free check; degraded-session
  smoke test
- 34 tests + lint, green from a cold build with caches disabled

## In flight

Nothing. The tree is clean and everything committed builds.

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
6. **The probe would have lied on a cold start.** It measured for a fixed 30 s from
   launch, but a cold GNSS acquisition outdoors routinely takes 30–60 s — so it would
   have reported "no raw measurements, single band, no carrier phase" about a perfectly
   capable phone, and the accuracy targets would have been revised down against a
   phantom. Now two-phase: wait to acquire (up to 120 s), *then* measure for 30 s. Time
   to first fix is reported separately, and if acquisition never happens the rates come
   back null with a loud "NEVER ACQUIRED" rather than zero.

## Next

1. **Install the debug APK and run the capability probe**, outdoors, on both phones.
   Expect: acquiring… → acquired after Ns → measuring 30 s → report. If it says
   NEVER ACQUIRED, the profile is void — move somewhere with open sky and re-run. on the Note 10 and the Pixel 10, 30 s outdoors.
   *This is what makes the accuracy targets in [10](10-product-spec.md) real; they are
   provisional until it runs.* The answers that change plans: raw-measurement rate,
   L1+L5, valid carrier phase, gyro max rate, `SensorDirectChannel`.
2. **Capture fixture #1 at Aruani Grid**, with RaceChrono running alongside. Pull it,
   `tdb inspect` it, commit it under `tests/fixtures/` via LFS with expected results.
   This closes the Phase 0 gate.
3. Then Phase 1: ingest, timestamp alignment, ENU session frame, lap detection against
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

## Toolchain on this machine (ubuntu)

JDK 17.0.21 Temurin and Gradle 9.8.2 under `~/.local/opt/` (no sudo, both
checksum-verified). Android SDK at `~/Android/Sdk` — platform 36, build-tools 36.0.0,
platform-tools. `local.properties` points at it and is gitignored.

The Mac needs the same three; see [dev-setup.md](dev-setup.md). Only the JDK and the
Android SDK are real installs — Gradle comes from the wrapper.
