# What we can actually measure

Date: 2026-10-28 · Supersedes the metric groups in [10-product-spec.md](10-product-spec.md) §1

This is the honest list, written against **measured data** from two Note 10 road
sessions (2026-10-28, 5.2 and 21.7 minutes, 1.86 M records, both clean) rather than
against what the hardware brochure allows. Where a number here has a source, it is one
of those two sessions.

## The two facts everything else follows from

**1. The phone rides in the inside breast pocket of a racing suit.** Not on the bike —
mounts are not allowed at most trackdays. So the IMU measures the *rider's torso*, not
the motorcycle, and its orientation relative to the bike is never known. Measured on the
two rides, with the bike stopped, the gravity direction moved a median of **14.5°/s** in
a trouser pocket and **1.09°/s** in a thigh bag. A chest pocket inside leathers should be
the steadiest of the three, but it is still a body, and the body is not the bike.

**2. There is no live UI.** The app records; the rider looks afterwards. This removes
every real-time constraint and hands us one real advantage: **we can process the session
backwards as well as forwards.** A forward-only filter is the best a live app can do. A
smoother that has seen the whole session is strictly better at every point in it, and
RaceChrono cannot do this. That is where our accuracy edge comes from — not from better
hardware, which we do not have.

### What the GNSS actually delivers

From the 21.7-minute session, split by whether the bike was moving:

| | stationary | **moving (>5 m/s)** |
|---|---|---|
| speed accuracy (median) | 0.18 m/s | **0.58 m/s** (2.1 km/h) |
| heading accuracy (median) | — | **10°** (p90 26°) |
| position accuracy bucket | 6–8 m | **8–24 m** |
| fix rate | 1.00 Hz | 1.00 Hz |

Accuracy degrades under motion, and the honest headline numbers are the right-hand
column, not the whole-session medians.

**Caveat that matters: this was a night ride on urban roads, between buildings.** That is
close to the worst case for multipath. A kart track with open sky is close to the best.
These numbers should improve at Aruani Grid, possibly a lot, and several items in the
*low confidence* bucket below may move up once we have a session there. They should not
be assumed to have moved until measured.

Also measured: GNSS altitude wandered **71 m** over a flat 1 km loop. Vertical position
from GNSS is useless; the barometer is the only vertical channel.

---

## High confidence

Ship these. All are GNSS-derived, and GNSS does not care how the phone is carried.

| Metric | Why it holds up |
|---|---|
| **Lap time** | Line crossing, interpolated between 1 Hz fixes using Doppler speed. Errors are strongly correlated lap to lap — same satellites, same geometry, same multipath — so lap *comparison* is far better than absolute position accuracy suggests. Must still be validated against RaceChrono on the same ride. |
| **Sector and micro-sector times** | Same mechanism as the lap, split finer. Slightly weaker, because a shorter segment divides the same timing noise by a smaller number. |
| **Speed trace over the lap** | Doppler speed, smoothed forwards and backwards. The strongest channel we have. |
| **Top speed per straight** | Direct from the speed trace. |
| **Minimum speed per corner** | Direct from the speed trace, and probably the single most coachable number for a rider at this level. |
| **Lap-to-lap consistency** of all of the above | Spread, not absolute value — exactly where correlated errors cancel. This is the metric that tells a developing rider the most. |
| **Time gained or lost against your own best lap, by sector** | The core debrief artifact. Built entirely from the two rows above it. |
| **Which corners cost you the most time** | A ranking, derived from sector deltas. Three findings, not forty charts. |
| **Lap count, lap distance, session duration, distance ridden** | Bookkeeping, but it has to be right. |

## Low confidence

Buildable, and honest only if shipped with its uncertainty attached. Several of these
improve with open sky, with more laps, or with carrier-phase processing.

| Metric | What limits it |
|---|---|
| **Racing line / path shape** | At 1 Hz and 100 km/h the fixes are ~28 m apart, with an 8–24 m accuracy bucket. Good enough to see "you went in wide", nowhere near apex precision. Carrier-phase (TDCP) velocity integration improves the *shape* between fixes; it does not add sample points. |
| **Braking point location** | Two different problems. The *onset* of braking is a sharp event in the 500 Hz accelerometer and is detectable in time even from a pocket. Turning that instant into a *place on the track* inherits the 1 Hz position. So: when you braked, reasonably; where you braked, roughly. |
| **Braking and acceleration force (g)** | From GNSS speed differences this is a 1-second average — too coarse to describe a braking event that lasts three. From the IMU it is blocked outright: without knowing the phone's orientation, gravity cannot be separated from longitudinal acceleration. |
| **Corner segmentation** (where each corner begins and ends) | Needs curvature, which comes from heading, which is ±10° per fix. Noisy on one lap; stabilises as the track map is learned over many laps. |
| **Lean angle, estimated kinematically** | `atan(v²/gR)` from speed and path curvature — no IMU attitude needed, so a pocket is no obstacle. But it inherits the curvature noise above, and it ignores camber, suspension and the rider hanging off. A coarse number that degrades honestly. It is *not* the ±1.5° metric in the spec and must never be presented as one. |
| **How much the rider moves on the bike** | The chest-pocket IMU genuinely measures torso motion, and that is a real thing about riding. But it is unvalidated, has no agreed definition, and is rider motion rather than bike motion. Interesting; not yet a metric. |
| **Relative elevation and gradient** | Barometer at 10 Hz. Relative change over a lap is sound; it drifts with weather across a session, and absolute altitude is meaningless. Low value on flat Indian circuits regardless. |

## Cannot

Not "later" — not from this hardware in this pocket. Listing them so they stop being
re-proposed.

| Metric | Why not |
|---|---|
| **Lean angle to ±1.5°** (the original spec target) | Requires a rigid mount to the motorcycle. The phone is on the rider. The information is not in the data, so no filter recovers it. |
| **Bike roll rate, steering angle, suspension travel** | Same reason. |
| **RPM, gear, throttle position, brake pressure** | No ECU, no CAN, no external sensors — [P2](00-principles.md). |
| **Tyre temperature, pressure, slip angle, grip** | No sensor exists on a phone for any of these. |
| **Trail braking** (brake force overlapped with lean) | Needs both lean angle and brake force. We have neither. |
| **Racing line to better than a metre; apex position** | 1 Hz sampling, 8–24 m position buckets. |
| **Wheelie and stoppie detection** | Needs bike attitude. |
| **Absolute altitude** | 71 m of wander over a flat loop, measured. |
| **Anything live** | Removed by scope — see [ADR 0004](decisions/0004-no-live-ui-body-carried-phone.md). |

---

## What this changes

The product is a **data logger with a good debrief**, and it should stop pretending
otherwise. The live lap board, the TTS, the black-screen-with-one-number — all gone.
What is left is narrower and considerably more defensible: lap and sector timing,
speed, and consistency, computed better than a real-time app can compute them because
we are not in a hurry.

The ±1.5° lean angle was the most technically interesting target in the spec and it is
the one the mounting reality kills outright. It should be removed from
[10-product-spec.md](10-product-spec.md) rather than left in as aspiration.
