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

# 02 — What you can actually measure with a phone on a bike

No ECU. No CAN bus. One Android phone, optionally a cheap BLE/USB GNSS module later.

The catalogue below is ordered by **what it costs you to get it**, not by how exciting it
sounds. Each entry lists the inputs, the maths, and an honest confidence note.

---

## 0. The raw sensor inventory

| Source | Typical rate | Typical quality | Notes |
|---|---|---|---|
| GNSS position | 1 Hz | 2–5 m horizontal, 5–10 m vertical | duty-cycled unless you ask for full tracking |
| GNSS velocity (Doppler) | 1 Hz | **0.05–0.2 m/s** | an order of magnitude better than differentiating position — the most under-used channel on the phone |
| GNSS bearing | 1 Hz | ~1° at speed, garbage below ~2 m/s | |
| Raw GNSS measurements | chipset rate | pseudorange, pseudorange-rate, ADR (carrier phase), C/N0, per satellite | mandatory on Android 10+; ADR availability is chipset-dependent |
| Accelerometer | 100–500 Hz | ~0.01 m/s² noise, bias drifts with temperature | |
| Gyroscope | 100–500 Hz | ~0.01 °/s noise, bias drift is the enemy | |
| Magnetometer | ~50 Hz | heavily disturbed near an engine | use only as a weak heading prior, if at all |
| Barometer | ~25 Hz | **relative** altitude to a few cm over minutes | absolute is useless, relative is excellent |
| Microphone | 44.1 kHz | | engine RPM lives here |
| Camera | 30–60 fps | | video overlay, and optical flow if you ever want it |
| BLE | — | heart rate straps, TPMS, external GNSS | |

The two headline facts: **Doppler velocity is far better than you think**, and the
**IMU runs 200× faster than the GPS**. Everything good follows from those two.

---

## Tier 1 — Timing

### Lap time
Interpolated crossing of the start/finish segment. See
[01-how-they-work.md §1.3](01-how-they-work.md). With the fused 200 Hz trajectory from
[03-accuracy-playbook.md](03-accuracy-playbook.md), solve for the zero crossing of the
signed distance to the line on the continuous state instead of linearly interpolating
between two 1 Hz fixes.

### Sector and micro-sector times
Same mechanism, more lines. Then go further: forget hand-placed sectors and cut the lap
into **fixed 10 m slices of distance-along-track**. A 2.5 km circuit becomes 250
micro-sectors. Now `t_lap(i) - t_best(i)` is a 250-point vector that tells you exactly
where the time went, with no human judgement about where a "sector" starts.

### Theoretical best / optimal lap
Sum of your best time in each micro-sector. Both apps do this at the 3-sector level,
which flatters you. At 10 m resolution it's brutal and much more informative.

### Rolling delta vs a reference lap
`δ(s) = t_this(s) - t_ref(s)`. The derivative `dδ/ds` is the interesting signal — it
tells you *where* you are losing, as opposed to the accumulated total. Plot `dδ/ds`
against track position and the problem corners light up.

### Predictive lap time
`t_ref(L) + δ(s_now)`, optionally with a decay term so an early mistake doesn't
permanently poison the prediction.

### Consistency
- std-dev of lap time across the stint
- std-dev of *micro-sector* time — far more useful: it shows which corners you are
  inconsistent in, which is usually a different set from the ones you are slow in
- a corner you are **slow but consistent** in is a technique problem; a corner you are
  **fast but inconsistent** in is a confidence/commitment problem. Different fixes.

---

## Tier 2 — Speed and kinematics

| Metric | How | Note |
|---|---|---|
| Speed | Doppler, fused with IMU between fixes | your best channel |
| Min / max / mean speed per corner and sector | trivial once segmented | |
| Longitudinal acceleration `a_x` | body-frame accel with gravity removed, cross-checked against `dv/dt` | gravity removal needs attitude — so it needs the filter |
| Lateral acceleration `a_y` | `v · ψ̇` from the fused yaw rate, or body-frame accel | on a bike these two differ and the difference is informative (see lean) |
| Jerk `da/dt` | differentiate the smoothed accel | smoothness of brake application and throttle pickup — a genuine coaching metric that no consumer app shows |
| **g-g diagram** | scatter `a_x` vs `a_y` over a lap | the friction-circle plot. The empty regions tell you what you're not using: a flat top means you never trail-brake, a narrow waist means you never combine lean with drive |
| Distance travelled | integrate fused speed | more accurate than summing position deltas |
| Elevation and gradient | barometer, bias-corrected per lap against the map | gradient-correct your longitudinal g, otherwise a downhill braking zone looks like weak braking |

---

## Tier 3 — Attitude (the bike-specific stuff)

This tier is where you leave both apps behind, and it all depends on having a real
attitude filter.

### Lean angle (roll), properly
Not `atan(v·ψ̇/g)` from 1 Hz GPS. Instead, an error-state Kalman filter with:

- gyro integrated at 200–500 Hz for the dynamics,
- the accelerometer's measured specific force as a gravity reference when the bike is
  not accelerating hard,
- GNSS velocity/course as the absolute anchor,
- an online estimate of the **device-to-bike mounting rotation** (solved from
  straight-line accelerations and the fact that sustained lean must average to zero over
  a lap),
- an online estimate of **gyro bias** (the thing that ruins naive integration).

Output: lean angle at IMU rate, with ~1° accuracy and no lag. Derived from it:

- **max lean per corner**, and left/right asymmetry (almost every rider is 3–6° shyer on
  one side; quantifying it is immediately actionable)
- **lean rate** (°/s) — how fast you flick the bike in. The difference between a fast
  rider and a slow one at turn-in is usually lean *rate*, not lean *angle*.
- **time at max lean** — long plateaus mean you're mid-corner too long, i.e. you turned
  in too early

### Pitch
Front-end dive under braking, wheelie/power-lift on exit, stoppie detection. Derived
from the same filter. Pitch angle vs longitudinal g also gives you a crude suspension
signature, consistent enough to spot a setup change.

### Yaw rate and slip
`β = (heading from integrated yaw) − (course over ground from GNSS)`. Non-zero sustained
`β` means the bike is sliding. On a trackday bike this mostly shows up as small
rear-steer on exit; the metric is noisy but a spike in it is a real event you can go find
in the video.

### Trail-braking profile — the single best bike metric here
Plot **longitudinal brake g against lean angle** through a corner entry. You get a curve
from (high brake, zero lean) at the braking point to (zero brake, max lean) at the apex.

- A square corner on that plot = you finish braking upright, then turn. Slow.
- A smooth diagonal = you're releasing brake pressure as you add lean. Fast.
- Compare the same corner across laps, and against your own best lap.

No consumer app shows this. It is the thing a riding coach is actually looking at.

---

## Tier 4 — Line and geometry

### Track-relative coordinates (s, n)
Build a centreline, then express every point as `(s, n)`: distance along the lap, and
signed lateral offset from the centreline. This is the frame that makes lines
comparable. Everything below needs it.

### Corner radius
`R = v / ψ̇`. Plot `R` against `s` through a corner:
- a flat region = constant-radius (usually the classic, safe line)
- decreasing then increasing = classic late-apex V
- two minima = double apex, intentional or not

### Apex position and apex speed
Apex = the point of minimum `R` or maximum lean (they differ slightly — the gap is
itself informative). Its `s` tells you whether you apex early or late relative to your
best lap. Early apex is the most common amateur error and this measures it directly.

### Track width usage
`max(n) - min(n)` through the corner. Are you actually using the full road on entry and
exit, or leaving a metre on the kerb?

### Line repeatability
std-dev of `n(s)` across laps. A 40-lap session gives you a confidence band around your
own line — and shows you which corners you don't have a line in at all.

### Line comparison with time attribution
Overlay two laps in `(s, n)`, colour by `dδ/ds`. You can see the geometry and the time
cost of the geometry in one picture.

---

## Tier 5 — Corner phase segmentation

Automatically cut each corner into phases, from the fused state:

| Phase | Detection |
|---|---|
| Braking point | `a_x` crosses below a threshold (e.g. −0.15 g) and stays |
| Peak brake | min `a_x` |
| Turn-in | lean rate exceeds a threshold / `R` starts falling |
| Brake release | `a_x` returns above the threshold |
| Apex | min `R`, or min speed, or max lean — log all three |
| Throttle pickup | `a_x` crosses above +0.05 g |
| Exit | lean falls below a threshold |

Once every corner is segmented on every lap, you have a tidy table: corner × lap ×
phase × metrics. **This table is the product.** Everything useful is a query over it:

- which corner costs me the most time per lap, summed over the session?
- in that corner, is the loss in entry speed, minimum speed, or exit drive?
- does my braking point move later as the session goes on (confidence), or earlier
  (fatigue, tyre drop)?
- is my throttle pickup point consistent, and how does it correlate with exit speed at
  the next straight?

### Time-loss attribution
For a given corner, decompose `Δt` against your reference lap into contributions from:
`Δt_braking` (later/earlier brake point), `Δt_minspeed` (carried corner speed),
`Δt_exit` (drive off), `Δt_line` (path length difference from the `(s,n)` trace).
These won't sum perfectly — but a decomposition that's 80% right is infinitely more
useful than no decomposition, which is what the apps give you.

---

## Tier 6 — Free extras nobody else bothers with

### Engine RPM from the microphone
Record audio alongside. Take a short-time FFT; the engine's firing frequency sits at
`RPM/60 × (cylinders/2)` for a four-stroke, plus harmonics. Track the dominant harmonic
with a pitch tracker constrained by plausible RPM dynamics. You get an RPM trace with no
ECU access at all.

Then, for free:
- **Gear detection**: cluster `RPM / speed`. The clusters *are* the gears. Label them
  once per bike and you have a gear channel.
- **Shift points and shift duration**, over-rev events, short-shifting on exit.
- **Gear choice per corner** — were you in 2nd or 3rd through that hairpin, and which was
  faster?

Caveats: wind noise at speed is brutal, and an open-class four-cylinder at 12000 rpm is
near the top of the useful audio band. Expect this to work well on the straights and
degrade mid-corner. Budget a decent wind-shielded mic position. This is a Phase-5 item,
not a Phase-1 item.

### Heart rate
A cheap BLE strap. Rider workload per corner, and a surprisingly good fatigue indicator
across a stint — your lap times usually start dropping *after* your HR recovery between
sessions degrades.

### Tyre and ambient temperature
Cheap BLE thermometers. Correlate grip-limited corner speed against tyre temp over the
first three laps and you'll finally know how many laps your warm-up actually needs.

### Stint-level trends
- lap time vs lap number — tyre drop, fuel burn, rider learning curve
- peak lean vs lap number — confidence building
- braking g vs lap number — the clearest fatigue signal there is

---

## What is genuinely out of reach without the ECU

Be realistic about this:

- Throttle position (you can infer *demand* from `a_x`, not position)
- Brake pressure (you get deceleration, not pressure, and not front/rear split)
- Engine temp, fuelling, ignition, suspension travel
- Precise gear (inferred, not read)
- Wheel speed, and therefore true slip ratio

If you later want these, the cheapest honest route on a bike is an aftermarket CAN/K-line
reader or a bolt-on IMU+GPS logger, not more phone cleverness.

---

## Sources

- [Android — Raw GNSS Measurements](https://developer.android.com/guide/topics/sensors/gnss)
- [Characterisation and position-aiding performance of Doppler observation from Android smartphones — Journal of Navigation](https://cambridge.org/core/journals/journal-of-navigation/article/characterisation-and-positionaiding-performance-analysis-of-doppler-observation-from-android-smartphones/B5163AAD5F99C885E4ADB5F27DD93B75)
- [Precise position estimation using smartphone raw GNSS data (TDCP vs Doppler)](https://pmc.ncbi.nlm.nih.gov/articles/PMC9919037)
- [Mimmo & Zanzi — real-time lean angle estimation for high-performance motorbikes (GNSS + IMU, coordinated-manoeuvre observer)](https://arxiv.org/pdf/2302.06265)
- [EKF roll-angle estimation for a motorcycle from IMU only — Univ. of Modena](https://iris.unimore.it/bitstream/11380/1200349/5/FME-Trans-2020.pdf)
