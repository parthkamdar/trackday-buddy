# Testing on the road, not at the track

Aruani is a half-day and happens once a week at best. A loop near home happens any night
you feel like it. This says what a road loop can and cannot prove, so track time is spent
only on the things that genuinely need a track.

The short version: **almost everything can be tested on a road loop, and the road is the
harder case for GNSS.** Buildings and trees cause multipath; a kart track is open sky.
Something that times laps correctly on a street block at night will not get worse at
Aruani.

## What a road loop proves, and what it does not

| | road loop | needs the track |
|---|---|---|
| The new v2 channels actually arrive on the phone | **yes** | |
| `tdb inspect` says READY for carrier-phase work | **yes** | |
| Distance is measured correctly | **yes** — against an odometer | |
| Crossings are detected and laps counted | **yes** | |
| Lap-to-lap consistency (sigma) is computed | **yes**, but see below | |
| Micro-sectors produce something a rider can read | **yes** | |
| The map overlay lands on the right ground | **yes** | |
| The phone records properly in a breast pocket | **yes** | |
| Pre-flight, Check last session, Lap times on the phone | **yes** | |
| Battery and heat over 20–30 minutes | **yes** | |
| | | |
| Battery and heat over four hours in direct sun | | **track** |
| Behaviour above ~100 km/h | | **track** |
| That `aruani-grid.tdbtrack` is right | | **track** |
| Accuracy gates against RaceChrono | | **track** |

Two caveats on the ones marked yes:

- **Sigma means less on a road.** Lap-time spread at a track measures the rider. On a
  road it measures traffic lights and oncoming cars. Use it to check the number is
  produced and is plausible, not to judge consistency.
- **Speed range is wrong.** A road loop is 30–50 km/h; Aruani is 40–80. Close enough that
  nothing about the sampling changes, far enough that lap times do not transfer.

## Picking a loop

Four rules, and the first is the one that matters:

1. **At least 500 m round, ideally 800 m to 1.5 km.** At 1 Hz and 40 km/h the phone gives
   one fix every 11 metres. A 150 m roundabout is thirteen fixes a lap — not enough for
   lap detection to mean anything, and the timing gate would span a tenth of the loop.
   Aruani is 812 m; a loop near that size tests the real thing.
2. **Closed, and ridden the same way round every time.** The gate is one-way on purpose.
3. **Five laps or more.** Micro-sectors need at least two; five gives a spread worth
   looking at.
4. **Pick the start/finish somewhere straight and slow-ish.** A gate placed on the fastest
   part of the loop has to be wider to catch a noisy position, and a gate placed in a
   corner may face the wrong way. `tdb make-track` warns about both.

A quiet block of streets, an empty industrial estate at night, or a large car park all
work.

## The test, step by step

### 1. Record

Phone in the inside breast pocket, same as a trackday. On the app: **Pre-flight**, then
start the capture, ride the loop five or more times, stop.

While you are out there, **note your odometer before and after** — that is what checks the
distance measurement, and it takes no extra time.

### 2. Pull the file

```bash
adb shell ls /sdcard/Android/data/com.trackdaybuddy.app/files/sessions
```

```bash
adb pull /sdcard/Android/data/com.trackdaybuddy.app/files/sessions/<name>.tdblog tests/fixtures/sessions/
```

### 3. Check the recording itself, before anything else

```bash
./tdb inspect tests/fixtures/sessions/<name>.tdblog
```

Looking for: **clean**, no losses, GNSS at 1.00 Hz, IMU at 500 Hz, and in the
**RAW GNSS PROCESSING** block the word **READY**. Every session recorded before
2026-10-29 says NOT READY — if this one does too, the v2 channels are not arriving and
nothing else matters until that is fixed.

### 4. Make a track out of the loop

Open the loop in Google Maps, right-click the spot you want the start/finish, copy the
coordinates. Then:

```bash
./tdb make-track tests/fixtures/sessions/<name>.tdblog tracks/home-loop.tdbtrack --at 12.9716,77.5946 --name "Home loop"
```

It places the line there, works out which way it faces from the path you actually rode,
sizes the gate from the accuracy your receiver reported, and then **times the ride it just
came from** so you find out immediately whether the line works. If it does not, it tells
you what went wrong and what to run instead.

If you would rather not hunt for coordinates, `--at-seconds 90` places the line wherever
you were ninety seconds in.

### 5. Read the laps

```bash
./tdb laps tests/fixtures/sessions/<name>.tdblog --track tracks/home-loop.tdbtrack
```

### 6. Look at it

```bash
./tdb map tests/fixtures/sessions/<name>.tdblog --track tracks/home-loop.tdbtrack --satellite --out loop.svg
```

The trajectory should sit on the streets you rode. Where it wanders off them you are
seeing GNSS error directly, which is more useful than reading about it.

## What good looks like

| | expected |
|---|---|
| `inspect` | clean, 1.00 Hz GNSS, 500 Hz IMU, **READY** |
| laps found | one fewer than the number you rode |
| lap distances | all within a few percent of each other |
| total distance | within ~2% of your odometer |
| sigma | produced; the value itself means little on a road |
| map | trajectory on the right streets |

## What each failure means

**`inspect` says NOT READY.** `GnssStatus` or `GnssClock` are not arriving. This is the
one that must be fixed before Aruani — a session recorded without them can never be used
for carrier-phase work, and the data cannot be recovered afterwards.

**No laps, zero crossings.** The line is not where you think it is. Draw the map with
`--track` and look at where the gate sits.

**One lap came out roughly double.** A crossing was missed. `make-track` sweeps gate
widths and tells you one that works.

**One lap came out roughly half.** The gate is catching the loop somewhere else too — it
is too wide, or the loop doubles back near it.

**Distance is off by about a third.** The distance measurement regressed to summing
positions instead of integrating speed. There is a test for this
(`DistanceMeasurementTest`); it should have failed first.

**Lap times are implausible but consistent.** The gate is in the wrong place but catching
something regularly — a side road crossed every lap, for instance. The map settles it.

## Keeping the good ones

A road session that exposes something is a fixture worth committing, same as the two from
2026-10-28. They are the only thing that stops a bug coming back.
