# 10 — Product spec (v1)

Subordinate to [00-principles.md](00-principles.md).

---

## What this is

A rider on their 5th trackday at MMRT straps their phone to the bike, taps one button,
rides a 20-minute session, comes into the paddock, and 10 seconds later reads three
sentences that tell them what to do differently next session.

That is the product. Everything below serves it.

## The one-line test for any feature

> Does this change what the rider does in the next session?

If no, it doesn't ship in v1. Lap times pass. A g-g diagram, for this audience, does
not — yet.

---

## 1. The metric set

Ruthlessly narrow, per P4. Four groups. Each metric below has an accuracy target and a
suppression rule; the tests that enforce them live in
[11-engineering.md](11-engineering.md).

### Group A — Timing (the foundation)

| Metric | Definition | Target | Suppressed when |
|---|---|---|---|
| Lap time | crossing-to-crossing of the start/finish line, solved on the fused continuous state | ±0.03 s absolute, ±0.015 s lap-to-lap | fix quality poor through the line |
| Lap validity | `clean` / `out-lap` / `in-lap` / `traffic` / `off-track` / `incomplete` | — | never — always shown, with reason |
| Sector times | 3–6 auto-generated sectors from track curvature | ±0.02 s | per-sector, on signal quality |
| Micro-sector delta | 10 m slices, `t_lap(s) − t_best(s)` | ±0.015 s per slice | per-slice |
| Theoretical best | sum of best micro-sectors | — | if < 3 clean laps |
| Consistency | σ of lap time; σ of each sector | — | if < 5 clean laps |

**Why consistency sits in the core group:** for a beginner, repeatability *is* the skill.
A rider who runs 2:18, 2:24, 2:17, 2:29 does not have a 2:17 pace — they have a problem.
Most apps bury this. We lead with it.

### Group B — Lean (the thing riders care about, done honestly)

| Metric | Definition | Target | Suppressed when |
|---|---|---|---|
| Lean angle trace | roll angle from the fused state, at IMU rate | ±1.5° when converged | filter covariance above threshold, or GNSS gap > 3 s |
| Max lean per corner | peak roll through the segmented corner | ±1.5° | as above |
| **Left/right asymmetry** | mean max-lean difference between left and right corners | ±1° | < 3 clean laps |
| Lean rate | peak °/s at turn-in | ±5 °/s | as above |

Asymmetry is the headline. Nearly every developing rider is several degrees shyer on one
side and has no idea. It is measurable, unambiguous, and directly actionable.

**What we will not do:** no "max lean of the day" trophy, no leaderboard, no celebration
of a lean number. Lean is shown as a *symmetry and consistency* diagnostic. Gamifying
peak lean for beginners is how you hurt people.

### Group C — Braking (where beginners lose most of their time)

| Metric | Definition | Target | Suppressed when |
|---|---|---|---|
| Brake point | distance before the corner's turn-in where sustained decel begins | ±3 m | corner not cleanly segmented |
| Peak deceleration | min longitudinal g through the zone | ±0.05 g | gradient unknown for that section |
| Brake duration / distance | from brake point to release | ±3 m | as above |
| Brake point consistency | σ of brake point across clean laps | — | < 5 clean laps |
| Corner minimum speed | min fused speed between turn-in and exit | ±0.3 km/h | — |
| Throttle pickup point | where longitudinal g crosses back to positive | ±5 m | — |

Beginners brake far too early and far too gently. Peak decel against their own best, and
brake-point scatter, are the two numbers that move lap times fastest and most safely —
"you can brake 10 m later here, you've already done it twice" is a safe, evidenced
instruction.

### Group D — Line consistency (not line *coaching*)

| Metric | Definition | Target | Suppressed when |
|---|---|---|---|
| Lateral offset `n(s)` | signed distance from the session's own averaged centreline | ±0.3 m relative, within session | map not yet converged (< 5 laps) |
| Corner line scatter | σ of `n(s)` through each corner, across clean laps | ±0.2 m | as above |
| Apex position | `s` of minimum radius, relative to the rider's own best lap | ±2 m | as above |

We report **scatter**, never a prescribed line (P5). "Your line through Turn 5 varies by
2.4 m lap to lap — you don't have a reference point yet" is honest and safe. "Take the
late apex" is neither.

### Cross-cutting

- **Speed trace** (Doppler-fused) everywhere; top speed per lap.
- **Every corner, every lap, every phase** is stored as a row in one table. All of the
  above are queries over it. That table is the real asset.

### Deliberately absent from v1

g-g diagram, trail-brake profile (brake g vs lean), pitch/dive, elevation profile. All
are cheap once the fused state exists, and all are good **v1.1 "intermediate mode"**
candidates. They are out of v1 because they do not pass the one-line test for a rider on
their 5th trackday.

---

## 2. Functionality

### 2.1 Session capture

- One screen, one button. Track is auto-detected by GPS proximity; bike is remembered.
- A **pre-flight check** before arming: GNSS fix quality, satellite count, raw
  measurement availability, IMU rate, storage free, battery %, thermal headroom. Green
  or it tells you exactly what's wrong in one line.
- A **mount calibration**: 10 seconds stationary, then one straight-line accelerate and
  brake on the out-lap. The app solves the phone→bike rotation itself. The rider never
  has to mount the phone a particular way, only mount it **rigidly**.
- Capture runs in a foreground service. Screen goes dark. Logging continues through
  screen-off, notification shade, and an incoming call.
- Raw-only logging. Zero analysis during capture (P-derived rule 1 and the thermal
  budget).

### 2.2 Live feedback — the lap board

No helmet intercom is in play, and a phone speaker is inaudible at speed under a
helmet. So live feedback is **visual, minimal, and line-triggered**:

- The screen is **black** for the whole lap.
- On crossing the line it wakes and shows **one number**: the lap time just completed,
  in the largest type that fits, with a single colour cue for faster/slower than the
  session best (and a distinct colour for a personal best).
- It holds for ~6 seconds, then goes black again.
- Nothing else. No delta bar, no sector times, no map, no trace, no touch targets.
  Nothing that rewards a second glance, and nothing that can be interacted with while
  moving.

**This is a compromise and it is worth naming.** Audio would be safer — a number that
only changes once a lap still competes for attention at exactly the moment you are
accelerating onto a straight. The mitigations are that it changes once per lap, requires
no interaction, and is positioned to sit in peripheral vision rather than demand focus.
The rider can turn the board off entirely and run debrief-only.

The TTS layer stays in the architecture because it costs nothing to keep, so if a
headset ever enters the picture, voice becomes the primary channel and the board becomes
the fallback.

**The debrief, not the board, is where the value is.** The board is a convenience so the
rider isn't running a second lap-timer app alongside this one. Build order reflects that
— the board is late (Phase 7), the debrief is the core (Phase 5).

### 2.3 Session debrief — the core of the product

Available within ~10 seconds of ending a session, designed to be read in the paddock.

**Layer 1 — Three things.** At most three findings, ranked by time cost, each one
sentence, each naming a corner and a specific change:

> 1. Turn 5 costs you 0.41 s a lap. You brake 14 m earlier than your own best lap here.
> 2. Your left-hand corners average 7° less lean than your rights. Turns 2 and 9.
> 3. Your line through Turn 11 varies by 2.4 m lap to lap.

**Layer 2 — Session card.** Best lap, theoretical best, gap, clean lap count,
consistency (σ), lap-time list with validity reasons, speed and lean summary.

**Layer 3 — Corner detail.** Per corner: brake point, peak decel, min speed, max lean,
apex position, exit speed — this lap vs your best vs the session spread. A small
multiple per corner, not one giant chart.

**Layer 4 — Traces.** Speed / lean / longitudinal-g against distance, with a reference
lap overlaid, and the delta trace. For the rider who wants to dig. Explicitly the last
layer, not the first.

### 2.4 Progress over time

- Best lap and consistency per track, across trackdays.
- Lean asymmetry trend — does it close over months?
- Peak braking g trend.
- Per-corner history: "your Turn 5 brake point has moved 22 m later since January."

This is the retention feature and it is also the honest one: it shows a beginner that
they are improving even on a day when the lap times didn't drop.

### 2.5 Tracks

Per P6, three paths, in priority order:

1. **Learn from a ride (primary).** Ride two or three laps. The app detects the closed
   loop from the trajectory, proposes a start/finish line, and derives sectors from
   curvature. The rider taps once to confirm and names it. Works on a go-kart track or
   an airstrip the same as on MMRT.
2. **Import a shared file (secondary).** A track is a small `.tdbtrack` JSON file:
   centreline, start/finish, sectors, name, author, version. Shareable over WhatsApp,
   which is how this will actually spread in India. No backend required.
3. **Map editor (tertiary).** Drop a finish line on a satellite map. For the case where
   someone wants a track before they get there.

Bundled at launch: **MMRT (Chennai), Kari Motor Speedway (Coimbatore), CoASTT
(Coimbatore)** from OpenStreetMap refined with real laps, plus **Aruani Grid** and
**Velocity International Circuit** (Bangalore) built entirely from learn-from-a-ride.
Every bundled track is just a `.tdbtrack` file — the bundled ones are produced by exactly
the path a rider uses for a new venue, which is the only way we'll find out whether that
path is actually good enough.

Every track improves with use: the centreline is re-averaged from the rider's own laps,
so a track gets more accurate the more it is ridden.

### 2.5.1 Track scale — short circuits are the harder case, and they come first

First validation is at **Aruani Grid** (Bangalore go-kart track), with **Velocity
International Circuit** close behind. That is deliberate and it changes several defaults,
because a ~1 km kart track is not a scaled-down MMRT:

| | Kart track (~1 km) | Full circuit (MMRT, ~3.7 km) |
|---|---|---|
| Lap time | 45–70 s | 2:00+ |
| Laps per 20-min session | 20–30 | ~9 |
| Corner radii | 10–30 m | 30–200 m |
| Speeds | 40–80 km/h | 60–200 km/h |

Consequences, all of which must be **derived from the track, never hard-coded**:

- **Start/finish trap width** scales with track width, not a fixed 50–75 m. On a 7 m-wide
  kart track a 50 m trap is nonsense. Derive it during track learning.
- **Micro-sector length** is `lapLength / 200`, clamped to 5–15 m, so every track gets
  ~200 comparable slices regardless of size.
- **Minimum lap-time debounce** scales from the learned lap length, not a constant.
- **Corner segmentation is curvature-driven, never speed-threshold-driven.** A 60 km/h
  kart-track corner and a 160 km/h MMRT corner are the same event to the segmenter.
- **GNSS course-over-ground is unreliable at kart-track speeds.** Heading must come from
  the fused yaw state, with GPS bearing used only as a weak low-rate anchor and gated
  hard at low speed.
- **Position error is a larger fraction of track width.** 2–5 m of GNSS error on a 7 m
  track means the IMU and the multi-lap map registration are doing *more* of the work,
  not less. The ESKF matters more here than at MMRT, not less.

Two things get easier, and they matter: 25+ laps per session makes the consistency
statistics genuinely meaningful and the track map converge within a single session, and
a 20-minute fixture gives us far more test signal per trip.

**None of these tracks will be in any app's library and OSM coverage is likely thin or
absent.** Learn-from-a-ride is therefore not the convenient fallback — it is the primary
path and must be excellent before anything is bundled.

### 2.6 Data ownership

On-device only. No account, no cloud, no telemetry-about-telemetry. Export a session as
CSV and VBO so the rider can open it in Racelogic Circuit Tools or anything else — the
exact thing RaceChrono's free tier refuses to do, and the reason this project started.

---

## 3. User experience

### 3.1 The whole flow

```
PADDOCK (pre)        ON TRACK              PADDOCK (post)          LATER
─────────────        ────────              ──────────────          ─────
mount phone          screen dark           "3 things to work       progress
tap START            voice in helmet       on next session"        across
(preflight green)    nothing to look at    → session card          trackdays
                                           → corner detail
   ~15 s             20 min                 2 min read             occasional
```

### 3.2 Design rules

- **Paddock-readable.** High contrast, large type, usable in direct Indian sun with
  gloves on and a helmet in the other hand.
- **Progressive disclosure.** Layer 1 is three sentences. A rider must be able to get
  full value without ever reaching Layer 4.
- **Plain language over jargon.** "You brake 14 m earlier here" beats "Δs_brake = −14 m".
  Jargon is available one tap deeper, for the rider who wants it.
- **Honest absence.** When a metric is suppressed, say which and why in one line. Never
  silently show a degraded number.
- **No dark patterns, no nags, no upsell.** There is nothing to sell.

### 3.3 Non-functional requirements (these are features)

| | Requirement | Why |
|---|---|---|
| Thermal | A 25-minute session at 40 °C ambient in direct sun with no throttling-induced sample loss | derived rule 5 — this is the most likely cause of total failure |
| Battery | ≤ 12 % per 25-minute session on a mid-range phone, screen off | a 6-session trackday must fit one charge |
| Sample integrity | Zero dropped IMU or GNSS samples during capture; any drop is logged as a hard error and surfaced in the debrief | P4 — a silent gap corrupts the filter and we must know |
| Debrief latency | < 10 s to Layer 1 for a 25-minute session on a mid-range phone | the paddock window between sessions is short |
| Storage | < 150 MB per session raw | a full day must fit comfortably |
| Crash safety | A session interrupted by a crash, a dead battery or a force-kill is still fully processable up to the interruption | you will not get that session back |

---

## 4. v1 definition of done

1. Five bundled Indian tracks (3 circuits + 2 kart tracks), with learn-from-a-ride
   proven on a venue we have never seen.
2. Lap and sector times meeting their accuracy targets, validated against a reference
   receiver and against RaceChrono on the same session.
3. Groups A–D metrics shipping with uncertainty and suppression.
4. The live lap board (line-triggered, single number, black otherwise).
5. Debrief Layers 1–3 (Layer 4 may slip to v1.1).
6. Progress view for best lap and consistency.
7. CSV + VBO export.
8. All non-functional requirements met and measured on a real trackday.

Nothing else. If something is not on this list, it is v1.1.
