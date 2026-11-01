# 17 — Aruani, 2026-11-01: what went wrong

Three sessions at Aruani Grid. Every headline number the app produced was wrong, and
the trajectory did not follow the circuit. This is the post-mortem.

**Rule for reading it:** every number below is measured from the logs or from
RaceChrono's export. Where something is inferred rather than measured, it says so and
carries a confidence. Nothing here is guessed.

---

## 1. What was recorded

| | S1 `20261101-072534` | S2 `20261101-080440` | S3 `20261101-085238` |
|---|---|---|---|
| wall clock | 1043 s | 1075 s | 930 s |
| GNSS fixes | 1012 | 930 | 706 |
| fixes **lost** vs 1 Hz | 3 % | 13 % | **24 %** |
| median h-accuracy | 8 m | **24 m** | **24 m** |
| p90 h-accuracy | 24 m | 48 m | 48 m |
| median satellites | 15 | 9 | 9 |
| median speed accuracy | 0.55 m/s | 1.20 m/s | 1.13 m/s |
| our distance | 6.60 km | 7.66 km | 6.67 km |
| odometer | 8.9 km | 12.3 km | 10.6 km |
| laps shown | 3 | 4 | 1 |
| lap times shown | 1:28 / 2:58 / 5:03 | 3:54 / 1:00 / 1:46 / 4:23 | 5:06 |

Mount field on all three: **"In pants pocket"**. The checklist said breast pocket.

For scale: **Aruani's mapped layout is 812 m round and fits in a 168 × 143 m box**
(OSM way 956134919, `highway=raceway, sport=karting`, verified against the live API on
2026-11-02). The start/finish gate is 42 m wide.

---

## 2. Findings, ranked

### F1 — The receiver collapsed the moment he started riding. **Confirmed.**

Per two-minute block, session 1:

| minute | satellites | median accuracy | speed accuracy |
|---|---|---|---|
| 0–6 (stationary) | 23–26 | **6 m** | 0.2–0.4 m/s |
| 6–16 (riding) | **9–12** | **16–24 m** | 0.9–1.3 m/s |
| 16–17 (stopped) | 22 | **6 m** | 0.05 m/s |

The same shape in all three sessions: ~26 satellites and 6–8 m while stopped, 7–9
satellites and 24–32 m while riding, recovery at the end. **The receiver loses roughly
70 % of its satellites when the bike moves, and gets them back when it stops.**

The 90-minute ride to the circuit that morning, **same phone, same pocket**, recorded
1998 fixes in 2025 s — 8 m median accuracy, 12 unusable fixes, 8 dropouts. So a
trouser pocket is not fatal on the road.

**Hypothesis:** track riding, not the pocket alone, is what kills it — tucked body
position, lean angles, and (likely) a leather suit over the pocket, which upright road
riding does not reproduce. **Confidence: high for "riding posture at a circuit is the
dominant factor", low for which of posture / leathers / lean dominates.** Not yet
separated by experiment.

**This is first-order.** At 24 m position noise on a 168 m circuit, the reported
position is uncertain by a seventh of the whole site. Nothing downstream can recover
from that.

### F2 — Lap timing by gate crossing cannot work at this noise. **Confirmed.**

The gate is 42 m long; 1σ position noise was 24 m. A crossing is detected when the
straight segment between two consecutive usable fixes intersects the gate. At 1 Hz and
15 m/s that segment is 15 m long, and it has to land on a 42 m target that the noise
moves by ±24–48 m. It misses, often.

Measured: geometric passes within 30 m of the start/finish point were 12 / 19 / 8,
against 3 / 4 / 1 laps actually detected.

### F3 — The re-trigger filter makes missed crossings worse. **Confirmed, code and data.**

`LapDetector` derives the typical lap length from the **median gap between the
crossings it found**, then rejects anything closer than half of that
(`MIN_LAP_DISTANCE_FRACTION`). The reports say:

- S1: *"1 re-trigger rejected below 857 m"*
- S3: *"1 re-trigger rejected below 1069 m"*

A lap at Aruani is 812 m. **Both thresholds are above a real lap**, so genuine
crossings were thrown away. The loop is self-reinforcing: miss crossings → the median
gap looks like two or three laps → the floor rises → reject more crossings.

The circuit's own length was available in the track file the whole time and was not
used.

### F4 — Speed and bearing are recorded as `0` when the receiver did not supply them. **Confirmed.**

`CaptureService.locationListener`:

```kotlin
speedMps = location.speed,          // no hasSpeed() guard
bearingDeg = location.bearing,      // no hasBearing() guard
speedAccuracyMps = if (location.hasSpeedAccuracy()) … else -1f,   // guarded
```

Android returns `0.0f` from `getSpeed()` when `hasSpeed()` is false, so "unknown"
is logged as "stationary" — exactly the nullable-double-pretending-to-be-a-value that
P4 forbids.

**Measured magnitude: small.** Fixes with speed exactly 0 whose neighbours show the
bike moving faster than 3 m/s: 13 / 24 / 14 per session, about 130–200 m of distance,
**2–3 %**. It is a real defect and it is not the cause of the distance shortfall.

Bearing matters more: 210 fixes in S1 carried no bearing and were logged as 0°, and
bearing is what `SessionDigest.peakLateralMps2` differentiates. See F5.

### F5 — "Hardest turn 2.65 g" shipped to the rider, and that is my design error. **Confirmed.**

A motorcycle cannot pull 2.65 g laterally; about 1.3 g is the limit of a sports tyre.
The figure comes from `|Δbearing| / Δt × speed`, built on a bearing channel that was
absent for 210 fixes and logged as 0°.

The deeper mistake is mine, in **ADR 0010**. I argued that an *observation* may bypass
the validation gate because it "restates the receiver's own channel". Distance, speed
and moving time do. **Lateral acceleration does not** — it is a derivative of a
derivative, and it reached the rider precisely because I put it in `OBSERVATIONS`
without applying my own test. The exemption was drawn one metric too wide.

### F6 — The app presented all of this as fact. **Confirmed.**

Every lap was flagged "0 clean of 3", and the figures were printed anyway: a distance,
a top speed, three lap times. There is no session-level verdict that says *this
session's position data is too poor to time*. The app had every number it needed to
know that — 24 m median accuracy, 24 % fix loss — and used none of them to hold itself
back.

### F7 — The satellite backdrop is requested beyond the available imagery. **Confirmed, cosmetic.**

`MercatorView.cover` picks the largest zoom that fits, which for a 215 m frame is zoom
19. Mapbox has no native imagery at Aruani above about zoom 17–18, so it upsamples and
the backdrop is a blur. At zoom 17 the circuit is perfectly sharp.

---

## 3. What is **not** the cause

Ruled out with evidence, so the fix does not chase them.

**Not our location request.** Over the 121 s that RaceChrono's export and our log
share, the median difference between the two apps' positions is **2.5 / 4.1 / 8.2 m**,
and their reported accuracies agree. Both apps saw the same receiver behaving the same
way. (RaceChrono's export is only the first 121 s of each session — see §5 — so this
comparison covers the paddock, not the riding.)

**Not the quality filter.** Distance computed over *all raw fixes* and over *usable
fixes only* differs by less than 1 % (6.541 vs 6.600 km in S1). Rejecting bad fixes
costs nothing in distance.

**Not speed attenuation under poor signal.** Pooled over all three sessions, mean
moving speed by accuracy band: 30, 37, 38, 36, 34, 35, 34 km/h at 6, 8, 12, 16, 24, 32,
48 m. p95 speed is 52–61 km/h in every band. **The speed channel does not sag as the
fix degrades.**

**Not the Doppler method.** On the ride to the circuit, Doppler integration and
chord-summing agree to **3 %** over 22 km (22.19 vs 22.86 km), and the result is 1.36 ×
the straight-line distance, a normal road circuity factor. Two independent methods
agreeing to 3 % over 22 km is the strongest validation this channel has ever had.

---

## 4. The distance shortfall: unresolved

| | S1 | S2 | S3 |
|---|---|---|---|
| our Doppler | 6.60 | 7.66 | 6.67 km |
| our chord-summed | 7.64 | 9.19 | 7.23 km |
| odometer | 8.9 | 12.3 | 10.6 km |
| odometer ÷ ours | 1.35 | 1.61 | 1.59 |

Three hypotheses. I cannot choose between them from this data.

**H1 — the odometer over-reads or covers more riding than the session.**
*Confidence: moderate (~50 %).* Supporting: the Doppler method validated to 3 % on the
same morning; mean moving speed was 34–38 km/h with a p95 of 55 and a maximum of 76,
and for 8.9 km in the 10.4 minutes of riding the session contains, the average would
have to be 51 km/h — implausible on a 812 m circuit with ten corners. Against: a 35 %
speedometer error is far beyond the 5–10 % bikes normally show, so this needs the
readings to include paddock and transit riding outside the recorded session.

**H2 — real distance was lost to the fix dropouts.**
*Confidence: low-moderate (~30 %).* Supporting: the odometer ratio tracks GNSS quality
(1.35 on the good session, 1.59–1.61 on the bad two). Against: distance over all raw
fixes equals distance over usable fixes, and the trapezoid integrates across a gap
rather than skipping it.

**H3 — the mapped lap length is not the lap he rode.**
*Confidence: low (~20 %).* Aruani has more tarmac than OSM's 812 m loop covers, and if
the day's layout was longer, every lap-count inference above moves. Median distance
from our fixes to the mapped centreline was 15 m, which is consistent with him riding
the mapped layout, but 15 m is also just the noise.

**The test that settles it** costs ten minutes and no trackday: ride a measured
straight — a marked kilometre, or two points fixed on satellite imagery — and compare
the trip meter, our distance, and the map. Until that is done, `DISTANCE_RIDDEN` stays
an observation and does not enter `MetricValidation.VALIDATED`.

---

## 5. What the reference data could not tell us

RaceChrono's three CSV exports each stop at **elapsed_time 121.0 s** — 2420 rows, all
of them before or at the very start of riding. They are not a lap-time reference and
not a distance reference for the session.

They were still worth having: they are the only independent view of the same receiver
at the same moment, and they are what rules out our location request as the cause.

**For the next trackday the export must cover the whole session.** Without that, the
comparison gate in [11 §5](11-engineering.md) has nothing to run against.

---

## 6. Evidence

Working files from this analysis, outside the repo:
`/tmp/claude-1000/-home-parth-Projects-trackday-buddy/324f3bc7-4bab-4592-a339-c575a3fcd30a/scratchpad/trackday/`
— pulled `.tdblog` files, `fixes_*.csv`, the RaceChrono copies, and `s1_on_z17.png`,
which draws session 1 and the bundled centreline over sharp satellite imagery.

Commands that reproduce the headline numbers:

```bash
cd ~/Projects/trackday-buddy && ./tdb inspect ~/sessions/20261101-072534.tdblog
```

```bash
cd ~/Projects/trackday-buddy && ./tdb laps ~/sessions/20261101-072534.tdblog --track tracks/aruani-grid.tdbtrack
```

---

## 7. The roadmap out

Ordered by what unblocks what, not by effort. **Nothing here needs a trackday except
the last group.**

### Group A — stop the app asserting things it cannot know

Cheap, and it is the difference between a bad day and a misleading one. A session like
S3 should have opened with *"this session cannot be timed"*, not with a lap time.

| # | Change | Where |
|---|---|---|
| A1 | **A session-level trust verdict.** Median accuracy, fix loss and satellite count are already logged. Above a threshold the debrief leads with "the position data is too poor to time this session", laps are suppressed entirely rather than shown unclean, and the map is drawn with a health warning. | `:core` new `SessionTrust`, used by `DebriefPipeline` |
| A2 | **`hasSpeed()` / `hasBearing()` guards.** An absent channel must reach `:core` as absent, not as `0.0`. `FixSample` gains `speedKnown` / `bearingKnown`; `SessionDigest` skips unknown samples instead of integrating zeros. Log format bump. | `CaptureService`, `:format`, `:core` |
| A3 | **Take lateral acceleration out of `OBSERVATIONS`.** It is a second derivative, not a restatement of a channel, and ADR 0010's exemption was drawn one metric too wide. Add a physical ceiling so no acceleration above about 1.5 g can ever be printed. | `MetricValidation`, `SessionDigest` |
| A4 | **Derive the lap debounce from the track, not from the crossings found.** The track file knows the circuit is 812 m. Using the median gap between detected crossings makes missed crossings self-reinforcing (F3). | `LapDetector` |
| A5 | **Stop pre-filling the mount field.** All three sessions are labelled "In pants pocket" from a stale preference. A session that does not say how the phone was carried cannot be compared with any other — so make it a choice, every time. | `MainActivity` |

### Group B — make lap timing survive 24 m noise

This is the real engineering, and it is the reason to stop trying to patch the gate.

| # | Change | Why it is the answer |
|---|---|---|
| B1 | **Phase 2 — TDCP velocity.** Carrier phase is present and valid in all three sessions. Time-differenced carrier phase gives velocity at centimetres per second and is **far less sensitive to the geometry collapse that destroyed the position solution**. It was already the plan; this is the evidence that it is the critical path. | position is unusable, velocity may not be |
| B2 | **Lap detection from path shape, not from an absolute gate.** With a good relative path from B1, find the lap period by correlating the path against itself and cut laps at the best-matching point. A circuit is the only closed curve the rider repeats; that is a signal that survives a 24 m absolute offset, because the offset is common to both passes. | removes the dependence on knowing *where* you are |
| B3 | **A noise-aware gate, as the fallback.** Widen the crossing test by the receiver's own reported accuracy and require the direction of travel to agree, so a gate is missed loudly rather than silently. | honest degradation |
| B4 | **Replay harness for all three sessions as committed fixtures.** Every change above gets judged against real Aruani data instead of synthetic laps that never surprise anyone. | the sessions are the first real fixtures this project has |

### Group C — fix the input, which is the biggest single lever

No amount of processing recovers a 70 % satellite loss. This is worth more than B.

| # | Change |
|---|---|
| C1 | **A placement experiment, one session, measured.** Breast pocket versus trouser pocket, and leathers versus textile, with the phone logging the whole time and the satellite count as the readout. F1 says riding posture is the dominant factor; it does not say which part. One 20-minute session settles it. |
| C2 | **A known-distance run** to settle §4: a marked kilometre or two satellite-fixed points, comparing trip meter, our distance and the map. Ten minutes, no trackday. This is what lets `DISTANCE_RIDDEN` become the first validated metric. |
| C3 | **Full-session RaceChrono exports** next time. The 121-second exports cannot test anything that matters. |

### Group D — small, and already understood

- Cap the backdrop zoom at 17; Mapbox has no native imagery above that at Aruani (F7).
- Check whether Aruani's day layout is the 812 m OSM loop. If it is not, the track file
  is wrong and so is every per-lap distance.
