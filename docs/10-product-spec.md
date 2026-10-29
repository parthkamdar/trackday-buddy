# 10 — Product spec (v1)

Subordinate to [00-principles.md](00-principles.md).
Metric feasibility is settled in [13-metrics-feasibility.md](13-metrics-feasibility.md)
against measured data; where this document and doc 13 disagree, doc 13 wins.

Revised 2026-10-28 after [ADR 0004](decisions/0004-no-live-ui-body-carried-phone.md).

---

## What this is

A rider on their 5th trackday puts their phone in the inside breast pocket of their
suit, taps one button, rides a 20-minute session, comes in, and taps stop. Later — in
the paddock, that evening, whenever they choose — they read three sentences that tell
them what to do differently next time.

That is the product. Everything below serves it.

**The phone is never mounted on the motorcycle.** Mounts are not allowed at most Indian
trackdays. This is a constraint, not a preference, and it decides most of what follows:
the IMU measures the rider's torso, its orientation relative to the bike is unknown and
changing, and therefore **nothing that requires motorcycle attitude can be computed at
all**. There is no live UI either — nothing to look at, nothing to hear.

What we get in return is that the session is processed **offline, in both directions**.
A live app can only filter forwards. We run a smoother over the whole recording, so
every point benefits from what came after it. That is the accuracy advantage, and it
exists precisely because we gave up being live.

## The one-line test for any feature

> Does this change what the rider does in the next session?

If no, it doesn't ship in v1. Lap times pass. A g-g diagram, for this audience, does
not — and now cannot anyway.

---

## 1. The metric set

Ruthlessly narrow, per P4, and narrower than it used to be. Everything here is
GNSS-derived, because GNSS is the only channel that does not care how the phone is
carried.

**All targets below are provisional** until validated against RaceChrono on the same
session at Aruani Grid. The only accuracy data we have is from an urban night ride,
which is close to the worst case for multipath; a kart track with open sky should be
better. Targets marked **(TDCP)** depend on carrier-phase velocity working on the Note
10 — the hardware supports it ([STATUS](STATUS.md)), the processing is not written yet.
Without TDCP, read the fallback figure instead.

### Group A — Timing (the foundation)

| Metric | Definition | Target | Suppressed when |
|---|---|---|---|
| Lap time | crossing-to-crossing of the start/finish line, interpolated by integrating velocity between the 1 Hz fixes either side | ±0.05 s absolute, ±0.02 s lap-to-lap | fix quality poor through the line |
| Lap validity | `clean` / `out-lap` / `in-lap` / `traffic` / `off-track` / `incomplete` | — | never — always shown, with reason |
| Sector times | 3–6 sectors from track curvature | ±0.05 s | per-sector, on signal quality |
| Micro-sector delta | 10 m slices, `t_lap(s) − t_best(s)` | ±0.03 s per slice | per-slice |
| Theoretical best | sum of best micro-sectors | — | if < 3 clean laps |
| Consistency | σ of lap time; σ of each sector | — | if < 5 clean laps |

Absolute position accuracy is poor — the receiver reports its horizontal accuracy as a
coarse bucket, 8–24 m while moving. Lap timing survives that for two reasons. The error
is strongly correlated lap to lap, since it is the same satellites and the same
geometry, so *comparing* laps is far better than any single fix. And the line crossing
is solved by integrating the velocity between the two fixes that straddle it, where
velocity is the channel we trust.

**Why consistency sits in the core group:** for a beginner, repeatability *is* the
skill. A rider who runs 2:18, 2:24, 2:17, 2:29 does not have a 2:17 pace — they have a
problem. Most apps bury this. We lead with it.

### Group B — Corner speed (the headline, and what replaces lean)

| Metric | Definition | Target | Suppressed when |
|---|---|---|---|
| Minimum corner speed | minimum speed between turn-in and exit | ±0.5 km/h **(TDCP)**, else ±2 km/h | corner not cleanly segmented |
| **Left/right asymmetry** | mean minimum-speed difference between left and right corners, normalised by corner radius | ±1 km/h | < 3 clean laps |
| Corner speed consistency | σ of minimum speed per corner across clean laps | — | < 5 clean laps |
| Exit speed | speed at the point of maximum radius after the apex | ±0.5 km/h **(TDCP)** | as above |
| Top speed per straight | — | ±0.5 km/h **(TDCP)** | — |

**Asymmetry is still the headline, measured differently.** The original spec got at it
through lean angle: nearly every developing rider is several degrees shyer on one side
and has no idea. Lean angle is unmeasurable from a pocket — but a rider who is shy on
one side *carries less speed through those corners*, and corner speed is the channel we
measure best. Same insight, same coaching value, from data we actually have.

**What we will not do:** no "fastest corner of the day" trophy, no leaderboard. Corner
speed is shown as a *symmetry and consistency* diagnostic, against the rider's own other
side and their own previous laps. Never as a target to beat.

### Group C — Braking (where beginners lose most of their time)

Reduced, and honestly. Braking *force* needed the IMU, and the IMU is on the rider.

| Metric | Definition | Target | Suppressed when |
|---|---|---|---|
| Brake point | distance before turn-in where sustained deceleration begins, from the speed trace | ±10 m | corner not cleanly segmented |
| Brake point consistency | σ of brake point across clean laps | ±5 m relative | < 5 clean laps |
| Mean deceleration | speed change across the braking zone over its duration | ±0.1 g | zone shorter than 2 s |
| Brake duration / distance | from brake point to minimum speed | ±10 m | as above |

Note the asymmetry between the two brake-point rows: **where you brake is coarse, but
how much it varies is not.** Scatter is computed from laps that share the same errors,
so it survives where the absolute number does not — and scatter is the more useful
coaching number anyway. "Your brake point into Turn 5 varies by 18 m lap to lap, you
don't have a reference point yet" is both true and actionable.

**Peak deceleration is gone.** It needed longitudinal g from the accelerometer, which
needs the phone's orientation, which we do not have. Mean deceleration over the zone,
from the speed trace, is what remains, and it is a second-rate substitute — honest about
being one.

### Group D — Line consistency

Demoted to a stretch goal for v1. At 1 Hz, fixes are ~28 m apart at 100 km/h and the
position bucket is 8–24 m. The original ±0.3 m targets were written assuming IMU-aided
positioning that a pocket cannot provide.

| Metric | Definition | Target | Suppressed when |
|---|---|---|---|
| Corner line scatter | σ of lateral offset through each corner, across clean laps | ±2 m relative | map not converged (< 10 laps) |

Only the *scatter* survives, not the offset itself, and only after enough laps for the
correlated part of the error to cancel. Ships if it validates at Aruani; drops to v1.1
if it does not. We report scatter, never a prescribed line (P5).

### Cross-cutting

- **Speed trace** everywhere, Doppler plus carrier-phase smoothing, forwards and
  backwards over the whole session.
- **Every corner, every lap, every phase** is stored as a row in one table. All of the
  above are queries over it. That table is the real asset.

### Deliberately absent from v1

- **Lean angle, in any form.** Not ±1.5° from the IMU, which is impossible. And not the
  kinematic `atan(v²/gR)` estimate either, which is possible but coarse, ignores camber
  and hang-off, and would be read as the real thing no matter how it is labelled. Doc 13
  keeps it on the list as a v1.1 candidate; it does not pass the one-line test with the
  uncertainty it would have to carry.
- g-g diagram, trail-braking profile, pitch/dive, wheelie detection — all need bike
  attitude. Deleted, not deferred.
- Elevation profile. The barometer could support a relative one; Indian circuits are
  flat enough that it changes nothing.

---

## 2. Functionality

### 2.1 Session capture

- One screen, one button. **The rider starts and stops the session; nothing records
  without being asked**, there is no background location, no arrival detection and no
  route history ([P3](00-principles.md) — circuit riding only, and the ride *to* the
  track is not this app's business). Which track you are at is matched by proximity when
  you press start, from the bundled track files; the bike is remembered.
- A **pre-flight check** before arming: GNSS fix quality, satellite count, raw
  measurement availability, IMU rate, storage free, battery %, thermal headroom. Green
  or it tells you exactly what's wrong in one line.
- **How the phone is carried is recorded with the session**, as free text, and capture
  will not start without it. It is already a required field. A session that does not say
  where the phone was cannot be compared with any other — this was learned the hard way,
  see [STATUS](STATUS.md).
- **No mount calibration, because there is no mount.** Nothing is solved for the
  phone→bike rotation: it changes continuously and is not recoverable.
- Capture runs in a foreground service. Screen off the whole time. Logging continues
  through screen-off, notification shade, and an incoming call.
- Raw-only logging. Zero analysis during capture (derived rule 1, and the thermal
  budget).

### 2.2 Nothing on track

There is no live UI. The screen is off from the moment capture starts until the rider
stops it. No lap board, no TTS, no notification, nothing that could be glanced at —
there is nothing to glance at, since the phone is inside a zipped suit.

This was [ADR 0003](decisions/0003-live-lap-board.md) and is now
[ADR 0004](decisions/0004-no-live-ui-body-carried-phone.md). The whole live surface is
deleted, not deferred.

### 2.3 Session debrief — the product

No longer latency-critical: the rider is off the bike and may well be looking that
evening. It still has to be readable in a paddock, because sometimes they will.

**Layer 1 — Three things.** At most three findings, ranked by time cost, each one
sentence, each naming a corner and a specific change:

> 1. Turn 5 costs you 0.41 s a lap. You start braking 18 m earlier than on your own
>    best lap here.
> 2. You carry 6 km/h less through your left-handers than your rights. Turns 2 and 9.
> 3. Your brake point into Turn 11 varies by 22 m lap to lap.

**Layer 2 — Session card.** Best lap, theoretical best, gap, clean lap count,
consistency (σ), lap-time list with validity reasons, speed summary.

**Layer 3 — Corner detail.** Per corner: brake point, mean decel, minimum speed, exit
speed — this lap vs your best vs the session spread. A small multiple per corner, not
one giant chart.

**Layer 4 — Traces.** Speed against distance, with a reference lap overlaid, and the
delta trace. For the rider who wants to dig. Explicitly the last layer.

### 2.4 Progress over time

- Best lap and consistency per track, across trackdays.
- Corner-speed asymmetry trend — does it close over months?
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
   which is how this will actually spread in India. No backend required. RaceChrono
   `.rcz` shares import too — already built.
3. **Map editor (tertiary).** Place a finish line by hand. For the case where someone
   wants a track before they get there. See §2.6 — the map view this needs is a
   first-class requirement in its own right, not an accessory to this third path.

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

- **Start/finish trap width is sized for the receiver, not for the tarmac.** A gate has
  two jobs that pull against each other: be wide enough that a noisy position still
  lands inside it, and narrow enough not to catch the circuit somewhere else. Measured
  at Aruani, 40–45 m detected every lap at 5, 8 and 12 m of position noise, while 15 m
  missed crossings and merged laps, and 60 m began catching the track elsewhere. Derive
  it from both: roughly six times the reported position accuracy, capped at half the
  clearance to the nearest other part of the centreline. A 7 m-wide kart track still
  needs a gate several times wider than the track.
- **Micro-sector length** is `lapLength / 200`, clamped to 5–15 m, so every track gets
  ~200 comparable slices regardless of size.
- **Minimum lap-time debounce** scales from the learned lap length, not a constant.
- **Corner segmentation is curvature-driven, never speed-threshold-driven.** A 60 km/h
  kart-track corner and a 160 km/h MMRT corner are the same event to the segmenter.
- **Heading comes from the Doppler velocity vector, not the reported bearing.** Measured
  bearing accuracy was 10° median while moving, p90 26°, which is too coarse to
  differentiate into curvature. The velocity vector is better behaved, and both degrade
  at low speed, so curvature must be gated hard when slow.
- **Position error is a large fraction of track width.** On a 7 m track, an 8–24 m
  accuracy bucket means single-lap line analysis is hopeless and **multi-lap
  registration is doing all of the work.** This is why Group D is a stretch goal.

Two things get easier, and they matter: 25+ laps per session makes the consistency
statistics genuinely meaningful and the track map converge within a single session, and
a 20-minute fixture gives us far more test signal per trip.

**None of these tracks will be in any app's library and OSM coverage is likely thin or
absent.** Learn-from-a-ride is therefore not the convenient fallback — it is the primary
path and must be excellent before anything is bundled.

### 2.6 The map view

**Required, not optional.** Every mistake this project has made so far was invisible in
a table of numbers and would have been obvious in a picture. A start/finish line in the
wrong place produces entirely plausible lap times measured from the wrong spot, and
nothing downstream can detect it — only a human looking at a map can. Confirming
Aruani's imported line took three rounds of asking precisely because there was nothing
to look at.

The map must let a rider:

- **See the track**, as an outline they recognise.
- **See their own trajectory on it**, lap by lap, coloured by speed.
- **Place and move the start/finish line**, by hand, because we refuse to infer it
  (§2.5, and `TrackDefinition.startFinish` is null until a human says otherwise).
- **Place sector markers.** Until curvature-based segmentation lands, sectors are
  **equal splits of the learned lap length** — `lapLength / n` — which is honest,
  predictable, and adjustable by dragging.

#### Where the track outline comes from

Two free sources, in this order. Neither needs an API key, an account or a bill.

**1. OpenStreetMap vector data.** Checked 2026-10-29: Aruani Grid is in OSM as
`highway=raceway, sport=karting`, an **812 m closed loop of 65 nodes at 9 m median
spacing** — a usable outline for a venue we have never ridden. ODbL, so it is
redistributable with attribution, and a `.tdbtrack` with a centreline can simply be
bundled. This was the assumption that most needed checking and it came back better than
expected: the hardest case, an unlisted-looking Indian kart track, is already mapped.

**2. The rider's own laps.** The primary path regardless (P6), and the better one once
it exists — a learned centreline is averaged from laps actually ridden on the racing
surface, which no third-party outline can match. It also covers the venue OSM has not
got.

**What gets bundled is geometry, not maps.** Aruani's OSM outline is 86 coordinate
pairs, about 8 KB — against a 3.7 MB APK. Five bundled tracks is ~40 KB. There is no
tile pack, no download step, nothing that expires, and the OSM query happens once per
track at import time on a desktop, never from the app. OSM data is ODbL, so a track file
built from it carries its attribution *inside the file* — a `.tdbtrack` sent over
WhatsApp arrives with none of our documentation attached. `TrackDefinition` requires it
whenever `source` is `OPENSTREETMAP`, and the obligation disappears once the centreline
is re-averaged from the rider's own laps.

**Deliberately not: satellite or aerial imagery.** It is the obvious thing to want, and
it is the one piece that is not free to ship. Esri, Bing and Mapbox imagery all restrict
offline copies and derivative use, and the genuinely open imagery (Sentinel-2, Landsat)
is ~10 m per pixel — one pixel is wider than a kart track. So v1 ships no imagery.

A rider may point a track at a **local background image** of their own, georeferenced by
its corner coordinates, and we will render it. We do not supply it, bundle it or share
it when a `.tdbtrack` is sent over WhatsApp. That keeps what we distribute clean while
leaving a rider free to do as they like with their own files.

#### Tiles and map libraries

**Google Maps SDK for Android, for the backdrop only**
([ADR 0006](decisions/0006-satellite-backdrop-with-an-offline-data-layer.md)). The
mobile SDK is free and unlimited — the 10,000-loads-a-month free tier that replaced
Google's old $200 credit applies to the web JavaScript API, not to the mobile SDK — and
our own polylines over it cost nothing, because the trajectory is our own data. We need
no Geocoding, Places or Directions API, which is where the money is. The cost is a
billing account and a restricted API key: one-time setup, documented rather than
discovered.

**The dependency is `:app` only.** `:core` and `:format` keep their zero-Android rule,
the desktop harness draws the same geometry with no backdrop at all, and the map
degrades to the width ribbon whenever a tile is unavailable.

If a non-satellite background is ever wanted for context — roads and buildings *around*
a circuit — **osmdroid** (Apache 2.0, raster) or **MapLibre Native** (BSD-2, vector) with
**OpenFreeMap** tiles need no key at all. OpenFreeMap serves vector map data rather than
imagery, so it answers the context question and not the asphalt one.

The upshot is that the map still works in a paddock with no signal, keeps §2.7 true, and
a go-kart track renders exactly as well as MMRT.

**The track must be drawn at its width, not as a hairline.** A centreline tells a rider
nothing about whether they used the track; a surface with their line inside it does.
Width comes from an OSM `width` tag where there is one, else a per-track value, else the
**envelope of the rider's own laps** — measured rather than assumed, and arguably the
more useful number, since it shows how much of the track they actually use.

**The map gets a satellite backdrop, and the data layer never depends on it**
([ADR 0006](decisions/0006-satellite-backdrop-with-an-offline-data-layer.md)). A rider
wants their line on visible asphalt — edges, kerbs, somewhere to recognise — and a drawn
ribbon gives edges without recognition. The imagery must be **sub-metre**: a kart track
is ~7 m wide, and several free tiers serve ~10 m-per-pixel imagery where one pixel is
wider than the track. Esri ArcGIS Location Platform first if its free tier needs no
payment method, else Google Maps SDK for Android at $0 and unlimited.

**No value a rider is shown may be computed from, or blocked by, a tile.** The map must
render and stay useful with the backdrop off, failed or unreachable — rural Indian
circuits have poor signal even with a SIM — degrading to the width ribbon, which is also
what the desktop harness draws.

**Honesty rules for drawing a trajectory.** Doc 13 puts the racing line in *low
confidence*, and the map must not quietly promote it:

- **Every fix is drawn as a point.** At 1 Hz and 100 km/h, consecutive fixes are ~28 m
  apart. The line between them is interpolation, and the dots make the real sampling
  rate visible instead of implying a smooth path we never observed.
- **Speed colour is relative to the session**, never an absolute scale, so a slow
  session does not render as a failure.
- A single lap's line is not trustworthy to better than several metres and must never be
  presented as if it were. **Lap-to-lap *scatter* is the honest view**, and it is what
  Group D reports.

The *map* can still be good while a *single lap* is not: averaging 25 laps cancels the
correlated part of the error, which is why the learned centreline converges within one
kart-track session even though no individual lap would.

Already built, in the replay harness, which is where it is cheapest to get right:

```bash
./tdb map <session>.tdblog --track tracks/aruani-grid.tdbtrack --out map.svg
```

The geometry lives in `:core` (`core/map/TrackMap.kt`) so the phone's map view and the
desktop SVG agree about where things are. A map that disagrees with the timing is worse
than no map, because it looks authoritative.

### 2.7 Data ownership

On-device only. No account, no cloud, no telemetry-about-telemetry. Export a session as
CSV and VBO so the rider can open it in Racelogic Circuit Tools or anything else — the
exact thing RaceChrono's free tier refuses to do, and the reason this project started.

---

## 3. User experience

### 3.1 The whole flow

```
PADDOCK (pre)        ON TRACK              AFTER                   LATER
─────────────        ────────              ─────                   ─────
phone in pocket      screen off            tap stop                progress
tap START            nothing to see        "3 things to work       across
(preflight green)    nothing to hear       on next session"        trackdays
                                           → session card
                                           → map: your laps
                                           → corner detail
   ~15 s             20 min                 whenever               occasional
```

**First visit to a new venue** inserts one step, once: ride a few laps, open the map,
drag the start/finish line onto the real one, confirm. Everything afterwards — including
every past session recorded at that venue — re-times against it, because the raw log is
kept and all derived values are reproducible from it (derived rule 1).

### 3.2 Design rules

- **Paddock-readable.** High contrast, large type, usable in direct Indian sun with
  gloves on and a helmet in the other hand.
- **Progressive disclosure.** Layer 1 is three sentences. A rider must be able to get
  full value without ever reaching Layer 4.
- **Plain language over jargon.** "You brake 18 m earlier here" beats "Δs_brake = −18 m".
  Jargon is available one tap deeper, for the rider who wants it.
- **Honest absence.** When a metric is suppressed, say which and why in one line. Never
  silently show a degraded number.
- **No dark patterns, no nags, no upsell.** There is nothing to sell.

### 3.3 Non-functional requirements (these are features)

| | Requirement | Why |
|---|---|---|
| Thermal | Four hours of trackday at 40 °C ambient, phone inside a leather suit, with no throttling-induced sample loss | derived rule 5 — the most likely cause of total failure, and a zipped pocket is worse for heat than open air |
| Battery | A full trackday — six sessions plus the standing time between them — on one charge, screen off throughout | the phone is inaccessible mid-session; there is no topping up |
| Sample integrity | Zero dropped IMU or GNSS samples during capture; any drop is logged as a hard error and surfaced in the debrief | P4 — a silent gap corrupts the result and we must know |
| Storage | < 150 MB per session raw | a full day must fit comfortably. Measured: 34 MB for 21.7 minutes, so ~95 MB for a 25-minute session |
| Crash safety | A session interrupted by a crash, a dead battery or a force-kill is still fully processable up to the interruption | you will not get that session back |

Debrief latency is no longer a requirement. It was ten seconds because the rider was
reading between sessions; they are not, and a slower, better analysis is the right trade.

---

## 4. v1 definition of done

1. Five bundled Indian tracks (3 circuits + 2 kart tracks), with learn-from-a-ride
   proven on a venue we have never seen.
2. Lap and sector times meeting their accuracy targets, validated against RaceChrono on
   the same session.
3. Groups A–C shipping with uncertainty and suppression. Group D if it validates.
4. **The map view (§2.6)**: track outline from the rider's own laps, trajectory drawn
   on it with every fix visible, start/finish placed and moved by hand, sector markers
   placed and dragged.
5. Debrief Layers 1–3 (Layer 4 may slip to v1.1).
6. Progress view for best lap and consistency.
7. CSV + VBO export.
8. All non-functional requirements met and measured on a real trackday.

Nothing else. If something is not on this list, it is v1.1.
