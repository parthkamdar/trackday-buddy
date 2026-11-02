# 0015 — The lap debounce comes from the track, never from the crossings we found

- **Status:** accepted
- **Date:** 2026-11-02
- **Corrects:** [17 §F3](../17-first-trackday-rca.md) — the mechanism is real, the Aruani
  evidence for it was not

## Context

`LapDetector` rejects a candidate crossing that is too close to the previous one, because
a rider stopped on the line walks back and forth across it under position noise and each
pass looks like a lap. The floor was **half the median gap between the crossings the
detector had already found**.

That is a feedback loop. Miss a crossing and the median gap becomes two laps; the floor
becomes a whole lap; the next genuine crossing is now below the floor and is rejected,
which widens the gaps again. There is no state from which it recovers, and the worse the
input the harder it bites. The circuit's own length was in the track file the whole time.

Aruani on 2026-11-01 printed the loop's fingerprints: floors of **857 m, 395 m and
1069 m** across three sessions of the same 809 m circuit, two of them above a whole lap.

## Decision

The floor is `MIN_LAP_DISTANCE_FRACTION` (a half) of **`TrackFrame.lengthM`** — the
circuit's centreline, measured once, the same number whatever the detector sees. Aruani:
404 m, in all three sessions.

Three things follow from it.

1. **Comparability is a separate question, answered by the session.** Whether a lap is
   `CLEAN`, `SHORT` or `LONG` is "is this lap like your others", and only the laps can
   answer that, so its reference is the median of the laps actually reported — not the
   candidate gaps it used to be, and not the circuit either. The floor asks "could this be
   a lap of this circuit at all", and only the track can answer that. Conflating the two
   is how an 809 m circuit got a 1069 m floor.
2. **No centreline is an ordinary case, and it says so.** The primary track-creation path
   is a rider arriving somewhere we have never heard of (P6), and `StartFinishPlacement`
   runs this detector precisely in order to *find* the loop. There the median gap is the
   only thing there is, so it is still used — and the note now reads "half the median gap
   between the crossings found — no centreline, so a missed crossing raises this floor",
   which is a warning rather than a measurement.
3. **Half, not less.** A genuine short lap — a cut track, a missed corner — must still
   appear and be flagged. And the distance we measure along the ridden path can be far
   short of the ground: on 2026-11-01 it was 30–40 % low ([17 §4](../17-first-trackday-rca.md)),
   so a real 809 m lap measured about 500 m. Half the circuit admits that and still
   rejects a bike wobbling on the line.

## The correction to 17 §F3

F3 said genuine crossings were thrown away at Aruani, reasoning from the floors standing
above a lap length. **They were not.** Every candidate crossing is now pinned in
`AruaniLapDebounceTest`, and the gaps between them are:

| | gaps between every candidate crossing, in metres |
|---|---|
| S1 | 917, 1715, 3038, **135** |
| S2 | **357**, 1848, 554, 792, **230**, 2129 |
| S3 | **346**, 2140 |

The bold ones are what the debounce rejected. The largest is 357 m against a measured lap
of about 500 m, so **none of them is a lap**, and all three are rejected by the 404 m floor
exactly as they were by the old one. Lowering the floor from 1069 m to 404 m recovers
nothing: the lap counts are still **3 / 4 / 1** against RaceChrono's 6 / 13 / 9.

"The floor stood above a lap length" was true and alarming and not the cause. The cause is
[F2](../17-first-trackday-rca.md): across three sessions holding 28 ridden laps the gate
test produced **5, 7 and 3** candidate crossings at all. The gate is not being crossed.

This ADR stands anyway. A rule that cannot recover from its own blind spots is a defect
whether or not it has fired yet, and this one would have fired the moment the velocity work
(B1/B2) started finding more crossings — because a floor derived from a session's early,
sparse crossings would have begun rejecting the new ones.

## Consequences

- One number from the track replaces a number the detector computed about itself. Nothing
  track-scale is hard-coded; `MIN_LAP_DISTANCE_FRACTION` is the only constant and it is
  dimensionless.
- `detect` takes `track: TrackFrame? = null`. Callers that hold a track file pass it;
  `StartFinishPlacement` and `tdb make-track`, which have no track yet, do not.
- ~~**Two call sites are not yet wired** and still get the fallback: `DebriefPipeline`
  (which already builds the frame, three lines below the `detect` call) and
  `MainActivity`.~~ **Both wired 2026-11-02 in `b1024ce`**, so the rider-facing debrief
  and the on-phone replay no longer derive the floor from their own crossings.
  `StartFinishPlacement` and `tdb make-track` stay on the fallback by design — they have
  no track yet.
- `AruaniLapDebounceTest` pins the lap counts at 3 / 4 / 1 and the candidate gaps above,
  so the velocity work shows up there as the improvement it is, and so nobody reads
  3 / 4 / 1 as fixed.

## What this does not fix

Lap detection at Aruani. A4 was the wrong suspect; F2 and Group B are the problem. The
honest statement after this change is that the debounce is now defensible and the gate is
still missing most laps.
