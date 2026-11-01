# What we measured

Reference, not status. Every number here came from a real probe, a real ride or a real
file, and most of them are cited from source or from another document — so this is the
place they live rather than `STATUS.md`, which is about where the work is right now.

**Nothing in here is an assumption.** Where something is assumed it says so.

## What the ride data showed


Analysed with `tdb inspect`, `tdb fixes` and `tdb imu` over both sessions.

### 1. Horizontal accuracy is quantised, speed accuracy is not

Across 1,294 fixes, `horizontalAccuracyM` takes **nine distinct values** and no others:

```
3, 4, 6, 8, 12, 16, 24, 32, 48, 96 m      (a ladder of roughly 1.5x steps)
```

`verticalAccuracyM` is mostly a flat 3.00. But `speedAccuracyMps` is continuous —
0.40, 0.42, 0.47, 0.65, 1.27 — and so is `bearingAccuracyDeg`.

Both degrade under motion, and the moving numbers are the honest ones: speed accuracy
median **0.58 m/s** while riding against 0.18 m/s stopped, heading **10°**, position
bucket 8–24 m against 6–8 m. This was a night ride between buildings, close to the worst
case for multipath; a kart track with open sky should be markedly better, but not until
measured.

So the Broadcom chipset reports position accuracy as a **coarse quality bucket, not an
error estimate**. The median "8.00 m" in `tdb inspect` is a bucket label; true error is
very probably much better. Two consequences, both load-bearing:

- **Never feed `horizontalAccuracyM` into the filter as a measurement variance.** It
  cannot carry that meaning. It is usable as a three-or-four-level quality gate and
  nothing finer.
- **The Doppler channel is the one with a real covariance**, which is what doc 03 §1
  assumed on other grounds. This moves TDCP from "worth building" to "the main event".

### 2. The accelerometer scale is correct to ~0.02%

Mean |a| over settled 100 s blocks: **9.765–9.797 m/s²**. Local gravity at 12.98°N and
900 m is **9.780 m/s²**. That validates units, axis scaling and the whole write path at
once, and it is the cheapest standing check we have — `tdb imu` emits a magnitude column
for exactly this.

### 3. The first gyro sample of a session is garbage

Sample 0 of the 22:20 session reads **17.96 rad/s** — 1,029 °/s, and *above the
sensor's own ±17.45 rad/s range*. A registration transient, not a reading. Everything
after it is sane. **Any consumer of the IMU must discard leading samples.** Less
consequential than it was now that no attitude filter runs on this data, but it is a
property of the capture and it will bite whatever reads it next.

### 4. Vibration sits at 5–20 Hz, with almost nothing above 50 Hz

Accelerometer spectra over two 15 s stretches at 30–55 km/h: energy 5–20 Hz is **~60x**
that of 20–50 Hz, and 100–250 Hz is negligible. No clipping anywhere — peak 41.5 m/s² of
78.45 available, gyro peak 8.8 rad/s of 17.45.

500 Hz is therefore comfortable, with real headroom. **But both rides were body-carried**
— session 1 in a trouser pocket, session 2 in a thigh bag — so this is the spectrum of a
mechanically isolated phone, not of one bolted to a motorcycle. It cannot stand in for
the mounted case. See finding 6.

### 6. Neither ride can yield a lean angle, and we can measure by how much

Taking the 1-second mean of the accelerometer gives the gravity direction: vibration
averages out, orientation remains. Restricted to **seconds where GNSS says the bike was
stopped**, any change in that direction is the phone moving relative to the bike —
cornering and braking are excluded by construction.

| | stationary seconds | median change per second | p90 | max |
|---|---|---|---|---|
| session 1, trouser pocket | 30 | **14.5°** | 57.4° | 67.2° |
| session 2, thigh bag | 929 | **1.09°** | 11.6° | 54.0° |

A rigidly mounted phone at rest should show a small fraction of a degree. The pocket was
tumbling. The thigh bag is an order of magnitude better and still moves more in one
second than the entire ±1.5° lean-angle budget in [10](10-product-spec.md).

**Lean angle, the headline metric, requires a rigid mount. No filter recovers bike roll
from a phone rotating independently of the bike**, because the information is not in the
data. What survives body carriage is everything GNSS-derived — lap and sector times,
speed, line, braking points — which is all of Phase 1 and most of Phase 2. Both sessions
are fully usable for that work.

Worth noting as a fallback rather than a plan: lean can also be estimated kinematically
from speed and path curvature alone, `atan(v²/gR)`, with no IMU attitude at all. It
ignores rider hang-off, camber and suspension, so it is a coarser number with a wider
uncertainty — but it degrades honestly and would let a bag-carried phone still say
something. Worth a decision in Phase 4, not before.

**The mount is now a required field** on the capture screen, remembered between
sessions. A session that does not say how the phone was held cannot be compared with any
other, and these two only revealed it because the question was asked afterwards.

### 5. The probe under-reported the fix rate by half — fixed

The 21:55 profile says `measuredFixRateHz: 0.48`. Both capture sessions say **1.00 Hz**,
from identical `requestLocationUpdates` calls. The probe was wrong, not the receiver.

Cause: fixes and measurement epochs shared one observation window, and that window began
at *whichever arrived first*. A receiver emits raw measurements as soon as it is tracking
satellites, seconds before it has enough of them to solve a position — so the window
opened on the first measurement epoch and then divided 15 fixes by a 29 s span that
began ~14 s before the first fix existed. Exactly half, which is what made it look real.
`timeToFirstFixSeconds: 7.85` was mislabelled for the same reason: it was time to first
*measurement*.

Each channel now gets its own first-to-last span, and TTFF is stamped from the first
actual fix. This is the third probe bug of the same family — a measurement that is wrong
in a plausible direction and has no test. Phase 1 should give the probe a replayable
fixture so these stop being found by eye.

## What a real RaceChrono session at Aruani showed


Seen 2026-10-29, from a previous Aruani session on Parth's own phone. **RaceChrono's lap
detection failed on it, and not subtly.**

| | |
|---|---|
| session distance, its own figure | 9.224 km |
| Aruani lap length (OSM) | 812 m |
| **laps actually ridden** | **~11.4** |
| **laps RaceChrono reported** | **3** |

Its own per-lap distances give it away: lap 1 is 3.686 km (4.5 laps counted as one), lap
2 is 5.445 km (6.7 laps counted as one). And the **"Best lap" and "Optimal lap" of
0:32.07 are 5 metres of travel** — 0.56 km/h, the bike standing still near the trap,
triggering it repeatedly. Every headline number on that session summary is wrong.

This is the clearest evidence yet for the project's premise, and it sharpens two things:

- **Lap detection is the whole game, and it is not a solved problem we are re-doing.**
  A commercial app with years of use gets it wrong at a kart track. Phase 1's ±0.1 s
  gate against RaceChrono needs a session where RaceChrono itself worked, or the
  comparison is meaningless — worth checking its lap list looks sane before trusting it
  as a baseline.
- **It is almost certainly the trap, not the timing.** A 50 m wide bidirectional trap
  with no bearing, sitting off the racing line, will catch a bike in the paddock and
  miss crossings at speed. Our refusal to infer a start/finish, the derived trap width
  in [10 §2.5.1](10-product-spec.md), and the one-way flag all exist for this failure —
  and here it is in the wild.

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
| Satellites / C/N0 | 47 seen, max 46.3 dB-Hz; **17–36 used** while riding |
| Chipset | Broadcom BCM4775 (2016) |
| Time to first fix | **7.8 s** cold, with Wi-Fi A-GNSS — the hotspot plan works |
| Reported h-accuracy | **quantised to a 1.5x ladder**, not an error estimate |
| Reported speed accuracy | continuous; **0.58 m/s moving**, 0.18 m/s stopped |
| Reported heading accuracy | continuous; **10° median while moving**, p90 26° |
| Thermal at idle | status 0, headroom 0.59 → 0.62 |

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

- **TDCP velocity is now the whole ballgame**, not a nice-to-have. ADR is available,
  which doc 03 §2 treated as unlikely on a phone. With no IMU attitude, carrier-phase
  velocity plus a backward smoother is the only thing standing between one 1 Hz fix and
  the next, and every Group A and B target depends on it.
- **L5 matters at Aruani Grid**, where fences and buildings are close.
- **The 500 Hz IMU is now largely surplus.** It was the case for the ESKF; with the
  phone in a pocket it cannot be used for attitude or position. Keep logging it — it is
  cheap, it is raw, and braking-onset detection still uses it — but nothing load-bearing
  rests on it any more.
- The gyro's missing FIFO means a scheduling stall loses samples outright. The writer
  thread must never block, and this is a thing to watch in the phase-6 thermal work.

## Two findings that change how laps are measured


Both came out of simulating a session on Aruani's real OSM geometry on 2026-10-29, with
the position noise the Note 10 actually reports.

### Distance must come from speed, never from summing positions

Adding up the straight lines between fixes is the obvious method and is badly wrong once
the positions are noisy — noise does not cancel when lengths are added, because a random
walk is longer than the line through it. Measured on a simulated 809 m lap:

| position noise | summing the gaps | integrating speed |
|---|---|---|
| 0 m (perfect) | −1.3% | **+0.1%** |
| 2 m | +0.5% | **+0.1%** |
| 5 m | +10.7% | **+0.1%** |
| **8 m — what the Note 10 reports while moving** | **+30.8%** | **+0.1%** |

This is [03 §1](03-accuracy-playbook.md) — Doppler speed is the primary channel, not
position — with a number attached for the first time.

**It means a figure already reported here was wrong.** The 21.7-minute road session was
described as 2.56 km; it is **1.92 km**, and the pocket session is 1.82 km rather than
2.1 km. Both were overstated by about a third by exactly this effect. Corrected above,
and pinned by a test that also checks the wrong method still fails, so the reason stays
on record.

### A timing gate must be sized for the receiver, not just the track

[10 §2.5.1](10-product-spec.md) said trap width scales with track width. That is half the
rule. A gate also has to be wide enough that a noisy position still lands inside it, and
Aruani's imported 15 m trap is not. Eight laps simulated, laps correctly detected:

| gate width | 5 m noise | 8 m noise | 12 m noise |
|---|---|---|---|
| 20–25 m | 7 of 7 | 6 | 4 |
| 30–35 m | 7 of 7 | 7 of 7 | 6 |
| **40–45 m** | **7 of 7** | **7 of 7** | **7 of 7** |
| 50–60 m | 7 of 7 | 7 of 7 | 5 |

Too narrow and crossings are missed, merging two laps into one — at 15 m and 8 m noise,
that produced a 1:41 "lap" of 1608 m, correctly flagged as too long but still wrong. Too
wide and the gate starts catching the circuit somewhere else.

**`tracks/aruani-grid.tdbtrack` is now 42 m**, the middle of the working window, with
20 m of clearance to the nearest other part of the track measured from the OSM
centreline. **The line has not moved** — only its length — so lap times are unaffected;
what changes is whether a crossing is seen at all.

It also means RaceChrono's 50 m default, which this project called "nonsense on a 7 m
kart track", is better reasoned than it looked: it is sized for the receiver. The
criticism was right about the tarmac and wrong about the measurement.

## Phase 2's capture blocker — resolved 2026-10-29 by log format v2


Found 2026-10-29 while scoping Phase 2. **We log carrier phase but not the two things
needed to use it.**

TDCP recovers velocity by differencing each satellite's carrier phase between epochs.
The change in range to satellite *i* is `-e_i · Δr + cΔdt`, so solving for the motion
`Δr` needs the **line-of-sight unit vector `e_i`** to every satellite, and a consistent
**receiver clock**. We log `accumulatedDeltaRangeM` and `adrState` — the hard-won part —
and neither of the two things that turn them into a velocity:

| needed | Android source | logged? |
|---|---|---|
| satellite azimuth / elevation → LOS vectors | `GnssStatus` | **no** |
| receiver clock (`timeNanos`, `fullBiasNanos`, `biasNanos`, drift) | `GnssClock` | **no** |

Satellite geometry could alternatively come from broadcast ephemeris, which means
decoding `GnssNavigationMessage` or downloading IGS products — both far more work than
logging the azimuth and elevation the receiver already computes.

**The consequence is about timing, not difficulty.** A session recorded without these is
permanently unusable for TDCP: the information is not in the file and cannot be
recovered. So if the Aruani session is captured on the current build, it will time laps
and draw maps and be useless for Phase 2 — and Aruani is a two-hour round trip.

**Fixed.** Format v2 adds `GNSS_STATUS` (per-satellite azimuth, elevation, C/N0, flags)
and `GNSS_CLOCK` (time, biases, drift, leap second, and the hardware discontinuity
count that says when phase continuity broke). Thermal headroom rode along. The reader
branches on the file's own version, so the two committed v1 fixtures keep reading.

`tdb inspect` now prints a **RAW GNSS PROCESSING** block saying whether a session can
support carrier-phase work, and says loudly when it cannot — a property of the recording,
not of the code.

**Capture the Aruani session on this build or later.** A v1 recording is permanently
limited to the chipset's own position solution.

## Field notes


- **The Note 10 has no SIM — that is this device's property, not the product's.**
  Most riders will use their daily phone with a SIM, and since the phone rides in a
  pocket rather than clamped to the bike, there is no reason to keep a sacrificial
  handset for it. **Nothing may assume airplane mode**
  ([ADR 0006](decisions/0006-satellite-backdrop-with-an-offline-data-layer.md) —
  an earlier version of this note got generalised into a product constraint and drove a
  map decision the wrong way).
  No SIM does not affect accuracy — GNSS is receive-only and a fix is a fix. What a
  network buys is A-GNSS: cached ephemeris that cuts time to first fix from 30–60 s to a
  few seconds, measured at **7.8 s** here over Wi-Fi. On a phone with a SIM it is simply
  always quick.
  **Corrected 2026-11-02:** this note used to end "we read `GPS_PROVIDER` directly and
  never the fused or network provider, so no Wi-Fi or cell positioning enters the data
  either way." The first half stopped being true with
  [ADR 0014](decisions/0014-record-two-location-providers-at-once.md), which registers
  `FUSED_PROVIDER` alongside it. The second half was never measured: whether the
  platform's fused provider draws on Wi-Fi or cell positioning on the Note 10 is
  **unknown**, and if it does, its stream is not equivalent offline. So the B0
  comparison ride is ridden with the network up — not because recording needs it, but so
  that connectivity is not a difference between the two streams being compared.
  **Confirmed on 2026-10-28:** with a hotspot connected, first fix came in **7.8 s**.
- **Night makes no difference.** GNSS is radio, not optical. Ionospheric delay is
  slightly lower at night and the phone runs cooler. Sky view is what matters.

## Aruani's start/finish, corroborated

Everything else below is standing context. What follows is standing context: decisions that are settled but
worth not relitigating, and one known limitation we chose to live with.

`tracks/aruani-grid.tdbtrack` is imported and has **"New trap"** assigned as the
start/finish — 12.877388, 77.743318, 15 m wide, bearing 271°, one-way.

**Corroborated against OpenStreetMap on 2026-10-29, so this is no longer an open
question.** Aruani Grid is in OSM as an 812 m closed `highway=raceway` loop. Measured
against that centreline:

| trap | distance from centreline | bearing | width |
|---|---|---|---|
| **"New trap"** (assigned) | **2.8 m** — on the track | 271° | 15 m, tuned |
| "New trap (1)" | **24.7 m** — off the track | none | 50 m, RaceChrono's default |

2.8 m on a ~7 m kart track puts it on the racing surface; 24.7 m puts the other one in
the infield. Combined with the assigned trap being the only one carrying a bearing, a
tuned width and a one-way flag, the assignment is right. Strictly this proves the trap
is *on the track* rather than specifically at the start/finish — but the other candidate
is an untouched default sitting off the circuit, so there is nothing left for it to be.
The first Aruani session settles it visually anyway.

**The thermal channel logs status only, not headroom** — a step function that reads 0
right up until the phone is already throttling, where headroom is the continuous 0–1
ratio that shows it coming. **Deliberately not fixed**: a track session is 20–30 minutes
and the phone comes out of the suit and charges between runs, the 21.7-minute fixture
held status 0 throughout, and `tdb inspect` reports the histogram so throttling would
show up in the data afterwards. Worth doing when the log format is opened for another
reason; not worth opening it for this. See **Next**.

## What the first `:app` build turned up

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

---

## Aruani Grid, 2026-11-01 — the receiver under a racing rider

Three sessions, Note 10, phone in a **trouser** pocket. Full analysis in
[17-first-trackday-rca.md](17-first-trackday-rca.md); the measurements themselves:

**The receiver loses about 70 % of its satellites when track riding starts, and gets
them back when the bike stops.** Session 1, by two-minute block:

| minute | satellites | median h-accuracy | median speed accuracy |
|---|---|---|---|
| 0–6, stationary | 23–26 | 6 m | 0.2–0.4 m/s |
| 6–16, riding | 9–12 | 16–24 m | 0.9–1.3 m/s |
| 16–17, stopped | 22 | 6 m | 0.05 m/s |

The same shape in all three sessions. Across sessions 2 and 3 the median horizontal
accuracy while riding was **24 m** and the p90 was **48 m**, against the 8 m this phone
reports on a road. Fix loss against a 1 Hz expectation: 3 %, 13 %, **24 %**.

**It is not the pocket on its own.** The 34-minute ride to the circuit that morning,
same phone, same pocket, recorded 1998 fixes in 2025 s at 8 m median accuracy with 8
dropouts. Upright road riding does not reproduce it.

**Reported horizontal accuracy is a coarse ladder**, confirmed again: only 2, 4, 6, 8,
12, 16, 24, 32 and 48 appear in 2648 track fixes, and 48 is the ceiling.

**The Doppler distance channel is sound at 8 m accuracy.** On the ride to the circuit,
speed-integration and chord-summing agree to **3 %** over 22 km (22.19 vs 22.86 km),
against a straight-line distance of 16.31 km — a road circuity of 1.36. The arithmetic
is not the problem; the input is.

**At the track, distance under-reads by 30–40 %.** Ours 6.60 / 7.66 / 6.67 km against
RaceChrono's own lap tables (9.222 / 12.444 / 10.714 km) and the bike's trip meter
(8.9 / 12.3 / 10.6 km), which agree with each other to 1–4 %. Session 2 alone holds 13
RaceChrono-timed laps of an 812 m circuit — at least 10.6 km — where we recorded 7.64.

**The speed channel loses about 40 % while riding.** Over all fixes, binned by
satellites used: 3.3 km/h at 20+ satellites (stationary), then 27.0, 34.0, 31.0 and
29.3 km/h at 14–19, 10–13, 7–9 and 4–6. RaceChrono's lap times put the real figure at
about **52 km/h**. The speed implied by differencing our own reported positions — 31 to
40 km/h — is also far short, so the position stream is travelling a shorter path than
the motorcycle did.

> An earlier revision of this file claimed the opposite, from a test that conditioned
> on fixes already moving faster than 3 m/s. That excluded exactly the fixes where the
> estimate had collapsed. Corrected 2026-11-02.

**Dropouts are not where the distance goes.** Across every gap longer than 2.5 s we
credited 248 / 1133 / 1666 m against a straight-line 239 / 1085 / 1559 m between the
gap edges.

**The receiver tracks far more than it uses.** 43 satellites per epoch carry valid
carrier phase while the position solution uses 8 — which is the reason to expect TDCP
to beat the chipset's own velocity.

**Two apps on one phone see the same receiver.** Over the 121 s that RaceChrono's
export overlaps our log, the median difference between the two apps' reported positions
is 2.5 / 4.1 / 8.2 m. **How RaceChrono then produced a correct distance from it is
unmeasured** — three candidates in 17 §4, and an hour's riding separates them.
