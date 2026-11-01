# 0013 — An observation is a channel the receiver reports, not anything computable from one pass

- **Status:** accepted
- **Date:** 2026-11-02
- **Amends:** [0010](0010-the-road-ride-is-the-instrument.md)

## Context

ADR 0010 opened one hole in P4's wall. Coaching metrics stay `Suppressed` until a
fixture validates them; *observations* ship, because they "restate the receiver's own
channel, carry the receiver's own accuracy, and can be checked against an odometer".

Seven ids went into `MetricValidation.OBSERVATIONS`. Six of them meet that test.
`PEAK_LATERAL_ACCELERATION` does not, and I did not notice, because I wrote the test
and the list in the same sitting and never ran one against the other.

At Aruani on 2026-11-01 the app told a rider his hardest change of direction was
**2.65 g**. A motorcycle tyre gives about 1.3 g. The figure is
`|Δbearing| / Δt × speed`, computed from a bearing channel that was absent for 210
fixes of that session and logged as `0°` (see
[17 §F4, §F5](../17-first-trackday-rca.md)).

The number was wrong because the input was broken. It **reached the rider** because of
the category error.

## Decision

An observation is a value the receiver reports directly, restated in rider units and
carrying the receiver's own stated accuracy. Nothing else.

`OBSERVATIONS` is therefore:

- `DISTANCE_RIDDEN` — the Doppler speed channel integrated over time
- `MOVING_TIME` — the same channel thresholded
- `SESSION_TOP_SPEED`, `MEAN_MOVING_SPEED` — the same channel
- `PEAK_ACCELERATION`, `PEAK_DECELERATION` — the first derivative of that one channel,
  along the direction of travel, where the receiver's speed accuracy still bounds the
  answer

`PEAK_LATERAL_ACCELERATION` leaves the list. It combines **two** channels, one of them
(bearing) that the receiver frequently does not supply at all, and it is a derivative
of a derivative. It is suppressed until a fixture validates it, like every other
inference.

Two guards, so this cannot be re-litigated by accident:

1. A metric may only enter `OBSERVATIONS` if every input is a channel the log records
   directly and the receiver states an accuracy for.
2. A physical ceiling on every acceleration the app prints. Nothing above about 1.5 g
   reaches a rider; above that the correct output is a suppression, because no
   motorcycle did it.

## Consequences

- One fewer figure on the debrief, and it was the only one on that page that was
  physically impossible.
- The road-ride-as-instrument argument is unchanged. Distance, speed and time are what
  a rider can check against an odometer; lateral acceleration never was.
- Guard 1 is a sentence, not a test, until someone writes the test. Until then the
  existing `MetricValidationTest` guard — which fails if a known coaching metric enters
  the list — is the only enforcement, and it would not have caught this one.

## What this does not fix

The bearing channel is still logged as `0°` when absent. That is a capture defect
(17 §F4, roadmap A2), and it must be fixed whether or not this metric ships.
