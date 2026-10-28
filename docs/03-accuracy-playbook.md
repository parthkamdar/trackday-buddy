> **Background research, and parts of it are now wrong.** Written before the project
> constraints were set, and kept for the analysis rather than as a plan.
>
> Read this first, because the document below does not know it:
>
> - **The phone rides in the rider's pocket and is never mounted to the motorcycle**, so
>   the IMU measures a torso. **Lean angle, bike roll rate, trail braking and the g-g
>   diagram are impossible**, not merely hard, and any passage here estimating them from
>   a mounted IMU describes something we cannot build
>   ([ADR 0004](decisions/0004-no-live-ui-body-carried-phone.md),
>   [13](13-metrics-feasibility.md)).
> - **There is no ESKF.** With no usable attitude there is nothing to propagate inertially;
>   stages that rely on one are replaced by carrier-phase velocity and a backward smoother
>   ([11 §4](11-engineering.md)).
> - **There is no live UI at all** — no lap board, no voice, nothing on track.
> - Also out of scope throughout: external hardware, video, audio RPM, cars, and a Python
>   desktop analyser.
>
> [00-principles.md](00-principles.md) is binding. [10](10-product-spec.md),
> [11](11-engineering.md) and [13](13-metrics-feasibility.md) are the plan.

# 03 — How to beat them on accuracy

Twelve levers, ordered by **return on effort**. The first six are where almost all the
gain is. None of them requires buying hardware.

---

## 1. Treat Doppler velocity as your primary channel, not position

The GNSS chipset computes velocity from the **Doppler shift** of the carrier, not by
differentiating position. These are completely different error regimes:

| | typical error |
|---|---|
| Position | 2–5 m |
| Position differenced over 1 s | ~3–7 m/s of noise — useless |
| Doppler velocity | **0.05–0.2 m/s** |

So: never differentiate position to get speed. And conversely, **integrate velocity to
get displacement** between fixes — over one second the integrated-velocity displacement
is good to a few centimetres, far better than the 2–5 m absolute position. Position
anchors you globally and slowly; velocity carries all the fast information.

This one change alone makes every derived channel (`a_x`, corner radius, distance along
track) dramatically cleaner.

> Caveat worth knowing: at least one study found a constant Doppler bias on some
> Android handsets that needed removing. Estimate and subtract a per-session bias; your
> own lap-closure condition (you end where you started) is a free calibration.

---

## 2. Log raw GNSS measurements and disable duty cycling

`GnssMeasurementsEvent` gives you, per satellite: pseudorange, pseudorange rate,
accumulated delta range (carrier phase), C/N0, constellation and carrier frequency.
Mandatory from Android 10. On Android 12+, `GnssMeasurementRequest.Builder` lets you ask
for **full tracking** (no duty cycling) and `intervalMillis = 0` for the fastest rate the
chipset will give.

What this buys you:

- **Measurements often arrive faster than the 1 Hz fix.** You may get 5–10 Hz of raw
  data on a chipset that only hands the OS 1 Hz positions. Compute your own PVT.
- **TDCP velocity** (time-differenced carrier phase) — more accurate than Doppler when
  carrier lock holds, though less available. Use it when available, fall back to Doppler.
- **C/N0 per satellite** lets you detect and down-weight multipath (pit buildings,
  grandstands, tree lines, that one bridge).
- **Dual-frequency L1+L5** on most phones since ~2018. L5 is markedly more
  multipath-resistant. Prefer it; weight L1 down when both are present.

Be honest about the ceiling: smartphone carrier phase suffers cycle slips and the
antenna is poor, so **phone RTK is not realistic**. Don't plan around centimetre-level
*absolute* position. Plan around excellent *relative* accuracy, which is what coaching
needs.

---

## 3. Tight GNSS/IMU fusion (error-state Kalman filter)

This is the big one. A 15-state ESKF:

```
state error:  δp (3)  δv (3)  δθ (3)  b_a (3)  b_g (3)
propagate:    at IMU rate (200–500 Hz) using strapdown mechanisation
update:       at GNSS rate with position + Doppler velocity
```

Plus two things that matter enormously on a motorcycle:

- **Mounting rotation estimation.** You do not know how the phone is bolted to the bike.
  Add the device→body rotation to the state (or solve it in a pre-pass from
  straight-line accelerations plus the constraint that mean roll over a full lap ≈ 0).
  Get this right and the phone can be mounted at any angle you like.
- **Non-holonomic constraints.** A motorcycle's lateral and vertical velocity in the
  body frame are ≈ 0. Feed those in as pseudo-measurements at IMU rate. They are nearly
  free and they massively constrain the attitude solution between GNSS updates.

Output: **position, velocity and full attitude at 200+ Hz**, with no lag. A 1 Hz phone
GPS now behaves better than a 25 Hz standalone logger, because the IMU is filling in the
dynamics rather than a spline pretending to.

---

## 4. Run a backward smoother — the unfair advantage

RaceChrono and LapTrophy must run causally: they show you a number while you are riding,
so they can only ever use the past. You are analysing in the paddock afterwards, so you
can use the future too.

Run the ESKF forward, store every state and covariance, then run an **RTS
(Rauch–Tung–Striebel) fixed-interval smoother** backwards over the session. Typical
result: error roughly halved, all filter lag removed, and transients (a GNSS outage
under a bridge, a dropped fix) reconstructed from both sides instead of just recovered
from after.

This is free, it is a hundred lines of code on top of the filter you already wrote, and
it is structurally impossible for a live app to do.

---

## 5. Build the track map from your own laps

You drive the same tarmac 40 times in a session. That redundancy is pure signal and both
apps discard it.

1. Rough-align all laps by arc length.
2. Average them into a **centreline**: a dense `(s → lat, lon, heading, curvature)`
   polyline.
3. Register each individual lap to the centreline (ICP, or just a 2-D rigid+slow-drift
   fit of `n(s)` residuals).
4. The per-lap residual you take out *is* the slowly-varying GNSS bias. Remove it.

Afterwards, lap-to-lap *relative* line accuracy lands in the **tens of centimetres**,
even though absolute accuracy is still metres. Since coaching is entirely about relative
line, this is exactly the accuracy you need and nobody sells it to you.

Bonus: the averaged centreline, with curvature, gives you an automatic corner
segmentation for free — corners are the regions where |curvature| exceeds a threshold.

---

## 6. Compute the line crossing from the continuous state

With the smoothed 200 Hz trajectory, don't interpolate between fixes. Define the signed
perpendicular distance to the finish line `d(t)` and solve `d(t) = 0` by bisection or a
local cubic fit. Crossing-time uncertainty drops from tens of milliseconds to
**single-digit milliseconds**, dominated by the residual position bias rather than the
sample rate.

Then apply the same thing to all 250 micro-sector boundaries. That's what makes
micro-sector deltas meaningful rather than noise.

---

## 7. Get the timestamps right (the boring one that silently ruins everything)

- Use `SystemClock.elapsedRealtimeNanos()` as the **only** clock. It is monotonic and it
  is the one clock `SensorEvent.timestamp` and `Location.getElapsedRealtimeNanos()` can
  both be expressed in. Never use wall-clock time.
- Android sensor timestamps are famously inconsistent between vendors — some report the
  sample instant, some the delivery instant. Estimate a constant per-sensor latency
  offset in a calibration pass (shake the phone, cross-correlate accel against the GNSS
  velocity derivative on a known hard braking event) and store it per device.
- Log the raw timestamps untouched. Correct in post, never in the logger. If you bake a
  correction into the logger you can never un-bake it.
- A 20 ms accel/gyro misalignment at 150 km/h is 0.8 m of position error through the
  filter. It matters.

---

## 8. Sample the IMU as fast as the hardware allows

`SENSOR_DELAY_FASTEST` as a floor; use `SensorDirectChannel` (hardware FIFO, shared
memory) on devices that support it for 200–800 Hz with low jitter and no risk of the
Android main loop dropping batches. Set the sensor batch/FIFO so you're not woken per
sample. Drop nothing — a gap in the gyro is a permanent hole in the attitude solution.

---

## 9. Use the barometer for everything vertical

GNSS height is 2–3× worse than horizontal and drifts. A barometer gives **relative**
altitude good to a few centimetres over minutes. Fuse it as a vertical constraint and
you get:

- a clean elevation profile of the circuit, averaged over all your laps
- gradient, which you need to correct longitudinal g (otherwise a downhill braking zone
  reads as weak braking and an uphill exit reads as weak drive)
- suppression of the vertical wander that otherwise leaks into the attitude solution

Handle the slow pressure drift over a session with a per-lap bias state.

---

## 10. Mount it properly

No filter fixes a phone flopping around in a tank bag. You want a rigid mount with a
vibration-isolating interface — handlebar mounts transmit enough high-frequency buzz to
saturate the accelerometer and alias into the band you care about. A tail-section or
subframe mount is usually quieter than the bars.

With mounting-rotation estimation (lever 3) the *orientation* doesn't matter. The
*rigidity* absolutely does.

---

## 11. Validate against ground truth, every time

Build this in from day one, not after you've convinced yourself it works:

- Run your logger **and** RaceChrono simultaneously on the same session. Compare lap
  times. A consistent offset is fine (different line definitions); scatter is a bug.
- A cheap 10/25 Hz external receiver (RaceBox Mini, or a u-blox M10/F9P over USB-OTG)
  is the best £100 you can spend on this project — not to use in anger, but as a
  reference to validate the phone-only pipeline against.
- Keep a **regression corpus**: a handful of recorded raw sessions committed as test
  fixtures, with expected lap times. Every change to the filter reruns against them. You
  will break things subtly and this is the only way you'll notice.
- Cross-validate internally: compute lateral g two ways (`v·ψ̇` and body-frame
  accelerometer) and alarm when they diverge. Check lap closure — the integrated
  trajectory should return to its start.

---

## 12. Know what you cannot claim

Keeping yourself honest is part of the accuracy work:

- **Absolute position**: metres, not centimetres. Phone RTK is not happening.
- **Absolute lap time**: ±0.02–0.05 s after all of the above, limited by the residual
  position bias at the line. Better than the apps' ±0.05–0.15 s, not a transponder.
- **Relative, within-session**: this is where you win — tens of centimetres of line,
  ~1° of lean, ~0.01 s of micro-sector delta.
- **Lean angle**: ~1° with a good mount and a converged filter, degrading when GNSS
  drops out for long (gyro bias walks).
- **Audio RPM**: good on straights, degrades under wind noise at speed.

Report uncertainty alongside every number. "Corner 4 cost you 0.21 ± 0.03 s" is a
usable statement; "0.213 s" is a lie with a decimal point.

---

## Expected end state

| | RaceChrono / LapTrophy (phone only) | This pipeline (phone only) |
|---|---|---|
| State rate | 1 Hz | 200–500 Hz |
| Speed | chipset Doppler, 1 Hz | Doppler + IMU fused, smoothed |
| Lap time repeatability | ±0.05–0.15 s | ±0.02–0.05 s |
| Micro-sector delta | not available | ~±0.01 s at 10 m resolution |
| Line, lap-to-lap | metres | tens of cm after map registration |
| Lean angle | GPS-only estimate, lagged and smoothed | ESKF, ~1°, no lag |
| Attitude, pitch, slip | none | yes |
| Corner segmentation | manual sectors | automatic, from curvature |
| Time-loss attribution | none | per corner, per phase |

---

## Sources

- [Android — Raw GNSS Measurements](https://developer.android.com/guide/topics/sensors/gnss)
- [`GnssMeasurementRequest.Builder` — full tracking, interval](https://d.android.com/reference/kotlin/android/location/GnssMeasurementRequest.Builder)
- [Characterisation and position-aiding performance of Doppler observation from Android smartphones](https://cambridge.org/core/journals/journal-of-navigation/article/characterisation-and-positionaiding-performance-analysis-of-doppler-observation-from-android-smartphones/B5163AAD5F99C885E4ADB5F27DD93B75)
- [Precise position estimation using smartphone raw GNSS data — two-step optimisation (TDCP vs Doppler availability)](https://pmc.ncbi.nlm.nih.gov/articles/PMC9919037)
- [Smartphone GNSS limitations: duty cycling, antenna quality, cycle slips (Sensors, 2022)](https://pmc.ncbi.nlm.nih.gov/articles/PMC9788430/)
- [Smartphone carrier-phase quality / RTK feasibility — Univ. der Bundeswehr](https://athene-forschung.rz.unibw-muenchen.de/doc/126165/126165.pdf)
- [Mimmo & Zanzi — lean angle estimation, GNSS + IMU observer, track-validated](https://arxiv.org/pdf/2302.06265)
