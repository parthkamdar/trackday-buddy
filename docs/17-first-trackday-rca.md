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
| **laps RaceChrono timed** | **6** | **13** | **9** |
| **its best lap** | **1:03.36** | **1:00.24** | **1:00.32** |
| **its session distance** | **9.222 km** | **12.444 km** | **10.714 km** |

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

The 34-minute ride to the circuit that morning, **same phone, same pocket**, recorded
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

**Added 2026-11-02, and this is the sharper number.** The gate test itself produced only
**5 / 7 / 3 candidate crossings** across three sessions holding **28 ridden laps**
(`AruaniLapDebounceTest`). The crossings do not exist to be filtered — which is why the
debounce was the wrong suspect (see the correction under F3) and why **F2 is the cause
of the lap counts, not F3.**

### F3 — The re-trigger filter makes missed crossings worse. **Mechanism confirmed; the Aruani evidence for it was wrong — corrected 2026-11-02 below.**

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

> **Correction, 2026-11-02.** The mechanism above is real and has been fixed
> ([ADR 0015](decisions/0015-the-lap-debounce-comes-from-the-track.md)). **The claim
> that it threw away genuine crossings at Aruani is wrong.** It was reasoned from the
> floors standing above a lap length, not from the crossings themselves.
>
> Every candidate crossing is now pinned in `AruaniLapDebounceTest`. The gaps the
> debounce rejected are **135 m** (S1), **357 m** and **230 m** (S2) and **346 m** (S3),
> against a measured lap of about 500 m. **None of them is a lap**, and the new 404 m
> floor rejects all three exactly as the old one did. Lowering the floor from 1069 m to
> 404 m recovers nothing: the lap counts are still **3 / 4 / 1** against RaceChrono's
> 6 / 13 / 9.
>
> "The floor stood above a lap length" was true, and alarming, and not the cause. **The
> cause is [F2](#f2--lap-timing-by-gate-crossing-cannot-work-at-this-noise-confirmed).**
> Across three sessions holding 28 ridden laps, the gate test produced only **5, 7 and 3
> candidate crossings at all.** The gate is not being crossed, so there was nothing for
> the debounce to throw away. The figures and the reasoning are in ADR 0015
> §"The correction to 17 §F3".
>
> **What this means for the roadmap.** A4 fixed a real defect — a rule that cannot
> recover from its own blind spots, and one that would have fired the moment B1/B2
> started finding more crossings — and it did **not** fix lap detection at Aruani. That
> is F2 and Group B.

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

### F8 — Our distance under-reads by 30–40 %, and the odometer was right. **Confirmed.**

6.60 / 7.66 / 6.67 km against RaceChrono's 9.222 / 12.444 / 10.714 and a trip meter
reading 8.9 / 12.3 / 10.6. While riding we report 29–34 km/h where the real figure is
about 52. Both our speed channel and our position stream fall short, because both are
outputs of the same 8-satellite solution. Full evidence and the arithmetic in §4.

**This is the finding that matters most after F1**, because unlike lap timing it cannot
be fixed by a better algorithm over the same input.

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

**The Doppler *method* is sound where the fix is sound.** On the ride to the circuit,
Doppler integration and chord-summing agree to **3 %** over 22 km (22.19 vs 22.86 km),
at 1.36 × the straight-line distance — a normal road circuity. The arithmetic is not
the problem.

> **Correction, 2026-11-02.** An earlier version of this section also claimed "not
> speed attenuation under poor signal", on the grounds that mean speed was flat across
> accuracy bands. **That test was wrong and the claim was wrong.** It conditioned on
> fixes already moving faster than 3 m/s, which is precisely the set that excludes a
> collapsed speed estimate. Redone over all fixes, §4 shows the speed channel loses
> about 40 % while riding. The fix request, the quality filter and the dropouts above
> remain ruled out.

---

## 4. The distance shortfall: resolved — **we are wrong, not the odometer**

RaceChrono's full lap tables arrived on 2026-11-02 and settle it. They were not in the
CSV exports (§5); they are in the app.

| | S1 07:25 | S2 08:05 | S3 08:52 |
|---|---|---|---|
| RaceChrono timed laps | 6 | **13** | **9** |
| best lap | 1:03.36 | 1:00.24 | 1:00.32 |
| its lap distance | 0.88–0.91 km | 0.86–0.92 km | 0.86–0.92 km |
| **RaceChrono session** | **9.222 km** | **12.444 km** | **10.714 km** |
| **odometer** | **8.9 km** | **12.3 km** | **10.6 km** |
| **ours** | **6.60 km** | **7.66 km** | **6.67 km** |

**RaceChrono and the trip meter agree to 1–4 %.** Two independent references, one of
them mechanical. My earlier hypothesis that the odometer over-read was wrong, and I had
put it at about even odds; it is now excluded.

### It does not even need RaceChrono's distance

The strongest form of the argument uses only its lap **count** and lap **times**, plus
the circuit's own surveyed length:

> Session 2 holds **13 timed laps**. The circuit is 812 m by OSM survey. Thirteen laps
> is therefore **at least 10.6 km**, before the out lap and the in lap. Our total for
> the whole session is **7.64 km**.
>
> Session 3 holds **9 timed laps** — at least 7.3 km. Our total is 6.69 km.

You cannot go round an 812 m loop thirteen times and record 7.6 km.

### Where it is lost: the speed channel, while riding

Binned by satellites used, over **all** fixes (the correction in §3):

| satellites | share of session | our mean speed | speed implied by our own positions |
|---|---|---|---|
| 20+ (stationary, paddock) | 24 % | 3.3 km/h | 4.6 km/h |
| 14–19 | 13 % | 27.0 km/h | 31.4 km/h |
| 10–13 | 20 % | 34.0 km/h | 39.5 km/h |
| 7–9 | 26 % | 31.0 km/h | 37.7 km/h |
| 4–6 | 17 % | 29.3 km/h | 34.0 km/h |

While riding we report **29–34 km/h**. RaceChrono's lap times and distances put the
real figure at **52 km/h** (0.88 km in 61 s). We are low by about 40 %.

**And it is not only the speed channel.** The speed implied by differencing our own
reported *positions* is 31–40 km/h — also far below 52. The position stream is
travelling a shorter path than the motorcycle did. That is why the trajectory looks
like a shrunken tangle inside the circuit rather than a lap of it.

**Both come from the same place.** Position and Doppler velocity are two outputs of one
degraded solution computed from 8 satellites. When the solution collapses, the engine
smooths — and a smoothed path is a *shorter* path, with corners cut and speed sagging.

Dropouts are **not** the mechanism: across every gap longer than 2.5 s we credited 248 /
1133 / 1666 m against a straight-line 239 / 1085 / 1559 m between the gap edges. The
trapezoid integrates across a gap correctly. The loss is spread through the riding, not
concentrated at the holes.

### The one thing still unexplained

**How RaceChrono got it right on the same phone at the same moment.** It read the same
receiver — over the window its export covers, the two apps' positions differ by a median
of 2.5–8.2 m — and yet its session distances match a mechanical odometer to 1–4 %.

Three candidates, none tested:

| | Confidence | How to test |
|---|---|---|
| It uses the **fused provider** (GNSS blended with the phone's own inertial sensors) rather than raw `GPS_PROVIDER`, so it dead-reckons through the signal collapse | ~45 % | log both providers simultaneously for one session |
| It requests a **higher update rate**, keeping the GNSS engine in continuous tracking instead of letting it duty-cycle | ~30 % | request 5–10 Hz and compare |
| It computes its own velocity from **raw GNSS measurements** rather than trusting the chipset's solution | ~25 % | this is our phase 2 either way |

The third is the one we were going to build anyway, and §6 of our own `tdb inspect`
output is the reason to expect it to work: **the receiver was tracking 43 satellites per
epoch while using 8 in its position solution.** There is far more signal in the raw
measurements than the chipset's PVT is making use of.

## 5. The reference data, and what it took to get it

RaceChrono's three **CSV exports** each stop at **elapsed_time 121.0 s** — 2420 rows,
all of them before or at the very start of riding. They are not a lap-time reference
and not a distance reference.

They were still worth having, for the one thing they prove: over the window they cover,
the two apps' reported positions differ by a median of 2.5 / 4.1 / 8.2 m. Both were
reading the same receiver, so our fix request is not the difference between us.

**The lap tables are in the RaceChrono app, not in the export**, and they are what
resolved §4: lap count, lap times, per-lap distance and session distance for all three
sessions. Screenshots on 2026-11-02.

**For the next trackday the CSV export must cover the whole session**, or the comparison
gate in [11 §5](11-engineering.md) still has nothing to run against — and nothing can be
wired into CI from a screenshot.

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

### Group B — get a usable velocity at all

Reordered on 2026-11-02, once §4 showed the speed channel is 40 % low while riding.
Lap timing is downstream of this: an algorithm cannot recover distance the input never
contained.

**B0 comes first because it is cheap and it might be a one-line fix.** RaceChrono, on
the same phone at the same moment, measured the distance correctly. Until we know how,
we may be building a Kalman filter to solve a problem that a different
`LocationRequest` solves for free.

| # | Change | Why it is the answer |
|---|---|---|
| **B0** | **Log `GPS_PROVIDER` and the fused provider side by side for one ride**, plus a run at 5–10 Hz, and compare distance against a known route. One hour, no trackday. | §4 names three candidates for how RaceChrono succeeded and this test separates them |
| B1 | **Phase 2 — TDCP velocity.** Carrier phase is present and valid in all three sessions, and `tdb inspect` reports the receiver **tracking 43 satellites per epoch while using 8 in its fix**. Computing velocity ourselves from the raw measurements bypasses the chipset's collapsed solution entirely. This is no longer a phase in a list; it is the critical path. | the signal is in the log, the chipset is throwing it away |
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
