# Raw-Doppler velocity: what was built and what it establishes

Branch `claude/doppler-velocity-1588a6`, on top of `integration/pre-ride` (`a80502c`).
Nothing merged to `main`, nothing pushed.

```
c30a4b4  Compute our own velocity from raw Doppler          (:core)
7fdeabf  Add tdb doppler, and run it over the Aruani day    (:replay + ephemeris fixture)
1506a33  RESULT.md
83db769  Fix the framing: the Note 10 complements the whole word, not the data bits
<this>   RESULT.md: the framing fix, and the distance answer
```

**The gate is green with all four modules present.**

```
export JAVA_HOME="$HOME/.local/opt/jdk-17.0.21+9"
./gradlew :core:test :format:test :replay:test :app:testDebugUnitTest checkNoAndroidAll
```

`BUILD SUCCESSFUL`, 619 tests, **0 skipped, 0 failures** — `:core` 402, `:format` 88,
`:replay` 73, `:app` 56. `checkNoAndroidAll` covers `:core`, `:format`, `:replay`.

---

## 0. Read this first: the two answers from the real v4 logs

Four log-format-v4 sessions from Aruani Grid on 2026-11-07, Galaxy Note 10, with the
phone's **own** recorded ephemeris. No `--ephemeris` file.

### The decode is fixed, and it was a real defect

It failed on **every** real subframe: parity held on 0 of 436, and not one element set
was built. It now holds on all of them.

`GpsSubframe` assumed the platform hands over the air interface unchanged. It does not —
it complements the **whole thirty-bit word**, parity included, which undoes IS-GPS-200
§20.3.5's data-bit inversion and takes the parity bits with it. The data bits therefore
arrive already true, and checking parity needs the complement put back first.

Settled by measurement, not by reading the standard again: a **GF(2) linear fit over
3 915 real navigation words** recovered all six parity equations exactly. The data-bit
terms came back identical to the Table 20-XIV lists already in the code — so the table
was right — and only the seeds differed, by exactly `D30*` in all six, which is the
signature of a fully complemented word.

| | result |
|---|---|
| parity, four sessions | **0 of 436 → 436 of 436** |
| subframe ID vs the platform's own `getSubmessageId()` | **435 of 435** as given; **0 of 435** after the wire-form de-inversion |
| element sets built | **0 → 7–9 per session**, zero IODE mismatches |
| decoded orbits | A ≈ 26 560 km, i₀ 53–57°, e < 0.02 — textbook GPS |

The failure was quiet because subframe 2's ID inverts to 5 and 3's to 4, both valid. A
decoder wrong about the inversion still frames the message and still reports a plausible
ID. `GpsSubframeRealDataTest` now decodes committed real payloads and would have caught
it; the synthetic round trip could not, because `SubframeBuilder` and `GpsSubframe`
*shared* the assumption.

### The solve does NOT close the distance gap. This is a negative result.

This is the question ADR 0018 exists to answer, and the answer is no.

| session | epochs solved | coverage | **raw Doppler / vendor chord** | raw / vendor Doppler |
|---|---|---|---|---|
| 073919 | 334 / 713 (46.8 %) | **32 %** | **1.039** | 1.189 |
| 080237 | 205 / 564 (36.3 %) | 18 % | 1.131 | 1.252 |
| 095351 | 61 / 523 (11.7 %) | 6 % | 1.269 | 1.664 |
| 101830 | 68 / 813 (8.4 %) | 4 % | 1.005 | 1.144 |

On the best-covered session — 226 paired intervals, 32 % of the ride — the raw-Doppler
distance is **1.039 times the vendor chord, 95 % bootstrap CI [0.989, 1.094]** (20 000
resamples of the intervals).

Against the Pixel running RaceChrono beside it, the Note 10 would need a uniform uplift
of **1.627** (095351: 5.500 km vs a 3.380 km chord) or **1.620** (101830: 8.836 km vs
5.456 km). The measured 1.039 with that CI is **far outside** either.

**So the raw-Doppler velocity agrees with the vendor chord to within 4 %, and both are
about 62 % of the Pixel.** Whatever the Note 10 is losing, it is not the Doppler velocity
solution. ADR 0018's premise — that computing the velocity ourselves would recover the
missing distance — is not supported by these logs.

What *is* supported, and it is the smaller claim: the raw solve reads **14–66 % above the
vendor's own Doppler integration** on all four sessions. The vendor speed channel is
attenuated. But chord-summing already recovers most of that, which is exactly what
`PathLength` concluded on 2026-11-06, so fixing the speed channel buys little.

Two caveats, stated because the number is a negative result and negative results get
over-read:

- Coverage is 4–32 %, and the solved epochs are selected by satellite availability. The
  ratio is *paired* — numerator and denominator cover the same intervals — so selection
  changes which intervals are sampled, not the comparison within them. For 1.039 to be
  misleading, the uplift would have to differ systematically between covered and
  uncovered intervals.
- The Pixel figure is RaceChrono's lap total; the Note 10 figures are whole-session.
  They are not exactly the same stretch of riding. The direction and rough size are
  right; the third digit is not meaningful. A separate discrepancy worth reconciling:
  this report measures 3.254 / 6.062 km of vendor Doppler where the brief quoted
  3.555 / 6.129 km, and `tdb ride` says 2.850 / 4.744 km. Three definitions, three
  answers — see §9.

### Why coverage is so thin, and the one lever that would change it

Measured per epoch on the two sessions with a truth reference:

| | GPS, σ≤2, with ephemeris | GPS, σ≤2, any satellite | **all constellations, σ≤2** |
|---|---|---|---|
| 095351 | ≥5 in 36.3 % | 41.1 % | **80.3 %** |
| 101830 | ≥5 in 28.2 % | 36.7 % | **73.7 %** |

Missing ephemeris costs only about 5 points. **The binding constraint is the uncertainty
sentinel**: 57.5 % of GPS measurements on 095351 report σ above 1 000 m/s, plus 5.9 % at
about 300. Multi-constellation roughly doubles the usable epochs, and the logs already
carry the messages — session 073919 holds **258 BeiDou D1** navigation messages against
134 GPS, and BeiDou D1 has the same ten-30-bit-word, 40-byte structure.

So the next packet on this path is BeiDou D1 and Galileo I/NAV. But note what the
negative result above means for how much that is worth: it would make the *same*
comparison on 74–80 % of epochs instead of 4–32 %, which is worth having precisely
because it would confirm or overturn 1.039 on a full session. It is not, on this
evidence, a route to the missing distance.

---

## 1. The arithmetic is right: the clock-drift closure

This was established before the v4 logs existed, using IGS ephemeris over the 2026-11-01
(day 305) sessions, and it still holds. It is the evidence that the *solve* is correct,
as distinct from §0's finding about what the solve is worth.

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

### The day-305 distance figures, and why they are superseded

**Superseded by §0.** They were computed with a chord that this round found to be wrong:
`tdb doppler` paired its comparison against *raw* fix records rather than the ingested,
quality-filtered ones, and hand-rolled a chord that zeroed on a NaN speed where
`PathLength` keeps it — a second definition of distance, which is the exact defect
`PathLength`'s own KDoc exists to prevent. Both are fixed; the v4 numbers in §0 use
`PathLength` over `SessionIngest`'s output throughout.

The day-305 logs are format v2 and write 0 rather than NaN for an absent speed, so the
two definitions mostly agreed there and these figures are roughly right. They are left
here because they were reported, not because they should be relied on:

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

Measured first on the day-305 fixtures and since confirmed on the v4 logs (§0), on a
different day and with the phone's own ephemeris. They are the reason coverage is the
limiting factor rather than anything in the maths.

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
sessions.** The v4 logs are worse: 28–36 % with the phone's own ephemeris, against 74–80 %
for all constellations (§0). Galileo I/NAV and BeiDou D1 ephemeris decode therefore move
from "if it comes cheaply" (the brief) to required *if this path continues at all* — which
§0 and §7 argue is now the open question.

The brief anticipated this differently — it set GPS LNAV first and Galileo as optional. I
built GPS LNAV only, as asked, and these numbers are why.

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

### Now settled by the v4 logs — these were the open items

**1. The IS-GPS-200 bit offsets are established.** They were unproven while no log
carried a subframe. The 2026-11-07 captures decode to 34 complete element sets with zero
IODE mismatches, and every one is a GPS orbit to its semi-major axis, inclination and
eccentricity. An offset wrong by a few bits inside a word does not produce that.

**2. The data-bit inversion question is answered, and the first answer was wrong.** The
platform does not hand over the wire form; it complements the whole word. See §0. The
counter that was put there to catch this did catch it — `parityFailed` read 436 of 436 —
which is the one part of the original design that worked as intended.

Parity is now a precondition rather than a reported flag, which it could not be while
the table was unvalidated and can be now that a GF(2) fit over 3 915 real words has
recovered it exactly.

**3. The day-305 numbers prove the arithmetic, not the product path.** The ephemeris came
from IGS over the internet after the ride. No subframe in that run was framed, no
inversion resolved, no issue of data matched. The shipped app will use navigation messages
the phone recorded. `tdb doppler` says this in its own output whenever `--ephemeris` is
used, and `tests/fixtures/ephemeris/README.md` says it again.

### Still not validated

**4. No speed has been compared to a speed reference.** There is now a *distance*
reference for two sessions (§0) and it gives a negative answer. Nothing has measured the
motorcycle's instantaneous speed, so the solved speed is still only known to be
self-consistent with the receiver's own clock and its own stated accuracies. Every run
ends under a `NOT VALIDATED` banner.

**5. The residual gate's calibration is still untuned.** It rejects 74 / 75 / 12 / 13
epochs on the v4 sessions. Working as designed — the observed maximum normalised RMS,
1.53, is exactly the gate at four degrees of freedom — but whether that rate is right is
unknown, and a single-outlier screen has not been attempted.

**6. Coverage, which is now the main limit.** 4–32 % of epochs produce a speed, so every
distance figure here is a sample. §0 says what that does and does not permit.

---

## 6. Assumptions I had to make

1. ~~**Android's GPS L1 C/A payload is ten 30-bit words right-aligned in big-endian
   4-byte groups, 40 bytes.**~~ **Now confirmed** against real payloads: every 4-byte
   group has its top two bits clear except where the receiver lost the word, and the
   preamble and subframe ID fall exactly where that layout puts them.
2. **`pseudorangeRateMps` is uncorrected and positive means receding.** Platform
   documented. The clock-drift agreement is indirect confirmation: a flipped sign would
   not produce a drift matching the receiver's own to 0.2 %.
3. **The ~300 m/s and light-speed uncertainty values are placeholders, not measurements.**
   Inferred from the distribution; the cause is not established. This is now the single
   biggest limit on the whole path — it removes 57–63 % of GPS observations.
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

1. **Decide whether this path is still worth pursuing, in light of §0.** The raw-Doppler
   distance agrees with the vendor chord to 4 % and both are 62 % of the Pixel. That is
   an argument for looking at the *position* channel and the fix rate rather than at the
   velocity solution. It is a product decision, not an engineering one, and it belongs on
   the board rather than in this file.
2. **BeiDou D1 and Galileo I/NAV ephemeris decode**, if the answer to 1 is yes. BeiDou D1
   has the same ten-30-bit-word structure as GPS and there are more of its messages in
   these logs than GPS's (258 against 134 in session 073919). It would take coverage from
   4–32 % to 74–80 %, which is what would turn 1.039 from a sample into a measurement.
3. **Ask the receiver why 57–63 % of its Doppler uncertainties are the speed of light.**
   Not answerable from a log. It may be a `GnssMeasurement` field we are not reading, a
   per-signal condition, or a HAL quirk. It is the binding constraint and nobody has
   looked at it.
4. **A single-outlier screen in the solve**, now that there is real nav data to tune one
   against. It would recover perhaps a quarter of the epochs that currently fail the
   residual test.
5. **Reconcile the three vendor-distance definitions** in §9 before any of them is quoted
   again.

## 8. Files touched

Within the allowlist, and nothing outside it.

```
core/src/main/kotlin/com/trackdaybuddy/core/gnss/   8 files  (GpsSubframe, GpsSubframeParity,
                                                     GpsEphemerisStore rewritten this round)
core/src/test/kotlin/com/trackdaybuddy/core/gnss/  11 files  (+ GpsSubframeRealDataTest)
replay/src/main/kotlin/com/trackdaybuddy/replay/   Doppler.kt, RinexNav.kt, Main.kt (+2 lines)
replay/src/test/kotlin/com/trackdaybuddy/replay/   3 files
tests/fixtures/ephemeris/                          IGS nav file (git LFS), the real-subframe
                                                   fixture, README.md, .gitattributes
RESULT.md                                          this file
```

`tests/fixtures/ephemeris/` has its own `.gitattributes` for the LFS rule, so the root one
was not touched. Nothing under `docs/`, `format/`, `app/` or `core/.../session/` was
changed. The `format/.../LogFormat.kt` finding in §4 is reported, not edited.

---

## 9. One thing I could not reconcile

The vendor's Doppler-integrated distance has three different values depending on who asks:

| session | this report | the brief | `tdb ride` |
|---|---|---|---|
| 095351 | 3.254 km | 3.555 km | 2.850 km |
| 101830 | 6.062 km | 6.129 km | 4.744 km |

All three are "the vendor's own speed channel, integrated". The differences are in which
fixes are admitted and whether a standstill gate applies: this report uses
`PathLength.dopplerBetween` over `SessionIngest`'s quality-filtered samples, which drops
fixes with no reported speed and zeroes pairs under 1 m/s. `tdb ride` goes through
`SessionDigest`, which gates differently again — and its printed note still says
"Distance and speed come from the receiver's Doppler channel", which the 2026-11-06
`PathLength` reversal appears to have made stale.

None of this changes §0's conclusion: that comparison is chord-against-chord over paired
intervals, and the chord figures agree. But a baseline with three values is a baseline
nobody should quote, and I have not touched `core/.../session/` to fix it because it is
not mine this round.
