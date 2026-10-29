# 0008 — Building and validating are separate tracks

Date: 2026-10-30 · Status: accepted

## Context

The build order in [11 §7](../11-engineering.md) was a single chain: each phase ended
with a gate, and several of those gates needed a trackday. Aruani is a half-day and
comes round about once a week.

That put a scarce resource on the critical path of work that never needed it. The UI
was phase 8 of 9 and needs no real data at all. STATUS.md listed "every accuracy gate
in 11 §5" as blocked on a real ride — but eight of the nine gates need no trackday, and
six of them need no second device.

The cost was already visible. A session recorded before log format v2 carries no
satellite geometry, so it can never support phase 2. That trip produced a fixture that
cannot answer the question it was taken for.

## Decision

**The build track and the validation track advance independently.** Building runs every
day against synthetic and road data. Validation runs when track data arrives, and it
validates whatever is built at that moment — so one fixture can close gates in phases
written months apart.

**Every metric ships `Suppressed("not validated against a track fixture")`**, with a
test asserting the suppression. This is what the `Value | Suppressed` type was always
for. Validating a metric then means adding a fixture and a gate, not writing the metric.
Today, validating a metric means building it first.

**A trip is a scripted harvest, not a development step.** The capture protocol is
written before leaving: two minutes stationary for the noise floor, N clean laps, one
lap with the phone in the wrong place, one deliberately slow lap, RaceChrono running
throughout. The number to maximise is questions answered per trip.

**A fixture-completeness check runs before any trip.** A CI test asserts the log schema
carries every field every later phase needs. The expensive failure is not a bug, it is
a trip that produced an unusable fixture.

**The comparison harness is built before the next trip, not after it.** `tdb compare
--ours X --racechrono Y` turns a week of hand analysis into one command, and it can be
validated on a road loop with both apps running.

**Phase 8 (UI) moves early.** It needs no real data, it is the only way to judge
whether a finding teaches anything (P5), and it must work on the phone at the trackday
for the rider to know they captured well.

## Consequences

- Phase numbers are now names, not an order. They are referenced from code comments and
  older ADRs and will not be renumbered. The order to build in lives in STATUS.md.
- Some of what gets built ahead of validation will be wrong in ways only a track
  reveals, and will be reworked. That is cheap here and only here: everything derived is
  reproducible from raw, so rework means re-running `:replay`, never re-recording.
- A metric that is built but suppressed is invisible to the rider, which is the correct
  default under P4. The risk is a drawer of suppressed metrics nobody validates; the
  per-trip protocol is what drains it.
