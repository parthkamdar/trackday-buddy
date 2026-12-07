# Session fixtures

Real recorded rides. Never synthetic — synthetic data lives in `tdb synth` and may not
back an accuracy claim ([00-principles.md](../../../handbook/00-principles.html) P4).

**These are plumbing fixtures, not a use case.** Two of them were recorded on public
roads because that was the only real multi-channel data available before the first track
session, and they prove the capture chain end to end: 500 Hz inertial, 1 Hz GNSS, no
dropped records, a write path that had never run. **Road riding is out of scope and
always has been** — [P3](../../../handbook/00-principles.html) is "circuit riding on tarmac,
no street mode, no navigation". The app has one Start button and one Stop button, records
only between them, and has no concept of a route, a journey or an arrival. Nothing here
should be read as the beginning of one.

**The 2026-11-06 logs each report out-of-order timestamps** — 5, 1 and 63 backward
steps across the fix channel. All three hold two interleaved providers, and the count
scales with session length, so the interleave is the likely cause rather than a write
fault; per-provider monotonicity has not been checked, because `tdb fixes` does not
emit a provider column. Ingest drops such fixes and reports the count
(`Session.outOfOrderDropped`), so nothing silently believes them.

Stored via Git LFS. You need `git-lfs` installed, or these files check out as text
pointers and every test over them fails in a confusing way. See
[dev-setup.md](../../../handbook/dev-setup.html).

| File | What it is | Why it is kept |
|---|---|---|
| `road-bangalore-thighbag-20261028.tdblog` | 21.7 min, Note 10, phone in a thigh bag, urban Bangalore at night, 1.5 M records | The primary fixture. First recording with every channel live at once, and the one the ingest, ENU and TDCP work is built against. Close to worst-case multipath, which makes it a hard case rather than a flattering one. |
| `road-bangalore-pocket-20261028.tdblog` | 5.2 min, same phone, same evening, phone in a trouser pocket | Kept for the contrast. The orientation-stability figures in [STATUS](../../../handbook/STATUS.html) — 14.5°/s in a pocket against 1.09°/s in a bag — are derived from these two, and a number in a document that cannot be re-derived is just a claim. |
| `note10-device-profile-20261028.json` | capability probe output from the same evening | Both sessions carry this profile in their manifest. Without it the logs are data we cannot interpret. |

| `track-aruani-s1-20261101.tdblog` | 17.4 min at Aruani Grid, Note 10, **trouser** pocket, 1012 fixes, median accuracy 8 m | The first real track session this project has. Its GNSS is the *best* of the three and it is still unusable for gate-based lap timing. |
| `track-aruani-s2-20261101.tdblog` | 17.9 min, same day, 930 fixes, median accuracy 24 m, 13 % fix loss | The failure case. Anything that claims to time laps must either work on this or say plainly that it cannot. |
| `track-aruani-s3-20261101.tdblog` | 15.5 min, same day, 706 fixes, median accuracy 24 m, **24 % fix loss** | The worst of the three, and the one the app should have refused to report at all. |

The three road sessions of 2026-11-06 are the first logs a **v3** build wrote, which
means each one holds two location providers recorded at the same instant from the same
receiver. That is what answered [ADR 0014](../../../handbook/decisions/0014-record-two-location-providers-at-once.html):
`FUSED_PROVIDER` measures 105 % of what `gps` does and neither is known to be right, so
the fused provider recovers nothing. They are also the counter-case to Aruani — same
phone, 8 m median accuracy, 25 satellites — so whatever collapsed the position engine at
the track did not collapse it on the road.

| File | What it is | Why it is kept |
|---|---|---|
| `road-bangalore-pocket-r1-20261106.tdblog` | 11.6 min, Note 10, trouser pocket, Bangalore roads by day, 1482 fixes over 787 epochs, median accuracy 8 m | First of the three. Clean GNSS at 0.96 Hz per provider. |
| `road-bangalore-pocket-r2-20261106.tdblog` | 9.6 min, same phone, same ride, 983 fixes, median accuracy 8 m, one 22.8 s fix gap | Kept for the gap: the longest single fix dropout in any fixture here, on a session that is otherwise healthy. |
| `road-bangalore-pocket-r3-20261106.tdblog` | 25.3 min, 2907 fixes, median accuracy 8 m, 73.0 km/h top speed | The longest session in the set, and the one the provider comparison is quoted from. Its chord sum is 8.8 % over its Doppler distance, which is what a healthy fix stream looks like; `PathLength`'s KDoc models +31 % for i.i.d. 8 m noise, and that figure is modelled, not measured here. |

The four sessions of **2026-11-07** are the second trackday, and the most informative
data this project holds. They are the first logs of format **v4**, so the first to carry
satellite ephemeris — 474, 641, 160 and 167 navigation messages, and all four report
`Doppler velocity path yes`. They are also the first recorded with the phone in the
**breast pocket**, where it is meant to live. Our app and RaceChrono both recorded on the
Note 10 throughout, and for s3 and s4 a Pixel ran RaceChrono alongside as an independent
reference.

| File | What it is | Why it is kept |
|---|---|---|
| `track-aruani-s1-20261107.tdblog` | 11.9 min, Note 10, breast pocket, 15 median satellites, 12 m median accuracy, 474 nav messages | One gate crossing and no lap. Its 32 % Doppler coverage is the highest of the four, so it is the session the raw-Doppler ratio of 1.039 is measured on. |
| `track-aruani-s2-20261107.tdblog` | 9.6 min, 20 median satellites, 8 m, 641 nav messages, 9.6 valid ADR per epoch | **The corroboration fixture.** Our one clean lap reads 1:04.032 over 858 m; RaceChrono on the same phone read 1:03.92 over 859 m. 0.11 s and one metre apart, and the only external confirmation our lap timing has ever had. It is also the only session here that reports `READY — this session can support TDCP`. |
| `track-aruani-s3-20261107.tdblog` | 8.7 min, 11 median satellites, 16 m, 160 nav messages, 16 fix gaps | A failure with a witness. The Pixel recorded 5 clean laps and 5.500 km over the same minutes; this log yields no lap at all. |
| `track-aruani-s4-20261107.tdblog` | 13.6 min, 11 median satellites, 17.6 m, 167 nav messages, 34 fix gaps, worst 11.76 s | The worst of the four, and the best-witnessed. The Pixel recorded 9 laps of 0.860–0.905 km and 8.836 km total; this log gives two laps, neither clean, and 4.744 km. Any distance or lap work has to face this pair. |

**What these four settle.** The raw measurement channel ran at 1.00 Hz with **zero gaps**
in all four, while the position-fix channel lost up to 34 fixes and opened holes of
11.76 s. The same split appears in the 2026-11-01 sessions, which ran with no second app
at all and whose worst fix outage — 16.02 s — is longer than anything here. The receiver
kept tracking 38–43 satellite measurements every second throughout; what failed was the
vendor's position engine. The Pixel's references for s3 and s4 show the sky was fine.

The Pixel's own numbers live only as screenshots given by Parth, not as files here. Its 9
laps cluster within 45 m of each other at about +9 % over the 809 m centreline, which is
the closest thing to a truth reference this project has.

The three Aruani sessions are the subject of
[17-first-trackday-rca.md](../../../handbook/17-first-trackday-rca.html). They are kept
because every change to lap detection and to the trust verdict has to be judged against
them rather than against synthetic laps, which never surprise anyone.

`../reference/` holds RaceChrono's own CSV export of the same three sessions, recorded
on the same phone at the same time. **Each one stops at 121 seconds** — an export
setting nobody noticed — so they are not a lap-time or distance reference. They are
kept for the one thing they do prove: over the window they cover, the two apps' reported
positions differ by a median of 2.5–8.2 m, so both were seeing the same receiver.

None of the five road sessions contains a lap. **No session here has been ridden with the phone
where it is supposed to live**, which is the inside breast pocket of a racing suit — the
three Aruani ones were all recorded from a trouser pocket, and
[17 §F1](../../../handbook/17-first-trackday-rca.html) is what that cost.

## 2026-11-08 — two phones, two app instances, one walk

Four logs recorded **simultaneously**: the Note 10 and the Pixel 10, each running two
installs of the same build (`0.1.0-phase0+650b61d`, and `…-probe` for the second copy —
the `probe` build type exists so a second GNSS consumer can be our own app rather than
somebody else's). A 700 m walk, about four minutes, mount recorded as `tank bag`.

**This is a plumbing fixture and a device comparison, not a ride.** It was the
before-you-leave check for a road ride that did not happen. Nothing here supports a
claim about riding, and at 700 m the distance figures carry no reference of any kind —
there is no odometer reading for this walk.

**What it settles.** Two instances of our app recording at once do not disturb each
other. On both phones the pair agree to three decimal places on chord distance, Doppler
distance, top speed, moving seconds, dropouts, median satellites and median accuracy —
every row within +0.0 %. The fix counts differ only because the sessions started 40 s
apart.

**What it shows about the two receivers**, over the same minutes and the same sky:

| | Note 10 | Pixel 10 |
|---|---|---|
| raw GNSS measurements | **0 in both logs** | 10,892 and 12,563 at 1.00 Hz, zero jitter, no gaps |
| satellites the capability probe saw | 0 | 43 and 46 |
| bands | single (1575.42 MHz) | dual, L5 present |
| carrier phase (ADR) | absent | present, 57.2 % of measurements valid |
| receiver clock | absent | present |
| TDCP verdict | not ready | **`READY`** |
| fix rate, per provider, measured | GNSS 0.87 Hz | GNSS 1.00 Hz |
| median horizontal accuracy | 8.0 m | 6.80 m |
| GNSS hardware | Broadcom BCM4775, 2016 | S.LSI K042, 2023 |
| chord / Doppler | **1.208** | **0.981** |

**The fix-rate row says "per provider, measured" for a reason, and it has been wrong
twice.** It first claimed 1.00 Hz against 2.13 Hz. 2.13 Hz is the *merged* rate across
three location providers: the Pixel's GNSS and legacy streams share timestamps and
collapse to one epoch, while FUSED runs at 1.23 Hz and does not align, so the merge
yields about 2.1 distinct fix timestamps per second. The Note 10's merged figure reads
~1.00 Hz only because its three providers do share timestamps, so **the two merged
numbers are not measuring the same thing and must never be compared across devices.**

The correction then overshot, claiming both phones deliver GNSS at 1.00 Hz. That is the
*requested* rate, which both ask for and neither is free to change. **Measured** —
`tdb providers` over these two logs — the Note 10's GNSS stream runs at 0.87 Hz and the
Pixel's at 1.00 Hz, with FUSED at 1.05 and 1.23 respectively. The 0.87 is the Note 10's
three fix dropouts, worst 7.78 s, spread over a 218 s session; it is a real difference
and it is the receiver failing to deliver, not a different configuration. Quote the
measured figure and say which it is. The same caution applies to
the 46 % jitter `tdb inspect` reports on the Pixel's `gnss_fix` channel: both that and
`GnssObservations.medianFixRateHz` run over the merged stream, so for a log whose
providers do not align they describe the merge, not the receiver.

The last row is the one to come back to. Our two distance methods disagree by 21 % on
the Note 10 and by 2 % on the Pixel, on one walk at one time. That is the first evidence
that the chord-over-Doppler excess this project has been chasing is a receiver artefact
rather than a property of chord summing. One 700 m walk does not settle it.

**What it does not settle.** Why the Note 10 returned no raw measurements at all. Our
code did not change — between the build that recorded 30,596 raw measurements on
2026-11-07 and this one, the only `app/` changes are the `probe` build type and a
manifest label placeholder, and `CaptureService` registration is byte-identical and
unconditional. Neither log records a capture error, so nothing threw. Two candidates
remain: the BCM4775 serving only one full-tracking measurement client, or the raw path
having stopped working on that phone. **A single-instance recording on the Note 10
decides between them and has not been made.**

| File | What it is | Why it is kept |
|---|---|---|
| `walk-twoapp-pixel-main-20261108.tdblog` | 4.1 min, Pixel 10, Android 17, 800 fixes over 547 epochs, 10,892 raw measurements, 6.80 m median accuracy | The first log our code has written on any phone but the Note 10, and the first session anywhere in this set to report `READY — this session can support TDCP` from a receiver that also carries dual-band measurements. Any carrier-phase work is built against this. |
| `walk-twoapp-pixel-probe-20261108.tdblog` | 4.9 min, second install on the same phone, overlapping 247 s, 938 fixes, 12,563 raw measurements | The interference control. Two full-tracking raw clients on one receiver, both served completely. |
| `walk-twoapp-note10-main-20261108.tdblog` | 3.6 min, Note 10, 609 fixes over 229 epochs, **0 raw measurements**, 8.0 m median accuracy | The negative case. Fixes, status and 191 navigation messages all arrived; the per-satellite channel delivered nothing. Three of four GNSS channels working is a harder failure to explain than none. |
| `walk-twoapp-note10-probe-20261108.tdblog` | 4.4 min, second install, overlapping 217 s, 754 fixes, **0 raw measurements** | Kept with its pair: the zero is reproduced in both instances at once, so it is not one unlucky registration. |
| `pixel-main-device-profile-20261108.json`, `pixel-probe-device-profile-20261108.json` | capability probe output, 29.3 s and 30.0 s observation windows | Clean runs with empty `notes`. Record what the Pixel can do, and are what any Pixel accuracy target has to be derived from. |
| `note10-main-device-profile-20261108.json`, `note10-probe-device-profile-20261108.json` | same probe, same phone, same minutes | `satellitesSeen: 0`, `observationWindowSeconds: 0.0`, and `notes` reading "Raw GNSS registered but produced nothing in 0s." The capability probe saw the same failure the capture did, which is why a short probe run is not the explanation. |

**Both Pixel logs report `INTEGRITY NOT CLEAN` — 10 out-of-order timestamps each**, where
both Note 10 logs are clean. The 2026-11-06 note above attributes such steps to provider
interleave, and these logs also hold more than one provider, but that has not been
checked here and the count does not scale with length the way it did there. It is ours,
not the phone's, and it is unexplained.

## 2026-11-14 — the odometer ride, and the first ridden sessions on the Pixel

Two night rides through Indiranagar, Bangalore, on the Pixel 10, trouser pocket,
rider label `parth duke 390`. **The second carries the first physical distance
reference this project has ever had: a trip meter reading of 8.1 km.**

Every distance figure before these was checked against another app, another phone or
a map estimate. `handbook/reviews/odometer-ride.html` was written to get exactly this and
had never been run.

| File | What it is |
|---|---|
| `road-bangalore-pixel-s1-20261114.tdblog` | 5 min 23 s, 316 GNSS fixes, 12,897 raw measurements. `INTEGRITY NOT CLEAN` — 1 out-of-order timestamp, on `gnss_clock`. Chord 1.371 km, Doppler 1.295 km. |
| `road-bangalore-pixel-s2-20261114.tdblog` | 16 min 11 s, 944 GNSS fixes, 40,904 raw measurements, 948,754 records, `INTEGRITY clean`. **Odometer 8.1 km.** |

### What the odometer says

| Method | Distance | Against the trip meter |
|---|---|---|
| Doppler integration | **8.005 km** ±0.040 | −1.2 % |
| chord sum | **8.341 km** ±0.620 | +3.0 % |

`handbook/reviews/odometer-ride.html` pre-registered how to read this, before any data
existed: motorcycle odometers are built to read 3–10 % optimistic, so a correct app
should land *under* the trip meter. Doppler does. Chord lands above it, which is the
wrong side. **Doppler is the closer of the two methods**, and this is the first
evidence on the question that is not another piece of software.

It also pre-registered the failure case: 30–40 % under would mean the Aruani shortfall
reproducing on a road. We are at −1.2 %. **It does not reproduce.**

Read with two limits. The protocol asked for two phones and a reading per lap; this is
one phone and one reading, so it is a single comparison rather than the consistency
check it was designed to be. And chord's ±0.620 is wide enough to exclude nothing,
while Doppler's ±0.040 is too tight to believe — it propagates the receiver's reported
speed noise and no systematic term. **The point estimates are the result here, not the
intervals.**

### What they say about position, which is not one number

Measured against OSM road geometry (870 ways, 3,883 segments), the error splits hard by
road class, and a single median over all of them hides it:

| Road class | Fixes | Mean offset | Significance |
|---|---|---|---|
| primary | 221 | 0.4 m | 1.8 σ — noise |
| secondary | 143 | 0.2 m | 1.1 σ — noise |
| **residential** | 59 | **4.2 m east** | **7.3 σ** |

Named: Swamy Vivekananda Road 2.3 m median, 80 Feet Road 1.7 m, against 10th Cross Road
6.1 m, 12th Cross Road 6.9 m, 4th Cross Road 8.1 m. On a residential street that narrow,
4 m of lateral offset is most of the road, and it is visible on the phone's map. The
signature — consistent, lateral, only in the narrow streets — is multipath in a street
canyon. **It is not a global bias and must not be calibrated out with a constant**: a
4 m correction would spoil the main roads, where we are already at 0.2–0.4 m.

Two things unseparated: 59 residential fixes is a thin sample, and OSM's own geometry
for small residential roads is less reliable than for main roads, so some of the 4.2 m
may be the map rather than us. Riding one cross-road loop twice would separate them.

The method was checked before being believed: displacing the whole track 15 m east
drives the median from 2.4 m to 5.3 m, 30 m east to 9.6 m, 85 m north-east to 13.2 m.
In a dense grid every point is near *some* way, so without that control the figure
would have meant nothing.

### Carrier phase, which changes what handbook/13 assumed

`road-bangalore-pixel-s2-20261114.tdblog` reads **`READY — this session can support
TDCP`**: 368 navigation messages, receiver clock present, 47.3 % of measurements
carrying a valid ADR, **20.2 valid per epoch** against the 3 a velocity solution needs,
dual-frequency across BEIDOU, GALILEO, GLONASS, GPS, QZSS and SBAS.

`handbook/13-metrics-feasibility.html` says "do not plan on TDCP improving this row". That
was written on Note 10 data, where Aruani gave 6.2–15.4 % valid ADR. On the Pixel the
figure is three to seven times better. The sentence is now out of date and the row is
worth re-opening — carrier phase improves the *shape* between fixes, which is the gap
that matters for a corner line.

## 2026-12-05 — Aruani on the Pixel, with a RaceChrono reference for every lap

Three sessions at Aruani Grid, Pixel 10, rider label `parth duke 390`, **with RaceChrono
recording on the same phone at the same time**. All three `INTEGRITY clean`.

> **Two corrections to this section, 2026-12-05, found while re-deriving its numbers for
> [handbook/20](../../../handbook/20-aruani-on-the-pixel.html).**
>
> 1. **The mount was the *breast* pocket, not the trouser pocket.** All three manifests read
>    `mount breast pocket`. It matters: the breast pocket is where the phone is meant to live,
>    every earlier Aruani session was a trouser pocket, and 17 §F1 is about what that cost. So
>    these are the first track sessions from the correct position on the correct device.
> 2. **The `Fixes` column below is the *merged* multi-provider count**, at ~2.07 Hz — the figure
>    `handbook/STATUS.html`'s defect list says must never be compared across devices. The GNSS
>    provider alone delivers **674 / 586 / 1,063** fixes at ~1.00 Hz, and that is what
>    `tdb laps` ingests and what every lap and distance number here is computed from.
>
> Everything else in this section re-derived exactly as written.

| File | Duration | Fixes | Raw measurements | Median h-acc | Max sats |
|---|---|---|---|---|---|
| `track-aruani-pixel-s1-20261205.tdblog` | 11 min 16 s | 2,089 | 36,138 at 1.00 Hz | 7.65 m | 45 |
| `track-aruani-pixel-s2-20261205.tdblog` | 9 min 48 s | 1,815 | 27,596 at 1.00 Hz | 13.11 m | 42 |
| `track-aruani-pixel-s3-20261205.tdblog` | 17 min 44 s | 3,244 | 52,169 at 1.00 Hz | 12.24 m | 45 |

### The Aruani distance shortfall does not reproduce on the Pixel

| | ours | RaceChrono | |
|---|---|---|---|
| S1 | 6.29 km | 6.327 km | **−0.6 %** |
| S2 | 6.20 km | 6.380 km | **−2.8 %** |
| S3 | 12.65 km | 12.842 km | **−1.5 %** |

Against the same comparison on the Note 10 at the same circuit on 2026-11-01:
**−28.4 %, −38.4 %, −37.7 %** (`handbook/17-first-trackday-rca.html` §4). That shortfall was
the project's largest open defect at a track. It is a Note 10 result, not ours.

### Lap times agree with RaceChrono to tens of milliseconds

Eight laps — the ones where our detector found both crossings and both systems report a
complete lap, S2's 1–4 and S3's 6–9: **mean +26 ms, sd 83 ms, worst +167 ms.** The
competitive-baseline gate wants sigma < 50 ms, so it still reads FAIL — but the gate had
never run at all before today, because no RaceChrono session reference existed.

> **Read that sd carefully, 2026-12-05.** 83 ms is the *population* standard deviation of a
> subset chosen after seeing the answer; on the gate's own convention (sample sd, which is what
> `tdb compare` prints) the same eight laps give **88.5 ms**. **No command in this repo prints
> either figure.** What `tdb compare` actually reports is **sigma 460.5 ms on S2 and 62,288 ms on
> S3**, with **S1 unable to align at all** (2 laps overlap, 3 needed), because the misdetected
> laps sit in the same statistic. That is correct behaviour, and the gate fails by much more than
> the eight good laps suggest.

S3's laps 6–9 are the cleanest run: −91, +79, +34, −62 ms. One of them is a 178.9 s lap
matched to **79 ms**, which is a stronger check than a fast lap: the two systems agreed
across three minutes of riding that included whatever made it long.

### What is wrong is gate crossings, not timing

S1 detected 2 laps where RaceChrono found 6, with "4 gate crossing(s) MISSED across 2
spans"; S3 found 9 where RaceChrono found 13, merging two pairs. **Where a crossing is
found the time is right to ~100 ms; where one is missed the lap is simply absent.** That
is a different defect from the one `17` describes and it is now the binding one.

Also recorded here: **our own cleanliness gate rejected every lap it timed correctly.**
`tdb laps` marked 0 clean of 5 in S2 and 0 clean of 9 in S3 with "GPS dropped out during
this lap", on laps whose times match RaceChrono to under 200 ms. The flag is too strict,
or it is flagging dropouts that do not affect lap timing.

### RaceChrono on the same phone did not harm our raw channel

The open question from `handbook/reviews/second-gnss-consumer-ab.html`. RaceChrono ran on the
Pixel throughout all three sessions, and the raw GNSS channel delivered **36,138 / 27,596
/ 52,169 measurements at a flat 1.00 Hz**, dual-frequency across six constellations, with
42–45 satellites used. No sign of a second full-tracking consumer costing us anything.
One phone, three sessions — not the A/B/A toggle that page asks for, but far more direct
evidence than existed before.

> **The *position* channel is a different story, and there is no A condition — 2026-12-05.**
> S1 ingests clean with 7.65 m median accuracy and no gaps. **S2 and S3 reject 51 and 48 fixes
> for accuracy worse than 32 m and open 31 and 24 holes of 2–8 s.** That is the Note 10's
> raw-good / position-bad split appearing on the Pixel in milder form. **Every session that day
> had RaceChrono running**, so a second consumer cannot be ruled in or out as a cause, alongside
> track riding, the sky and the time of day. Thermal is excluded: nothing throttled, and the
> cleanest session ran warmest.

**These three sessions are the subject of
[handbook/20-aruani-on-the-pixel.html](../../../handbook/20-aruani-on-the-pixel.html)**, which carries the
full account, what it attributes in 17, and the five defects it exposed.

### The references, and where they came from

`tests/fixtures/reference/racechrono-aruani-s*-20261205.csv`.

**No paid export was involved.** RaceChrono's free *share session* produces a `.rcz`,
which is a zip holding `session.json` — and that file carries every lap's start and
finish timestamp in epoch milliseconds, plus `bestLaptime`, `lapCount` and
`lengthDistance`. The CSVs here are those boundaries converted to the lap-number and
session-elapsed-seconds pair `ReferenceLaps.RaceChronoCsv` reads. The conversion is
arithmetic on timestamps and nothing else.

This closes the gap recorded as "no RaceChrono session export exists", and it does so for
free, repeatably, for any future session. **The procedure is written up at
[handbook/reviews/racechrono-reference-export.html](../../../handbook/reviews/racechrono-reference-export.html).**

> **Two things about these three CSVs, 2026-12-05.**
>
> 1. **Each one duplicates its final row and so carries a phantom 0.000-second lap.**
>    `RaceChronoCsv.parse` derives a lap from the interval between consecutive lap numbers and
>    drops the last group, so the duplicate is *not* needed to close the last real lap — removing
>    it yields exactly RaceChrono's counts (6, 6, 13). Harmless here by luck, since the phantom
>    went unmatched in both aligned sessions; it would dominate sigma if an alignment matched it.
>    **Not corrected: changing a committed reference changes what the gate reads.**
> 2. **The claim was in `11 §5` and `18 §8.6`, not `10 §10`** — 10 has three sections and says
>    nothing about exports. Both have been corrected, as has `STATUS`.
>
> **And the three RaceChrono *distances* above are nowhere in this repo.** They come from
> `lengthDistance` read off a screen; these CSVs carry lap boundaries only. So the distance
> comparison — the headline result of this trackday — **cannot be re-derived or made a gate**.
> Committing the three `.rcz` files would fix it; they are small and `tdb import-track` already
> reads the format.
