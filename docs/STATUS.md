# Status

Updated: 2026-10-28 · Machine: ubuntu · Branch: main

## Now

**Phase 0, mostly done.** The pure-JVM half is built, tested and verified end to end.
The Android half is written but **has never been compiled** — see In flight.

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
- `:app` — capability probe, capture service, throwaway capture activity *(unbuilt)*
- CI: JVM job (no SDK) + Android job; Android-free check; degraded-session smoke test
- 34 tests, green from a cold build with caches disabled

## In flight

- **`:app` has never compiled.** No Android SDK on this machine — installing it needs
  the SDK licences accepted, which is a consent step for Parth, not something to
  automate. Expect real compile errors on first build, most likely in
  `app/build.gradle.kts` (AGP 9 DSL) and around API-level guards. Everything it depends
  on (`:core`, `:format`) is tested, so failures should be confined to the module.
- Nothing else is half-finished.

## Next

1. **Accept the Android SDK licences and build `:app`** — [dev-setup.md](dev-setup.md)
   has the commands. Fix whatever the first compile turns up.
2. **Run the capability probe** on the Note 10 and the Pixel 10, 30 s outdoors.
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

## Toolchain on this machine (ubuntu)

JDK 17.0.21 Temurin and Gradle 9.8.2 were installed under `~/.local/opt/` (no sudo,
both checksum-verified). Nothing system-wide. The wrapper means only the JDK matters;
see [dev-setup.md](dev-setup.md) for the Mac.
