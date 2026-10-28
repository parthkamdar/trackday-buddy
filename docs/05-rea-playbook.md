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

# 05 — Using REA to verify the teardown

[REA](https://github.com/morluto/rea) ("Reverse Engineer Anything") is an MIT-licensed
MCP server that gives an agent reverse-engineering tooling: Android APKs, JavaScript and
Electron apps, .NET assemblies, native binaries (via Hopper/Ghidra/IDA), websites,
network captures and firmware. Static analysis runs locally; runtime capture runs the
target under your own user permissions.

## Verdict: parked, not needed

**We are not running this teardown before building.** The reasoning, so nobody
re-opens it on the other machine without new information:

When this document was written the project was "reverse engineer this product and build
something like it". After [00-principles.md](00-principles.md) it is "build the thing
they structurally do not do". The overlap between their implementation and ours has
shrunk to one feature — lap timing — whose algorithm is textbook geometry we are already
improving on. Going through the remaining questions one by one:

| Question | Would the answer change our code? |
|---|---|
| Lap detection algorithm | No. Segment intersection is the obvious implementation and we solve the crossing on a continuous fused state instead. |
| Trap width constants | No. We derive trap width from track width ([10 §2.5.1](10-product-spec.md)) precisely because their constant is wrong for a kart track. |
| Does RaceChrono use raw GNSS? | No. We do ESKF + backward smoothing + multi-lap map registration regardless. It would only adjust what we expect when comparing lap times — and the fixture comparison tells us that empirically and for free. |
| LapTrophy's lean method / mounting | No. The published literature on motorcycle roll estimation is a better source than decompiled bytecode, and we have already specified online mounting estimation. |
| VBO / CSV column sets | No. Racelogic [publish the spec](https://developers.racelogic.co.uk/Portal/Tutorials/tutorialVBOfilestructure.html). |
| Session storage format | Not for the build. See "the one standalone reason" below. |

There is also a cost beyond time: **anchoring**. For a project whose entire thesis is
"do the signal processing they never attempted", reading their implementation makes us
more likely to reproduce their design along with its limitations.

### What we do instead

**Black-box comparison, which is already in the plan.** Every fixture is captured with
RaceChrono running alongside, and "lap times vs RaceChrono: consistent offset, σ < 50 ms"
is a committed accuracy gate ([11 §5](11-engineering.md)). That answers the only
question that actually matters — *do our numbers agree with a known-good tool* — with no
decompilation at all.

RaceChrono's public forum is also a far cheaper source than a teardown: the developer
answers technical questions there directly, and several of the facts in
[01-how-they-work.md](01-how-they-work.md) came from it.

### Trigger conditions — when to actually run this

Run the teardown if any of these happen, not before:

1. **Our lap times disagree with RaceChrono's beyond the σ < 50 ms gate and we cannot
   explain why from our own data.** Teardown is then the cheapest way to find out
   whether it is their line definition or our maths. This is the likeliest trigger.
2. We decide to consume a RaceChrono export or track file and the format is not
   documented anywhere public.
3. We hit a specific Android GNSS or sensor-timestamp behaviour we cannot resolve from
   documentation, our own fixtures, or the forum — and want to see how a mature app
   handles it.

### The one standalone reason, which is about data not code

RaceChrono's free tier cannot export, so **your own past sessions are locked inside the
app**. Recovering them is a legitimate thing to want with your own data, and the session
storage format is the only question on the list with value independent of the build.

Worth being honest about what you would get back: 1 Hz fixes with no raw GNSS and no
IMU — exactly the data this pipeline exists to improve on. It is nearly useless as a
test fixture. It is worth doing only if you want the lap-time history for its own sake.
That is a call about your data, not an engineering dependency, so it is yours to make
and it does not block anything.

---

## Setup

```bash
npx rea-agents setup
```

Pick Claude Code when it asks, review the proposed config changes, approve, restart the
agent. For CLI use:

```bash
npm install --global rea-agents && rea --help
```

Node 22.x / 24.x / 26.x. APK and JavaScript analysis need no native decompiler
installed; only native-binary work needs Hopper, Ghidra or IDA.

Get it only from `morluto/rea` on GitHub, `rea.tools`, or the `rea-agents` npm package.

---

## Scope: what this teardown is for

Everything below is aimed at **understanding algorithms and file formats** so you can
build your own tool and stay interoperable. That is the legitimate and useful part, and
it is all you actually need.

Two things to stay away from, and neither is a loss:

- **Don't patch the Pro gate.** You don't need to — you're building the thing that
  replaces it, and the paywalled features (live delta, export) are a weekend of work
  each.
- **Don't lift the track library.** It's the vendor's data asset. OpenStreetMap
  (`highway=raceway`) covers most circuits under an open licence, and after one session
  your own averaged centreline will be better than theirs anyway. See
  [04-architecture.md](04-architecture.md).

Pull the APKs from your own device, which is where you're licensed to run them:

```bash
adb shell pm path com.racechrono.app
adb pull /data/app/.../base.apk ./rea-work/racechrono/
```

(Confirm the actual package names on your device with `adb shell pm list packages | grep -i -e race -e lap`.)

Put each APK in its own empty directory, and keep your own scripts somewhere else.

---

## The question list

Hand REA these, one target at a time. Each one resolves a `[VERIFY]` marker in
[01-how-they-work.md](01-how-they-work.md).

### RaceChrono

1. **Lap detection.** Find the class that decides a lap boundary. Confirm it's
   segment-segment intersection with linear interpolation of the crossing time. Is there
   any sub-sample refinement beyond linear? What is the direction gate and the minimum
   lap time?
2. **Trap geometry.** Where does the 50–75 m default width come from, and how is a
   start/finish line stored — two endpoints, or a centre point plus heading and width?
3. **Location pipeline.** Does it use `LocationManager`, `FusedLocationProvider`, or
   both? Does it ever call `GnssMeasurementsEvent` / request full tracking? (Expectation:
   no. If it does, that's the most interesting finding in the whole teardown.)
4. **Does it use the IMU at all?** Find every `SensorManager.registerListener` call and
   what rate it asks for. Is accelerometer data used for anything beyond a g-force
   readout — specifically, is it ever fused into position or speed?
5. **Channel model.** Enumerate the channel identifiers and their units. This is a good
   naming scheme to copy for your own schema and for VBO interop.
6. **Export writers.** The exact VBO and CSV v3 column sets and their units. Copy these
   so Circuit Tools opens your files cleanly.
7. **Session storage.** SQLite or a custom binary? What's the on-disk record for a fix?
   Determines whether you can recover your own existing sessions from the free version
   despite export being paywalled — which is a legitimate thing to want with your own data.
8. **Delta/predictive lap.** The exact algorithm — distance-based resampling of the
   reference lap, or time-based? Any decay on the prediction?
9. **The DIY device protocol.** Confirm it's plain NMEA 0183 over a TCP socket, and the
   expected sentence set. Useful if you ever want your own hardware to feed both tools.

### LapTrophy

1. **Lean angle — the big one.** Is it `atan(v·ψ̇/g)` from GPS, or does it read the IMU?
   If IMU, how does it handle an arbitrary mounting orientation? This single answer
   decides whether their lean channel is worth anything.
2. **Which features are behind the IAP?** Find the entitlement checks and what they
   gate. Faster than guessing from the store listing.
3. **Track and session format**, and what the CSV/GPX export actually contains.
4. **Location rate** requested from the OS.

### Not worth REA time

- **The VBO format** — Racelogic
  [publish the spec](https://developers.racelogic.co.uk/Portal/Tutorials/tutorialVBOfilestructure.html).
  Read the docs.
- **NMEA 0183** — open standard.
- **Circuit Tools** — it reads VBO; you only need to write valid VBO.

---

## If you do run it

Fold each confirmed finding back into [01-how-they-work.md](01-how-they-work.md),
replacing the `[VERIFY]` marker with what you found and where. A teardown is only worth
the time if it changes a decision — so for each answer, note which of our own design
choices it confirms or changes, and if the honest answer is "none", stop.

Note that the `[VERIFY]` markers in doc 01 are now **permanently acceptable as
unresolved**. Doc 01 is background research, not a specification, and nothing we build
depends on resolving them.
