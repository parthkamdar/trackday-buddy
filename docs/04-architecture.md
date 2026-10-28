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

# 04 — Architecture and build plan

## The one architectural decision that matters

**Split the logger from the analyser.**

```
  ┌──────────────────────────┐        ┌────────────────────────────────────┐
  │  THIN LOGGER (on phone)  │        │  FAT ANALYSER (laptop, Python)     │
  │                          │  file  │                                    │
  │  capture every sensor    ├───────▶│  fusion · smoothing · map building │
  │  at max rate, honest     │        │  segmentation · metrics · plots    │
  │  timestamps, write raw   │        │                                    │
  │  no analysis, no cleverness       │  iterate 100× on the same session  │
  └──────────────────────────┘        └────────────────────────────────────┘
```

Reasons, in order of importance:

1. **You can iterate the analysis without going to a track.** One recorded session
   becomes a hundred experiments. This is the entire advantage you have over RaceChrono,
   whose analysis must run live on a phone.
2. A logger that does nothing but write bytes never drops samples. A logger that also
   renders a live chart will.
3. You can rewrite the analyser in any language, any time, and re-derive every past
   session with the new code. Raw data is forever; derived data is disposable.

Corollary: **log raw, never log derived.** No smoothing, no unit conversion, no
timestamp correction in the logger. All of that is a decision, and decisions belong
downstream where you can change your mind.

---

## Phase 0 — Don't write an Android app yet

Seriously. Your first session should be captured with something that already exists:

- **[Google's GNSS Logger](https://github.com/google/gps-measurement-tools)** — logs raw
  GNSS measurements, fixes, and IMU. It is the reference implementation, it's free, and
  its log format is documented. This is the one to start with.
- **Sensor Logger** or **phyphox** — easy high-rate IMU + baro + audio capture.
- Run **RaceChrono free alongside** so you have its lap times as a comparison baseline.

Write the Python parser, reproduce RaceChrono's lap times from the raw log, and only
then decide whether you need your own app. You'll probably be two phases deep before
you do, and by then you'll know exactly what the logger must capture.

---

## Phase plan

| Phase | Deliverable | Why it's next |
|---|---|---|
| **0** | Parse an existing raw log; reproduce lap times within ±0.1 s of RaceChrono | proves the data is good and you trust your geodesy |
| **1** | ESKF + RTS smoother → 200 Hz state (p, v, attitude, biases) | everything else is a view over this |
| **2** | Multi-lap map building; `(s, n)` coordinates; 10 m micro-sector deltas | the frame that makes laps comparable |
| **3** | Automatic corner segmentation + per-corner, per-phase metrics table | this table *is* the product |
| **4** | Lean angle, trail-brake profile, g-g diagram | the bike-specific payoff |
| **5** | Time-loss attribution + "work on corner 4" ranking | turns data into coaching |
| **6** | Your own thin Android logger, + a live delta display | only once you know what to log |
| **7** | Audio RPM → gear detection | fun, self-contained, genuinely novel |
| **8** | Video sync and overlay | last, because it's the most work for the least insight |

Phases 0–3 are the project. 4–8 are extras you'll want but can live without.

---

## Stack

> **Superseded by [11-engineering.md](11-engineering.md).** The logger/analyser split below still holds, but the analyser is a pure-Kotlin `:core` that runs on the phone and in a desktop replay harness — not Python. Principles P1 and P5 require the debrief in the paddock, with no laptop.

**Analyser (the real codebase)**

| Concern | Pick | Note |
|---|---|---|
| Language | Python 3.12 | the ecosystem is here; speed is a non-issue for 20-minute sessions |
| Arrays | numpy / scipy | |
| Dataframes | polars | fast, and its lazy API suits channel joins; pandas fine if you prefer |
| Geodesy | pyproj | WGS84 → local ENU. Do **all** geometry in ENU metres, never in degrees |
| Filtering | hand-rolled ESKF | don't use a generic KF library — you need the error-state formulation and custom pseudo-measurements. ~400 lines |
| Storage | Parquet per session + DuckDB catalogue | query across sessions in SQL, which is exactly what you want for "how has corner 4 changed over the year" |
| Plots | Plotly for interactive, Matplotlib for anything you'd print | |
| UI | FastAPI + a single-page front end | the classic three-pane: map, channel graphs, delta trace, all scrubbed together |
| Tests | pytest, with real recorded sessions as fixtures | |

**Logger (Phase 6)**

Kotlin, Android, one foreground service, no architecture astronautics. Write a
length-prefixed binary record stream (protobuf or CBOR) or **MCAP** if you want
self-describing logs with existing tooling. Convert to Parquet on ingest.

**Track data**

Source circuit geometry from **OpenStreetMap** (`highway=raceway`, `leisure=track`) —
openly licensed, covers most circuits, and avoids lifting anyone's proprietary track
library. Refine with your own averaged centreline from Phase 2; after one session your
map of a circuit will be better than anything you could have downloaded.

---

## Data model

```
Session      id, track_id, vehicle_id, started_at, device, mount_config, notes
Stream       session_id, channel, rate_hz, units, source          # raw, as logged
State        session_id, t, p_enu(3), v_enu(3), q_body(4), b_a(3), b_g(3), cov  # 200 Hz, derived
Track        id, name, centreline[(s, lat, lon, heading, curvature, width_l, width_r)],
             start_finish_line, sector_lines[], corners[]
Corner       track_id, idx, name, s_entry, s_apex, s_exit, direction
Lap          session_id, idx, t_start, t_end, lap_time, valid, invalid_reason
LapSample    session_id, lap_idx, s, n, v, a_x, a_y, lean, pitch, yaw_rate, R, rpm?
CornerMetric session_id, lap_idx, corner_idx, brake_point_s, peak_brake_g,
             turn_in_s, apex_s, min_speed, max_lean, lean_rate_max,
             throttle_pickup_s, exit_speed, dt_vs_reference, dt_breakdown{...}
```

`CornerMetric` is the table you'll query most. Design it first.

---

## Repo layout

```
trackday-buddy/
├── docs/                      # this analysis
├── data/
│   ├── raw/<session-id>/      # immutable. never edit, never regenerate
│   ├── derived/<session-id>/  # Parquet, fully reproducible from raw
│   └── tracks/                # centrelines, corner definitions
├── tdb/
│   ├── io/                    # parsers: gnsslogger, sensorlogger, nmea, vbo, csv
│   ├── geo/                   # ENU projection, line crossing, (s,n) frame
│   ├── fusion/                # eskf.py, smoother.py, mounting.py, constraints.py
│   ├── track/                 # map building, centreline averaging, registration
│   ├── laps/                  # crossing detection, micro-sectors, delta
│   ├── corners/               # segmentation, phase detection, metrics
│   ├── audio/                 # rpm extraction, gear clustering
│   └── report/                # plots, the web app
├── tests/
│   └── fixtures/              # a few real sessions + expected lap times
└── notebooks/                 # exploration; nothing load-bearing lives here
```

---

## Interoperability — don't build an island

Export to formats real tools read, so you can cross-check and so you aren't trapped the
way the RaceChrono free tier traps you:

- **VBO** (Racelogic) — the de facto standard, and the
  [format is openly documented](https://developers.racelogic.co.uk/Portal/Tutorials/tutorialVBOfilestructure.html).
  Space-separated columns, a header listing channels, a units section for non-standard
  ones. Standard columns: `sats time lat long velocity heading height vert-vel`.
  Writing valid VBO lets you open your data in Racelogic Circuit Tools for free.
- **CSV** with explicit units in the header, for everything else.
- **GPX** for the trivial case.
- **Import** VBO/CSV/NMEA too, so data from any future logger lands in the same pipeline.

Note for VBO round-tripping: RaceChrono's importer requires heading, speed, lat and
long, and it ignores g-force fields entirely (it recomputes them from GPS) — so don't
expect your lean or g channels to survive a trip through it.

---

## Things that will bite you

- **Lat/lon arithmetic.** Project to local ENU once, at session start, and do every
  geometric operation in metres. Degrees of longitude are not degrees of latitude.
- **Gyro bias.** It drifts with temperature and it will eat your attitude solution. It
  must be a filter state, not a one-time calibration.
- **GNSS bearing below walking pace** is noise. Gate it.
- **Pit lane and out-laps** crossing the finish line. Direction gating plus a minimum
  lap time, and an explicit `valid` flag with a reason on every lap.
- **Sensor batching.** Android may deliver sensor events in batches with timestamps you
  must trust rather than arrival order. Sort by timestamp on ingest.
- **Session boundaries.** Red flags, pit stops, cool-down laps. Detect and mark them
  rather than letting a 4-minute in-lap pollute your statistics.
- **Don't over-smooth.** It is very easy to produce a beautiful trace that has filtered
  away the exact transient you were trying to measure. Always keep the raw channel
  plottable next to the smoothed one.
