# RESULT — honest integrity, honest method, one Doppler sum

Branch `claude/honest-integrity`, from `main` at `5a9c1c6`. Not merged, not pushed.

## 1. The Pixel's 10 out-of-order timestamps — answered

**What they are.** Every one is on the fix channel. Each is a fix that is in order for its
own provider but stamped earlier than a fix from a *different* provider that was written
before it. On the Pixel: five moments, each putting the GNSS and the GNSS_LEGACY_REQUEST copy
of one fix (same timestamp, same accuracy) behind a FUSED fix stamped 29–92 ms later.
5 × 2 = 10.

**Why exactly 10 in both logs.** Both logs hold *the same five events*, with identical step
sizes (−92 410 183, −30 619 822, −71 073 026, −29 110 385, −45 965 415 ns), at offsets 43.19 s
apart, which is the gap between the two installs' start times. Both apps were recording the
same streams over the same minutes. The probe's extra 46 s had none. It is not a coincidence
and not a start-up transient (the first is 27 s in).

**Why it happens.** `tNanos` is `Location.elapsedRealtimeNanos` — when the fix was valid —
and records are appended when they arrive. Three listeners deliver at different latencies. A
slow GNSS fix arrives after a later-stamped FUSED fix, and the merged channel steps back. On
the Note 10 the direction is the reverse (FUSED arrives behind GNSS).

**Evidence, all 16 committed session fixtures:**

- every backward step in any channel is on the fix channel;
- every one is between two different providers;
- largest is 136 ms (`road-bangalore-pocket-r3`);
- **zero** backward steps, and zero repeated timestamps, within any one provider.

| fixture | cross-provider reorders |
|---|---|
| road-bangalore-pocket-r1/r2/r3-20261106 | 5 / 1 / 63 |
| track-aruani-s2, s4-20261107 | 1, 1 |
| walk-twoapp-pixel-main / probe-20261108 | 10 / 10 |
| every other | 0 |

**What changed.** The writer is right; the check asked for the wrong invariant. The
integrity check now requires order **per provider** (and treats a repeated timestamp within
one provider as a failure, because `SessionIngest` drops those). The merged-stream count is not
hidden: it is `IntegrityReport.crossProviderReorders` plus `maxCrossProviderReorderNanos`.
Reasoning in the KDoc on `IntegrityReport.outOfOrderTimestamps`; pinned by
`FixOrderingFixtureTest` (count per fixture, a ceiling on step size, ingest dropping nothing
per provider on the Pixel logs). The 2026-11-06 README explanation (provider interleave) is
now confirmed, not guessed.

Effect: both Pixel walk logs now read `INTEGRITY clean` and `tdb inspect` exits 0 on them.

**Not done, and not mine:** `tdb inspect` does not print the reorder count, because
`replay/.../SummaryReport.kt` is outside my allowlist. The fields exist; one line under
`renderIntegrity` would show them. Worth doing, so nobody thinks the number vanished.

## 2. SessionDigest's false method note — deleted

- The sentence is gone from `core`. No replacement note: a method sentence is prose that
  goes stale silently, which is how this one happened.
- Instead `SessionDigest.distanceMethod` (`DistanceMethod.CHORD_SUM`) is a fact a caller can
  read. It is a computed property, not a constructor parameter, so no existing constructor call
  (including `app` tests) changes. `SessionDigestTest` pins it to the arithmetic with a fixture
  where chord and Doppler disagree by 1 km, and checks no note names a method.
- `RideReport`'s prefix filter is removed. Its headline label now comes from
  `digest.distanceMethod`. The `replay` test that asserted `core` still emitted the sentence
  now asserts the opposite.
- **The phone's debrief now prints no method at all.** Silence, not a false claim. If the app
  session wants a label, it reads `digest.distanceMethod`. That is `ui/` and not mine.

## 3. One Doppler sum in `core` — built; hand-over for the map session

`PathLength.dopplerDistance(fixes, standstillSpeedMps = STANDSTILL_SPEED_MPS): DopplerDistance`
— distance, sigma (the same formula `tdb ride` already used), the gate it used, and counts of
pairs, gated pairs and pairs with no speed. `0.0` disables the gate.

Where the 6.75 / 6.684 km gap comes from, `road-bangalore-pocket-r3`, GNSS stream (pinned in
`DopplerDistanceFixtureTest`):

| population | gate | km |
|---|---|---|
| every fix record | none | 6.749 ← `tdb map` |
| every fix record | 1.0 m/s | 6.705 |
| `usableFixes` | none | 6.728 |
| `usableFixes` | 1.0 m/s | 6.684 ← `tdb ride` |

So about 44 m is the gate and 21 m is the population. Two choices, not one.

**What `MapSvg` needs to call** to agree with `tdb ride`:

```kotlin
val session = LogReader.open(file).use { SessionIngest.ingest(it.records(), provider) }
val d = PathLength.dopplerDistance(session.usableFixes)
// d.distanceM, d.sigmaM; if d.nonFiniteSpeedPairs > 0, say the figure is short
```

and then delete `dopplerPathLengthM`. If the map deliberately wants every record and no gate,
it should still call this function, with `session.fixes` and `standstillSpeedMps = 0.0`, and
say so on the label. `session.fixes` is every record of that provider, because ingest drops
none for order (now pinned).

`replay/.../Distances.kt` (not mine) still sums Doppler steps itself. A new `RideReportTest`
pins it equal to `dopplerDistance` (value and sigma), so it cannot drift. Moving it onto the
core function is a three-line change for whoever owns it. `Providers.kt` and `Doppler.kt` also
sum `dopplerBetween` by hand. Not mine either.

## Found, belongs to someone else

- **`core/.../metric/MetricValidation.kt` ~line 80** (KDoc, not rider-facing) says the same
  false thing: *"You rode 23.4 km" is the receiver's own Doppler channel integrated*, and
  *Distance… and mean speed are the Doppler speed channel, integrated*. Distance and mean speed
  are the chord sum. It is the argument for why these are observations (ADR 0013), so the fix
  needs care, not just a word swap. Outside my allowlist (`core/metric`).
- **"Pixel fixes at 2.13 Hz"** (STATUS, and I expect ADR 0021) is the *merged* rate across
  three providers. Per provider (`tdb providers`): GNSS 1.00 Hz, legacy 1.00 Hz, FUSED 1.23 Hz.
  GNSS and legacy share timestamps and count as one epoch, so the merged 2.1 Hz is roughly GNSS
  plus FUSED. The receiver does not deliver fixes at 2.13 Hz. Same with the 46 % jitter on
  `gnss_fix` in `tdb inspect`. The cause is `GnssObservations.medianFixRateHz` and the
  `gnss_fix` channel stats, which run over the merged stream (`SessionSummarizer`, my file). I
  did not change them because that is outside the three defects I was given, and the label
  that prints it is in `SummaryReport`. Docs session: worth correcting before anyone compares
  fix rates across phones.
- **`tests/fixtures/sessions/README.md`**: its 2026-11-06 provider-interleave explanation can
  now say "confirmed 2026-11-13, see `FixOrderingFixtureTest`". Not mine.
- **STATUS defect rows** for SessionDigest:243, the Pixel integrity failure, and the MapSvg
  Doppler path change state once this merges. The MapSvg row stays open until the map session
  adopts the function.

## What I could not establish or guessed

- **Why the Pixel delivers GNSS fixes later than FUSED ones** stamped after them (latency
  inside the framework, or listener scheduling). Measured, not explained. It does not matter
  for correctness: per-provider order holds either way.
- **The 136 ms ceiling** in `FixOrderingFixtureTest` is the largest step measured, not a
  physical bound. A future fixture with a larger cross-provider step fails that assertion on
  purpose, so someone looks. It is not an integrity rule. A provider whose clock ran seconds
  away from the others would show only in `maxCrossProviderReorderNanos`.
- **Integrating Doppler across rejected-fix holes**: on the Pixel walk the usable population
  integrates further than every record does (0.734 against 0.689 km ungated), because a
  trapezoid spans the dropped fix's time. I documented it and did not cap it, because nothing
  measured says where a cap belongs. Needs a decision before Doppler is quoted as a distance.
- Nothing here was run on a phone. `CaptureService.kt` and `RecordQueue.kt` were read, not
  changed: the writer records the fix's own time and appends in arrival order, which is the
  faithful raw behaviour.

## Gate

`./gradlew --rerun-tasks :core:test :format:test :replay:test :app:testDebugUnitTest checkNoAndroidAll`:
BUILD SUCCESSFUL, 42 of 42 tasks executed, counts read from the JUnit XML.

**653 tests, 0 failures, 0 skipped** — core 413, format 88, replay 96, app 56. `main` is 640.

The +13:
- core +11: `FixOrderingFixtureTest` 3, `SessionSummarizerTest` +3 (cross-provider reorder
  is clean; a step back within one provider fails; a repeated timestamp within one provider
  fails), `SessionDigestTest` +4 (method named, gate parameter, sigma, missing speed),
  `DopplerDistanceFixtureTest` 1.
- replay +2: the "core still emits the note" test was replaced by its opposite (net 0), and
  two were added: the headline label comes from `distanceMethod`, and `Distances` equals the
  core Doppler sum.
