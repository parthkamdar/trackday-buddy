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

# 01 — How RaceChrono and LapTrophy actually work

Status of this document: **inferred architecture**, built from the vendors' own feature
pages, changelogs, forum answers and store listings, plus the standard way this class of
app is built. Everything marked `[VERIFY]` is a claim that the REA teardown
(see [05-rea-playbook.md](05-rea-playbook.md)) should confirm or kill before you depend
on it.

---

## 1. The shape of both apps

Strip away the UI and both are the same four-stage pipeline:

```
  GNSS fixes (1 Hz)  ──▶  geometric line-crossing test  ──▶  lap/sector records  ──▶  charts
  (lat, lon, speed,        against a stored "trap"            (time, index)          + map
   bearing, accuracy)      line segment
```

That is genuinely most of it. The sophistication is in the track database, the UI and
the video pipeline — not in the signal processing. **Neither app does any meaningful
sensor fusion.** That is the gap you are going to exploit.

### 1.1 The location source

| | RaceChrono | LapTrophy |
|---|---|---|
| Internal phone GNSS | yes | yes |
| External BT/USB GNSS | yes — free tier **capped at 10 Hz**, Pro/Devices pack unlocks higher | not advertised |
| OBD-II (BT/WiFi) | Pro only | no |
| BLE heart rate | Pro only | no |
| "DIY" sensors over TCP/NMEA | Pro only | no |

RaceChrono's DIY device support is just **NMEA 0183 over TCP/IP** — that is the whole
protocol. That is a useful fact: it means any custom hardware you ever build can talk to
RaceChrono *and* to your own tool by emitting NMEA sentences on a socket.

On the phone's internal receiver, both apps are fed whatever the OS gives them, which on
Android is normally **1 Hz** from `LocationManager`/`FusedLocationProvider`. There is no
documented way to raise that through the standard location API; the chipset also
duty-cycles to save power unless you explicitly ask for full tracking through the *raw
measurements* API, which neither app appears to use `[VERIFY]`.

So: on a bare phone, both apps are working from **one position per second** at 2–5 m
accuracy. At 150 km/h you travel 42 m between fixes.

### 1.2 Track definition

A track is stored as:

- a **start/finish line**: two lat/lon endpoints forming a segment, plus a direction
  constraint so you only trigger crossing one way;
- optional **sector/split lines**, same structure;
- a **polyline** of the circuit for map display.

RaceChrono's own docs say a typical start/finish trap is **50–75 m wide** and that laps
are **recalculated** when you edit the track — which confirms the sessions are stored as
raw fix streams and lap times are a derived view, not a logged event. Good design, and
you should copy it.

RaceChrono ships a library of 2000+ tracks; LapTrophy ships "hundreds". Both let you
drop a custom finish line on a satellite map.

### 1.3 Lap detection — the actual algorithm

For consecutive fixes `p1 @ t1` and `p2 @ t2`:

1. Test whether segment `p1→p2` intersects the finish-line segment `A→B`
   (standard 2-D segment intersection, in a local ENU plane, not in raw lat/lon).
2. Gate on direction: reject unless the crossing heading is within ±90° of the line's
   stored direction. This stops the pit lane and the out-lap counting.
3. Gate on a minimum lap time (debounce), typically some seconds.
4. Interpolate the crossing instant:

   ```
   t_cross = t1 + u * (t2 - t1)       where u ∈ [0,1] is the intersection parameter
   ```

This is the critical line in the whole product. With 1 Hz fixes and **linear**
interpolation, the error in `t_cross` is dominated by (a) the position error at the two
endpoints and (b) the fact that you are not actually travelling in a straight line at
constant speed for that whole second.

Rough error budget for linear interpolation at 1 Hz, 150 km/h, 2.5 m position error:

| error source | effect on `t_cross` |
|---|---|
| 2.5 m along-track position error at each endpoint | ≈ ±30 ms per endpoint (partially cancels lap-to-lap if the bias is stable) |
| constant-speed assumption over 42 m | ≈ 5–20 ms if you're braking/accelerating through the line |
| clock/latency jitter on the fix timestamp | 10–50 ms on some devices |

So a phone-GNSS lap time is honestly good to roughly **±0.05–0.15 s**, and the
lap-to-lap *repeatability* is better than the absolute number because the GNSS bias
drifts slowly. A forum comparison of RaceChrono against a second logger over a 2.5-mile
lap showed 1:51.88 vs 1:51.79 — 0.09 s apart — which matches this budget well.

That number is fine for "am I faster than last lap". It is **not** fine for comparing
micro-sectors, which is what you actually want.

### 1.4 Delta / predictive lap (RaceChrono Pro only)

The reference lap is resampled as a monotone function `t_ref(s)` where `s` is distance
along the lap. Live:

```
s_now   = distance travelled since the finish line
delta   = t_now - t_ref(s_now)
predicted_lap = t_ref(total) + delta       (naive) 
```

The naive predictor assumes you hold the current delta to the flag. This is the single
most useful live feature and **it is paywalled in RaceChrono's free tier**. It is also
about 30 lines of code.

### 1.5 Lean angle (LapTrophy)

LapTrophy advertises corner-by-corner lean angle, and simultaneously advertises that the
phone can be "in a bag or a pocket". Those two claims together mean it **cannot** be
reading device roll from the IMU — an unmounted phone's orientation tells you nothing
about the bike. So it is almost certainly the GPS-only coordinated-turn estimate:

```
ψ̇  = d(bearing)/dt                 (yaw rate from successive GPS courses)
φ  = atan( v · ψ̇ / g )             (lean angle)
```

`[VERIFY]` with REA. If that's what it is, it inherits every weakness of 1 Hz data:
`ψ̇` is a difference of two noisy bearings a second apart, so the lean trace is heavily
smoothed and lags the real bike by several tenths. It will under-read peak lean at
turn-in and over-read in the middle of a long corner. Useful as a vibe, useless as a
coaching signal.

---

## 2. Where the free tiers hurt you

### RaceChrono (Android free)

What you **keep**: lap + sector timing, optimal lap, track library, custom tracks,
external GPS, unlimited session length, basic graph + map analysis.

What you **lose**:

- **Predictive lap timing and the time-delta graph** — the main live coaching tool.
- **All export formats** (ODS / NMEA / VBO / CSV are Pro-listed). This is the real
  damage: your sessions are **locked inside the app**. You cannot take your own data
  anywhere.
- OBD-II, BLE heart rate, DIY sensors.
- All video — recording, linking an action cam, overlay export.
- External Bluetooth GNSS is **rate-capped at 10 Hz** without the Pro or Devices pack.

### LapTrophy

Free download with in-app purchases; the store listing advertises lap/sector times,
predicted lap, lean angle, voice announcements, live tracking, vehicle profiles and
CSV/GPX export, but does **not** say which of those sit behind the IAP. `[VERIFY]` — the
fastest check is the in-app store page on your own device.

---

## 3. What neither app does, at *any* price tier

This is the interesting list, because it defines your product.

1. **They never touch raw GNSS.** Android has exposed pseudorange, pseudorange-rate
   (Doppler) and accumulated delta range (carrier phase) since Android 7, and support is
   *mandatory* from Android 10. Both apps consume only the chipset's final fix.
2. **No GNSS/IMU fusion.** The phone has a 200–500 Hz accelerometer and gyro sitting
   idle. RaceChrono uses the accelerometer for a g-force readout, and even then it tells
   users it recomputes accelerations from GPS and *ignores* g-fields on VBO import —
   which tells you how much it trusts the IMU.
3. **Everything is causal.** Both run the filter forward in real time, because they must.
   You, analysing after the session, can run the filter backwards too. A fixed-interval
   smoother is free accuracy that they structurally cannot have.
4. **No map building.** You lap the same 2.5 km forty times and they throw that
   redundancy away. Averaging 40 laps into a centreline and registering each lap against
   it removes most of the slowly-varying GNSS bias.
5. **No track-relative coordinates.** Everything is lat/lon or time. Nothing is expressed
   as (distance along track `s`, lateral offset `n`), which is the only frame in which
   "your line" is a comparable quantity.
6. **No corner model.** A lap is a flat time series. There is no notion of *this is
   corner 4, here is its entry, apex and exit, here is how your trail-brake release
   compares with your best lap*. All the attribution work is left to the human squinting
   at two overlaid graphs.
7. **No attribution of time loss.** They show you *that* you lost 0.3 s in sector 2. They
   never say *why* — entry speed, minimum speed, exit drive, or a longer line.
8. **The microphone is unused.** Engine RPM is sitting in the audio spectrum for free.

---

## 4. The one-line summary

Both apps are **well-built GPS line-crossing timers with excellent track databases and
good UI**, monetised by paywalling the live delta, the exports and the video. The
measurement chain is deliberately simple and is the same in the free and paid tiers.

Your opportunity is not to rebuild their UI. It is to **do the signal processing they
never attempted**, offline, on data you own.

---

## Sources

- [RaceChrono — features / version comparison](https://racechrono.com/)
- [RaceChrono — getting started and reference guides](https://racechrono.com/?p=1269)
- [RaceChrono Android changelog (10 Hz external-GPS cap on the free version)](https://racechrono.com/article/352)
- [RaceChrono forum — VBO import requires heading/speed/lat/long; g-fields ignored](https://racechrono.com/forum/discussion/comment/8972/)
- [LapTrophy](https://www.laptrophy.com/en/)
- [LapTrophy — App Store listing (lean angle, predicted lap, CSV/GPX export, IAP)](https://apps.apple.com/app/id1244558686)
- [Android — Raw GNSS Measurements](https://developer.android.com/guide/topics/sensors/gnss)
- [Grassroots Motorsports forum — RaceChrono vs second logger, 0.09 s delta](https://grassrootsmotorsports.com/forum/grm/any-racechrono-pro-experts-in-the-house/179048/page1)
