# 0016 — A session states how far it may be believed, before it states anything else

- **Status:** accepted
- **Date:** 2026-11-02
- **Implements:** [17 §7](../17-first-trackday-rca.md#7-the-roadmap-out) A1 and A3
- **Builds on:** [0013](0013-an-observation-is-a-channel-the-receiver-reports.md)

## Context

At Aruani on 2026-11-01, session 3 was recorded at **24 m median position accuracy with
24 % of its fixes missing**, on a circuit that fits in a 168 × 143 m box. The debrief
opened with a lap time of **5:06** and a hardest turn of **2.65 g**. Both numbers are
impossible; neither carried a caveat. Every input needed to know better — accuracy,
satellite count, fix loss, rejected fixes — was already in the log and in the ingest
report, and nothing read them ([17 F6](../17-first-trackday-rca.md)).

Two separate holes let that happen, and they need different fixes.

1. **No session-level verdict.** Each lap was flagged "0 clean of 3" and the times were
   printed beside the flag. A per-lap caveat is not a brake: a rider reads the number.
2. **The observation argument was in a document and not in the code.** ADR 0010 argued
   that figures restating the receiver's own channels may ship, and ADR 0013 narrowed
   that list by one. But `SessionDigest` **never called** `MetricValidation.gate`, so
   the list was decorative — 2.65 g would have reached the rider whichever side of the
   list lateral acceleration sat on.

## Decision

### 1. `SessionTrust`, derived from the receiver and not from the ride

`core/session/SessionTrust.kt` returns `NOMINAL`, `DEGRADED` or `UNTIMEABLE` from five
channels the receiver reports about itself: median horizontal accuracy, median satellite
count, fix loss against the receiver's own 1 Hz rate, the usable/total fix ratio, and
the dropout count. It looks at no lap, no distance and no speed — those are the outputs
that go wrong, and a verdict derived from them would repeat the circular reasoning that
made the lap debounce reject genuine laps (17 F3).

`DebriefPipeline` computes it **before** lap detection. When it says `UNTIMEABLE`, the
detector is never asked: there are no laps, no crossings, no card, no best lap, and the
verdict is the first entry in `limitations`. The debrief leads with it — on the phone,
above the capture block, and in `tdb debrief` above everything.

**One threshold is fatal, and only one, because only one is measured on both sides.**

| Channel | Threshold | Where the number comes from |
|---|---|---|
| median h-accuracy | **> 12 m ⇒ untimeable** | docs/16: a 40–45 m gate — ours is 42 m — found 7 of 7 simulated laps at 5 m, 8 m **and 12 m** of noise. 17 F2: the same gate failed at 24 m. 12 m is the top of the measured working window; 12–24 m is untested, so the line sits at the edge of what is known rather than inside the gap. |
| median satellites | **< 17 ⇒ degraded** | docs/16: this receiver was measured using **17–36 satellites while riding**. Both sessions whose lap counts were wrong sat at a median of 9. |
| fix loss vs 1 Hz | **> 1.3 % ⇒ degraded** | 17 F1: the road ride that morning lost 1.3 % and its distance agrees with chord-summing to 3 %. Against 3 % / 13 % / 24 % at the track. |
| usable/total | **< 0.99 ⇒ degraded** | docs/16: 12 of 1294 fixes rejected on the thigh-bag road fixture, the hardest good session we hold. |

**Satellite count, fix loss and rejected fixes are deliberately not fatal.** Nothing
measured says at what fix loss or satellite count timing stops working, and the three
Aruani sessions cannot separate those from the accuracy collapse they also carry — all
three arrived together. Guessing a fatal threshold for them would be the thing this
project exists not to do. If a later session loses a quarter of its fixes at 8 m
accuracy and times badly, that is the measurement that promotes one of them.

**A trusted verdict is not a validation.** `NOMINAL` means nothing the receiver said
about itself is outside what we have measured. Session 1 passes the accuracy threshold
and its distance was still 26 % low (17 §4). The verdict can withhold trust; it cannot
grant it, and the wording on screen does not claim to.

### 2. The digest goes through the gate, under a physical ceiling

`SessionDigest` now passes all seven of its figures through
`MetricValidation.gate`. Six are in `OBSERVATIONS` and pass unchanged. The seventh,
`PEAK_LATERAL_ACCELERATION`, is not, so it is suppressed — which is what ADR 0013 said
and what the code did not do.

Above it sits guard 2 of ADR 0013, as `SessionDigest.withinPhysics`: **no acceleration
above 1.5 g reaches a rider, in any direction**. 1.5 g against the ~1.3 g a sports tyre
gives (17 F5), leaving headroom for a genuinely hard stop; g is 9.780 m/s², the figure
measured at this latitude and altitude and confirmed against the accelerometer to
0.02 % (docs/16 §2). Over the ceiling the output is
`Suppressed(ABOVE_PHYSICAL_LIMIT)`, whose detail names the ceiling, because a figure
computed and thrown away is a different thing from a figure never computed.

The ceiling applies before the gate, so the more specific reason survives: on the S3
fixture the cornering figure now comes back as "higher than a motorcycle can physically
do", not merely "not checked at a track yet".

### 3. Two guards so neither hole reopens

- `MetricValidationTest` pins `OBSERVATIONS` to exactly the six ids ADR 0013 argues
  for. That ADR's own consequences section said guard 1 was "a sentence, not a test,
  until someone writes the test"; this is the test. The previous guard would not have
  caught lateral acceleration, because nobody had called it a coaching metric.
- `SessionTrustFixtureTest` and `DebriefPipelineTrustTest` run over the committed Aruani
  and road fixtures, not synthetic data: S3 and S2 must come back untimeable, S1
  degraded, both road sessions timeable. A synthetic session cannot say whether a
  threshold is in the right place, because we would be choosing the data and the answer.

## Consequences

- A session like 2026-11-01's third now opens with "the position data from this session
  is too poor to time it" and shows no lap time at all. Sessions 2 and 3 of the three
  are refused; session 1 is timed with a warning.
- **The cornering figure is gone from the debrief**, and it was the only number on that
  page that was physically impossible.
- **Distance, speed and moving time are still shown on an untimeable session**, under
  the warning. They were 30–40 % low at Aruani (17 F8) and that is not fixed here —
  Group B is the fix. Suppressing them would also suppress every road ride, which is
  the instrument the rest of the project is validated with (ADR 0010). The honest
  position is that the warning sits above them; if a validated distance is ever wanted
  on a collapsed session, it needs C2's known-distance run, not a wider suppression.
- Lap *times* on a degraded session are still wrong — session 1 reports 88 s, 178 s and
  303 s laps for a 60-second circuit. The verdict does not claim otherwise and does not
  fix it; A4 and B2 do.
- The map warning is produced here (`SessionTrust.mapWarning`) and is carried on the
  debrief screen. The map views themselves were owned by another branch on 2026-11-02
  and have to read it when they next change.
