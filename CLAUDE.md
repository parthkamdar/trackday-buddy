# trackday-buddy

An Android app that turns a phone in your pocket into honest trackday
coaching for beginner and intermediate riders.

**Read [docs/STATUS.md](docs/STATUS.md) first.** It says where the work is right now.

---

## Binding principles

Full text in [docs/00-principles.md](docs/00-principles.md). In short:

1. **Android only.** Desktop exists for development only.
2. **Phone hardware only.** No external GNSS, OBD, CAN or BLE sensors. Ever.
3. **Motorcycle track riding only.** Single-track physics is a hard assumption.
4. **Accuracy over quantity.** Every number ships with an uncertainty and a suppression
   rule. A metric we cannot test does not ship.
5. **Beginners and intermediates.** Teaching, not telemetry. Three findings beat forty
   charts. **No live UI at all** — the phone rides in the rider's breast pocket (mounts
   are not allowed at most Indian trackdays), so the app records and the rider looks
   afterwards. The IMU therefore measures the *rider*, never the motorcycle.
6. **Indian tracks, trivial track creation.** Primary path is "ride a lap, we learn it".

Out of scope, deleted not deferred: iOS, video, audio RPM/gear, external hardware, cloud
and accounts, prescribed racing lines, any live UI, phone mounts, and every metric that
needs motorcycle attitude — lean angle, roll rate, trail braking, wheelie detection.
What we can and cannot measure is settled in [13](docs/13-metrics-feasibility.md).

## Targets

- **Devices:** Galaxy Note 10 primary, Pixel 10 fallback. Accuracy targets are
  provisional until the capability probe runs on the Note 10 (doc 11 §3.1).
- **Tracks:** first validation at Aruani Grid (Bangalore kart track, ~1 km), then
  Velocity International Circuit; MMRT / Kari / CoASTT are the circuit set.
- **Short tracks come first and are the harder case.** Every track-scale parameter —
  trap width, micro-sector length, lap debounce, segmentation thresholds — is *derived
  from the track*, never hard-coded. Corner segmentation is curvature-driven, never
  speed-thresholded.

## Roadmap

**[11 §7](docs/11-engineering.md#7-build-order) is the roadmap** — every phase with a
one-line goal, a state (done / ready to go / blocked) and what it is blocked on. The
running order is under *Next* in [docs/STATUS.md](docs/STATUS.md).

Building and validating are separate tracks
([ADR 0008](docs/decisions/0008-build-and-validation-are-separate-tracks.md)). Build
every day against synthetic and road data; validate when track data arrives. Eight of
the nine accuracy gates need no trackday. Metrics ship `Suppressed` until a fixture
validates them.

## Architecture

```
:core    pure Kotlin/JVM, ZERO Android deps — geo, TDCP+smoother, track, laps,
         corners, metrics, debrief.  One implementation of the maths.
:format  raw log schema (protobuf), .tdbtrack JSON, CSV/VBO export
:replay  JVM CLI — runs :core over recorded sessions. Phases 1-5 are developed here,
         not on a phone.
:app     Android — capture service, Compose UI, debrief. Calls :core.
```

`:core` and `:format` must never gain an Android dependency; CI enforces it.
Logger writes **raw only**; every derived value is reproducible from raw.

## Conventions

- Units in every name: `speedMps`, `leanDeg`, `tNanos`. SI internally, rider units at
  the UI edge only.
- All geometry in local ENU metres. Lat/lon only at ingest and export.
- `SystemClock.elapsedRealtimeNanos()` is the only clock.
- A metric is `Value(x, uncertainty)` or `Suppressed(reason)`. Never a nullable double.
- Accuracy claims are CI tests over committed fixtures, not prose.
- Nothing is hard-coded that could be derived from the track or the device profile.

## Key documents

| | |
|---|---|
| [00-principles.md](docs/00-principles.md) | binding constraints — supersedes everything |
| [10-product-spec.md](docs/10-product-spec.md) | the metric set, track model, map view and non-functional requirements the code is held to |
| [11-engineering.md](docs/11-engineering.md) | modules, pipeline, accuracy gates, build order |
| [12-working-agreement.md](docs/12-working-agreement.md) | cross-machine workflow and handoff |
| [13-metrics-feasibility.md](docs/13-metrics-feasibility.md) | what we can measure, what we cannot, measured not assumed |
| [14-road-testing.md](docs/14-road-testing.md) | what a road loop proves, and what still needs a track |
| [15-android-build-and-install.md](docs/15-android-build-and-install.md) | building the APK, installing it, pulling sessions, reading crash logs |
| [03-accuracy-playbook.md](docs/03-accuracy-playbook.md) | the twelve accuracy levers — background research, cited from source |

## Answering

Short, plain words. Lists and tables over paragraphs. No essays — if an analysis runs
long, it goes in a doc in this repo and the chat gets two or three lines pointing at it.

## Where product context lives

**This repo holds engineering only** — principles, requirements the code is cited
against, architecture, decisions, roadmap and status. Product and project context —
the brief, users, PRDs, competitive analysis, UX flows, the v1 definition of done and
the background research in old docs 01, 02, 04 and 05 — lives in Notion under
Track-buddy (https://app.notion.com/p/4078c80ae45380749e59ea407d43779b).

Do not add product narrative back into `docs/`. If a requirement needs to be cited from
source, put it in [10-product-spec.md](docs/10-product-spec.md) with a stable section
number; everything else goes to Notion.

## Session ritual

Start: `git pull --rebase && git lfs pull`, then read `docs/STATUS.md`.
End: update `docs/STATUS.md` (Now / Done / In flight / Next), write an ADR if a real
decision was made, commit everything including WIP, push. Never leave a machine with
uncommitted work.
