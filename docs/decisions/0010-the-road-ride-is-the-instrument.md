# 0010 — The road ride is the instrument, and an observation is not a coaching claim

Date: 2026-10-30 · Status: accepted

## Context

Two commutes on 2026-10-30 recorded 706,190 and 581,490 records, 416 and 419 fixes,
both dual-band with valid carrier phase. On the phone they read as blank pages. Three
separate causes, and only one of them was a decision anyone made.

**One.** `DebriefPipeline.run` returned null when the track had no start/finish line,
so no track meant no laps meant no pipeline meant no screen. A ride that happened was
indistinguishable from a capture that failed.

**Two.** Everything the pipeline computed was hung off a `LapSet`.
`TrackTraceBuilder.build` takes laps; `CornerPhases.analyse` takes a lap; the metric
table is a table of corners seen repeatedly. That is correct for the metrics it was
built for — [10 §1](../10-product-spec.md)'s suppression column reads "< 3 clean laps",
"< 5 clean laps", "< 10 laps", because left/right asymmetry and brake-point scatter are
*spreads across repetitions* and a single pass has no spread. It was never correct for
distance, top speed, time moving or peak braking, which need one pass. A lap had
quietly become the unit of everything, and nobody decided that.

**Three.** `MetricValidation.VALIDATED` is empty ([ADR 0008](0008-build-and-validation-are-separate-tracks.md)),
so every metric suppresses — correctly, and at a circuit with twenty laps it still would.

Underneath all three sits a scheduling problem this project cannot engineer its way
around. **A trackday comes round about once a week. A commute comes round twice a
day.** Eight of the nine accuracy gates in [11 §5](../11-engineering.md) need no
circuit, and the reason they can be closed at all is that road data is frequent. But a
pipeline that shows nothing without a track cannot be checked on the road, and a
validation strategy whose instrument is unreadable is not a strategy.

[P3](../00-principles.md) says "circuit riding on tarmac… no street mode, no
navigation", and that is binding. The tension is only apparent: P3 settles what the
*product* is for. It does not say the app may not tell a rider what their recording
contains — and [14-road-testing.md](../14-road-testing.md) already makes road rides a
first-class development tool.

## Decision

**`DebriefPipeline.run` never returns null, and takes a nullable track.** No line still
means no laps, because a start/finish is never inferred (P6) — inventing one gives
entirely plausible lap times measured from the wrong place, and nothing downstream could
detect it. But the stages that could not run are null fields with a sentence in
`limitations`, and the ride is described either way.

**A session digest is computed from fixes alone.** `SessionDigest` gives distance, top
speed, time moving, average moving speed, hardest braking, hardest acceleration and peak
lateral acceleration, from a `List<FixSample>` and nothing else. `SessionDigest.forSpan`
gives the same figures for one lap, so a rider who completes a single lap has a
benchmark instead of waiting for three.

**Observations ship; coaching claims wait.** `MetricValidation.OBSERVATIONS` passes the
validation gate, and the line is drawn at *claims about technique*, not at numbers:

| | A gated metric | An observation |
|---|---|---|
| What it is | an inference about the rider | the receiver's channel restated |
| How it is built | segmentation → corner model → comparison across laps | integrated or differentiated directly |
| How it can be wrong | silently, at any of those steps | by the receiver's own stated accuracy |
| How it gets checked | a second timing system at a circuit | an odometer, a speedo, a map |

Nothing in `OBSERVATIONS` is ranked, compared across laps, or turned into advice. A
test fails if a coaching metric is ever added to it.

**A value whose uncertainty exceeds it is suppressed.** `Metric.meaningful` returns
`Suppressed(UNCERTAIN)` rather than `Known`. "0.23 g ±1.55" is the receiver saying it
does not know, written in the shape of a number that does — and a rider skims the figure,
not the tolerance. P4 says a value ships with its uncertainty; the corollary nobody had
written down is that when the uncertainty swallows the value there is nothing left.

**Peak lateral acceleration is named "hardest turn", never lean angle.** It is the
rider's *path* curving, which GNSS sees directly. A pocket-carried phone cannot know the
motorcycle's attitude ([13](../13-metrics-feasibility.md)) and the same lateral
acceleration is reached at very different lean angles on different machines.

**`tdb ride <session>` is the desktop instrument.** It asks for a log and nothing else,
because the thing a road ride does not have is a track with a start/finish line.

## Consequences

- The road is now a usable instrument. Every figure in a digest can be checked against
  something the rider already has, which is how the suppressed table eventually drains.
- `:core` gains `PathLength`, lifted out of `LapDetector` so that lap debounce and
  "how far did you ride" cannot measure distance differently. One ride, one answer.
- P4's wall has exactly one documented hole in it, with a test guarding the edges. That
  is a real cost and the reason it is an ADR rather than a commit.
- The phone shows numbers before anything has been validated at a track. The risk is
  that a rider — currently Parth — comes to trust a figure by familiarity. The mitigation
  is the uncertainty printed beside every one of them, and that none of them is advice.
- This is **not street mode** and must not grow into one. No navigation, no route
  history, no trip log, no scoring of road riding. The digest exists because a track
  session is rare and the instrument has to be available daily.
