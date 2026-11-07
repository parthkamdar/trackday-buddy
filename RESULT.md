# Raw-Doppler velocity: what was built and what it establishes

Branch `claude/doppler-velocity-1588a6`, two commits on top of `integration/pre-ride`
(`a80502c`). Nothing merged to `main`, nothing pushed.

```
c30a4b4  Compute our own velocity from raw Doppler          (:core, 58 new tests)
7fdeabf  Add tdb doppler, and run it over the Aruani day    (:replay + ephemeris fixture)
```

**The gate is green with all four modules present.**

```
export JAVA_HOME="$HOME/.local/opt/jdk-17.0.21+9"
./gradlew :core:test :format:test :replay:test :app:testDebugUnitTest checkNoAndroidAll
```

`BUILD SUCCESSFUL`, 611 tests, **0 skipped, 0 failures** — `:core` 394, `:format` 88,
`:replay` 73, `:app` 56. `checkNoAndroidAll` covers `:core`, `:format`, `:replay`.

---

## 1. The headline

Two numbers out of the Aruani day. The first says the code is right; the second says
what it found.

### The solve agrees with the receiver's own clock, which nothing in it ever reads

The fourth unknown of the solve is the receiver's clock drift. `:core` never touches
`GnssClock.driftNanosPerSecond` — the drift is estimated from pseudorange rates and
ephemeris alone. The receiver computed its own, independently, and wrote it into the log.

| | s1 | s2 | s3 |
|---|---|---|---|
| solved drift, median m/s | -388.27 | -388.74 | -382.68 |
| receiver's own, `c x drift` | -388.53 | -387.93 | -381.94 |
| disagreement | **0.26** | **0.81** | **0.74** |

0.07–0.2 % out of about 385 m/s. That single comparison checks the whole chain at once:
absolute GPS time from `fullBiasNanos`, the 10-bit week unrolling, the orbit model, the
satellite velocity, the line-of-sight vector, the sign convention of
`pseudorangeRateMps`, and the least squares. Any of them wrong moves this by far more.
`AruaniDopplerClosureTest` asserts it in CI.

Supporting it: the **normalised residual RMS** median is 0.589 / 0.562 / 0.541. Near one
means the model closes to within the receiver's own stated Doppler accuracies. If the
satellite velocity were wrong by even 1 m/s the residuals would be at that scale and this
would be enormous.

### Raw Doppler reads 19–20 % above the vendor chord, consistently

Over the intervals the solve covers, measured interval by interval so the three figures
cover the same riding:

| | s1 | s2 | s3 |
|---|---|---|---|
| epochs solved | 431 / 1042 (41.4 %) | 216 / 1074 (20.1 %) | 224 / 929 (24.1 %) |
| seconds covered | 251 of 1041 | 97 of 1071 | 120 of 926 |
| raw Doppler / vendor chord | **1.190** | **1.203** | **1.194** |
| raw Doppler / vendor Doppler | 1.355 | 1.492 | 1.470 |
| median speed ratio while moving | 1.198 | 1.251 | 1.295 |

Three independent sessions, agreeing within 1.1 %. `docs/17` measured the vendor
trajectory at 63–84 % of true distance; 1 / 0.84 = 1.19, so an uplift of this size is the
right order to close the gap `docs/17` opened.

**Read this with its caveat.** Only 20–41 % of epochs solved, and they are *not* a random
sample — an epoch solves when enough satellites report a real Doppler uncertainty.
Pairing the distances interval by interval controls for time but not for that selection.
This points somewhere; it is not a measurement of the ride. The command refuses to divide
a whole-session distance by a partial one, because that ratio would measure how many
epochs solved and nothing about distance.

---

## 2. Two things measured along the way that change the plan

### Half to two thirds of the Note 10's Doppler uncertainties are the speed of light

Read straight out of the three committed fixtures.
`pseudorangeRateUncertaintyMps` = **299792448.0** — the speed of light as a float32 — for
21678/44692 (s1), 29366/44692 (s2), 21892/35497 (s3) measurements. A second placeholder
tier sits near 299.79 m/s, a few hundred per session, and there is a hard floor at exactly
0.150 m/s. **Why the HAL emits these is not established and is not guessed at here.**

A weighted solve survives them (weight 1e-17) but the satellite *count* does not, and the
count is what decides redundancy — five observations of which four are placeholders would
pass a minimum-satellites gate while carrying one measurement. So the admission bound is
`FixClassifier.MAX_GOOD_SPEED_ACCURACY_MPS`, a number this project already fixed with its
reasoning.

### GPS alone is not enough; multi-constellation is what makes this work

Observations per epoch surviving that bound:

| session | GPS only | GPS + Galileo | all constellations |
|---|---|---|---|
| s1 | median 7, **5+ in 79.6 %** of epochs | 10, 96.1 % | 18, **99.9 %** |
| s2 | median 4, **5+ in 46.8 %** | 6, 76.0 % | 10, **93.1 %** |
| s3 | median 4, **5+ in 45.9 %** | 6, 70.1 % | 10, **94.4 %** |

**A GPS-only Doppler solve gets a speed on under half the epochs of two of the three
sessions.** Galileo I/NAV and BeiDou D1 ephemeris decode therefore move from "if it comes
cheaply" (the brief) to required. This is the single most actionable thing in this report.

The brief anticipated this differently — it set GPS LNAV first and Galileo as optional. I
built GPS LNAV only, as asked, and these numbers are why the next packet should be the
other constellations rather than anything else on this path.

---

## 3. What was built

### `:core/gnss` — no Android, Java 8 API surface, no new dependency

| file | what |
|---|---|
| `GpsTime.kt` | absolute GPS time from `GnssClock`, week-crossover folding |
| `GpsSubframe.kt` | framing the 40-byte payload, IS-GPS-200 bit addressing, resolving the data-bit inversion |
| `GpsSubframeParity.kt` | Table 20-XIV parity, used to decide whether the payload is raw |
| `GpsLnavDecoder.kt` | subframes 1/2/3 to Keplerian elements, 10-bit week unrolling, IODE/IODC matching |
| `GpsEphemeris.kt` | elements to satellite ECEF position **and velocity**, analytically |
| `GpsEphemerisStore.kt` | assembling sets across subframes, picking the one current at an epoch |
| `WeightedLeastSquares4.kt` | 4-unknown weighted least squares, Cholesky, covariance |
| `DopplerVelocitySolver.kt` | the per-epoch solve, its gates and its suppressions |

### `:replay`

`tdb doppler <session.tdblog> [--ephemeris <nav.rnx[.gz]>] [--csv] [--every N]
[--max-epochs N]`, plus `RinexNav.kt`.

### Three design points worth knowing

**The line of sight is computed, never read from the log.** A satellite's *earth-fixed*
speed is about 2.8 km/s, so 0.1° of angular error puts about 5 m/s into the modelled range
rate — a third of a motorcycle's speed. The vendor fix is a fine receiver *position* for
the same arithmetic: 300 m of error moves the line of sight by 15 µrad, which is 0.06 m/s.
`DopplerVelocitySolverTest` asserts both halves.

**Satellite velocity is the analytic derivative, never a difference.** A difference needs
a time step; the only clock available is the receiver's; the receiver's clock error is
exactly the fourth unknown. A differenced satellite velocity feeds a share of that error
back in as satellite motion and the solve cannot separate the two.

**The range-rate model is exact, not first-order.** It started as the textbook
Sagnac-rate form and closed against light-time geometry only to 5 mm/s. The gap was the
light-time retardation factor, `1 + u.vSat/c`, worth about 2 mm/s. Rotating the satellite
state between the transmit-epoch and receive-epoch earth-fixed frames and keeping that
factor removed the approximation rather than tolerating it; the solve now recovers a
known velocity to **under 1 mm/s**.

### Thresholds, and where each is derived from

| gate | value | derived from |
|---|---|---|
| minimum observations | 5 | `FixClassifier.MIN_GOOD_SATELLITES`' existing reasoning: four unknowns means four is zero redundancy, so residuals are identically zero and a bad measurement fits perfectly |
| usable rate uncertainty | `MAX_GOOD_SPEED_ACCURACY_MPS` (2.0 m/s) | an observation whose own stated accuracy is worse than the standard the speed channel is held to does not get counted towards meeting it |
| residual consistency | chi-square at a 1e-3 false-rejection rate | scales with redundancy and the receiver's own sigmas; the rate itself from 1200 epochs per 20-minute session at 1 Hz, so about one good epoch discarded per session |
| speed uncertainty | `MAX_GOOD_SPEED_ACCURACY_MPS` | the same existing project constant |
| above physical limit | 100 m/s | 360 km/h; nothing on an Indian circuit approaches it, so above it the solve is broken, not fast |
| ephemeris age | 2 h | IS-GPS-200 §20.3.4.4's four-hour curve fit, half either side |

No track-scale parameter is hard-coded. The only free choice is the chi-square
false-rejection rate, which is a policy about how often to discard a good epoch, and it
is stated where it is used.

---

## 4. The `LogFormat.kt` finding — reported, not edited

`format/src/main/kotlin/com/trackdaybuddy/format/LogFormat.kt`, in the `FORMAT_VERSION`
KDoc around line 47:

> *"We already log the line of sight (GNSS_STATUS azimuth and elevation) and the
> receiver's own drift (GNSS_CLOCK), but not `vSatellite`."*

**The first clause is wrong, and the arithmetic in the same paragraph is what rules it
out.** The paragraph correctly says a satellite travels at about 3.87 km/s. An angular
error δ on the line of sight puts roughly `|vSat| · δ` into the modelled range rate:

- 0.1° = 1.75 mrad → **4.9 m/s** at the earth-fixed 2.8 km/s, 6.8 m/s at the inertial
  3.87 km/s. Either way, a third to a half of a motorcycle's 13.5 m/s.
- 0.01° → 0.49 m/s, still worse than the whole error budget.

Android reports azimuth and elevation as floats in degrees with no stated resolution, and
a receiver has no reason to publish them better than a tenth of a degree because nothing
in its own API needs them better. So `GNSS_STATUS` does **not** give us a usable line of
sight. What makes the line of sight available is the ephemeris — the same record v4 was
added for — because satellite position minus receiver position is good to microradians.
v4's justification is therefore stronger than the KDoc claims, not weaker: it supplies
*both* unknowns in that sentence, not one.

A second, smaller point in the same paragraph: `GNSS_CLOCK` does not in fact give the
receiver's drift on these logs. `presentFields` is `0x3` on all three Aruani sessions —
`HAS_FULL_BIAS | HAS_BIAS`, with `HAS_DRIFT` clear. The solve estimates drift as its
fourth unknown regardless, so nothing is blocked, but the KDoc lists it as something we
have.

A third: "3.87 km/s" is the *inertial* speed. The velocity the Doppler equation actually
uses is earth-fixed, measured at 2 800–3 200 m/s over a fit interval in
`GpsEphemerisOrbitTest`. It does not change any conclusion; it is the kind of thing that
should be right in a document people cite.

**I have not edited any documentation.** `docs/` and `format/` belong to other sessions.

---

## 5. What is validated, and what is not

### Validated in CI, 58 new `:core` tests and 15 new `:replay` tests

| claim | how | result |
|---|---|---|
| the orbit model is right | two independent control-segment fits for GPS 5, two hours apart, sharing no parameter, evaluated at the instant between them | agree to **0.62 m** and **0.17 mm/s** |
| the earth-rotation and angle handling are right | vis-viva, `v = sqrt(GM(2/r - 1/a))`, in an inertial frame across the whole fit interval | closes to **0.13 m/s out of 3868** (the residual is the harmonic correction terms, by design) |
| the velocity is the derivative of the position | analytic against a five-point difference | **< 1e-6 m/s** |
| the solve inverts the observation equation | range rates generated from **light-time geometry** — rotate to inertial, solve `c·τ = \|rSat(t-τ) - rRx(t)\|`, differentiate `c·τ` — and not from the solver's own expression, so a sign error cannot cancel | known velocity and clock drift recovered to **< 1 mm/s**, across 1 to 60 m/s |
| the stated uncertainty means something | 200 noisy trials at σ = 0.15, 0.978 (the measured Aruani median) and 2.0 m/s | ≥ 97 % inside 3σ; σ scales 10× with 10× the noise |
| it fails honestly | 0–4 satellites, a degenerate sky, a 20 m/s outlier, an all-placeholder epoch | each `Suppressed` with a rider-readable reason, and the outlier's satellite named |
| the decode round-trips | real broadcast integers encoded to subframes and decoded back, scale factors transcribed independently in the test | bit-exact, sign extension and split fields exercised |
| the parity code is a code | single- and double-bit flips over all 435 pairs; the inversion property the framing depends on | all detected |
| GPS time recovery is right | the three Aruani logs' own `fullBiasNanos` | **week 2443**, 07:25 / 08:04 / 08:52 IST; session 2's manifest says 08:04:40 |
| the RINEX reader agrees with the hand-transcribed integers | same element set from both paths | agree; closes the scale-factor loop |
| the solved velocity points the right way | against the independent **position** channel (Aruani's bearing channel collapsed, `docs/17` F5) | > 70 % within 45° of the chord heading above 8 m/s |

### Not validated, and the first one matters

**1. The IS-GPS-200 bit offsets are unproven.** `SubframeBuilder` and `GpsLnavDecoder`
read the same table in this repository, so a round trip cannot catch an offset that is
wrong in both, and **no committed log carries a single subframe to check against**.
`GpsSubframe` refuses any field that would cross a 30-bit parity group, which catches the
most likely class of slip, and the orbit from a wrong offset would almost certainly fail
vis-viva — but offsets wrong by a few bits *within* a word are not excluded. The first v4
log settles it.

**2. The data-bit inversion question is open.** Whether Android de-inverts before
`getData()` is not in its documentation. `GpsSubframe` applies the standard's
de-inversion, reports `parityValid`, and does not reject on it — rejecting on an
unvalidated parity table would silently discard a whole session.
`GpsEphemerisStore.Counts.parityFailed` carries the tally, and `tdb doppler` prints a
pointed warning when it equals the message count. **On the first v4 log, read that
counter first.** Parity holding is positive confirmation the payload is raw and this
decode reads it correctly — 54 bits of Hamming check.

**3. The Aruani numbers prove the arithmetic, not the product path.** The ephemeris came
from IGS over the internet after the ride. No subframe in that run was framed, no
inversion resolved, no issue of data matched. The shipped app will use navigation messages
the phone recorded. `tdb doppler` says this in its own output whenever `--ephemeris` is
used, and `tests/fixtures/ephemeris/README.md` says it again.

**4. No speed here has been compared to a reference.** Nothing measured the motorcycle's
actual speed at Aruani. Every number is self-consistent with the receiver's own clock and
its own stated accuracies; none is known to be *correct*. The command ends every run under
a `NOT VALIDATED` banner.

**5. The residual gate's calibration is untested on real nav data.** It rejects 138 / 94 /
52 epochs — about a quarter of those with enough satellites. Working as designed (the
observed max normalised RMS, 1.53, is exactly the gate at dof 4), but whether a quarter is
the right rate is unknown.

---

## 6. Assumptions I had to make

1. **Android's GPS L1 C/A payload is ten 30-bit words right-aligned in big-endian 4-byte
   groups, 40 bytes.** From the platform documentation, not from data — no log here
   carries one.
2. **`pseudorangeRateMps` is uncorrected and positive means receding.** Platform
   documented. The Aruani clock-drift agreement is indirect confirmation: a flipped sign
   would not produce a drift matching the receiver's own to 0.2 %.
3. **The ~300 m/s and light-speed uncertainty values are placeholders, not measurements.**
   Inferred from the distribution; the cause is not established.
4. **Measurement epochs group by `tNanos`.** Verified: clock `tNanos` matches a
   measurement epoch for 1042/1042, 1074/1074 and 929/929 epochs.
5. **`timeOffsetNanos` is not logged and was not needed.** Sub-millisecond, and a
   millisecond of epoch error moves a satellite velocity by 0.6 mm/s.
6. **The nearest vendor fix is a good enough anchor** — a second of age moves the receiver
   by at most 60 m, hence the line of sight by 3 µrad, hence 0.01 m/s.
7. **Galileo I/NAV was not attempted.** The brief said "only if it comes cheaply", and it
   is not cheap — a different page structure, a different parity scheme, a different
   ephemeris layout. §2 is the measured argument for doing it next.

---

## 7. What I would do next, in this order

1. **Galileo I/NAV and BeiDou D1 ephemeris decode.** §2 is the measured case. GPS alone
   solves under half the epochs of two of three sessions; all constellations would reach
   93–99 %.
2. **Record a v4 log and read `parityFailed` and `setsInconsistent` first.** That single
   readout settles the inversion question, the bit offsets and the on-device path at once.
   It needs a ride, not a trackday.
3. **A single-outlier screen in the solve.** A quarter of otherwise-good epochs fail the
   residual test. Deliberately absent — there is no real nav data to tune a rejection rule
   against, and an untuned one would be a number nobody checked.
4. **Something that measures speed.** Everything in §5 is self-consistency. The 19–20 %
   uplift needs a reference before it is a finding rather than a direction.

---

## 8. Files touched

Within the allowlist, and nothing outside it.

```
core/src/main/kotlin/com/trackdaybuddy/core/gnss/   8 new files
core/src/test/kotlin/com/trackdaybuddy/core/gnss/  10 new files
replay/src/main/kotlin/com/trackdaybuddy/replay/   Doppler.kt, RinexNav.kt, Main.kt (+2 lines)
replay/src/test/kotlin/com/trackdaybuddy/replay/   3 new files
tests/fixtures/ephemeris/                          the nav file (git LFS), README.md, .gitattributes
RESULT.md                                          this file
```

`Main.kt` gained the command registration and its usage line. `tests/fixtures/ephemeris/`
has its own `.gitattributes` for the LFS rule, so the root one was not touched. Nothing
under `docs/`, `format/`, `app/` or `core/.../session/` was changed.
