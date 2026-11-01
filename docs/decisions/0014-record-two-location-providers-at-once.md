# 0014 — Record two location providers at once

- **Status:** accepted
- **Date:** 2026-11-02
- **Answers:** [17 §4](../17-first-trackday-rca.md), the open question

## Context

At Aruani on 2026-11-01 our distance under-read by 30–40 %. RaceChrono, **on the same
phone at the same moment**, agreed with the bike's odometer to within 4 %. Over the
window where both logs overlap, the two apps' reported positions differ by a median of
2.5–8.2 m, so they were reading the same receiver and neither was doing anything exotic
to the fixes it got.

We do not know how RaceChrono succeeded. Three candidates, none tested:

1. it reads the **fused provider** — GNSS blended with the phone's inertial sensors —
   rather than raw `GPS_PROVIDER`;
2. it requests a **higher update rate**, keeping the GNSS engine out of duty cycling;
3. it computes its own velocity from **raw measurements**.

The third is phase 2 and we are building it regardless. The first two are a difference
in four lines of `LocationRequest`, and until they are excluded we may be building a
filter to solve something a different request solves for free.

Guessing is not available: the only way to compare two providers fairly is to have both
of them over the same ride.

## Decision

**Log format v3 adds a provider byte to every GNSS fix, and capture registers two
listeners.**

- `GPS_PROVIDER` is asked for 100 ms. The Note 10 answers at 1 Hz, and that *is* the
  answer to candidate 2 — a faster request does not change what the engine delivers.
- `LocationManager.FUSED_PROVIDER` (API 31, no Play Services dependency) is asked for
  1 Hz. Not 100 ms: a bench capture on 2026-11-02 asked it for 100 ms and received
  **nothing at all**, while the system log showed its own engine reporting *"location
  delivery blocked — too fast"*.
- The streams are **never merged**. `SessionIngest.ingest(records, provider)` takes one
  provider at a time and defaults to `GNSS`, so every existing caller and every existing
  log behaves exactly as before. Interleaving two providers would produce a fix sequence
  no receiver ever emitted, with a sampling rate and a noise character belonging to
  neither.
- `tdb providers <session>` runs the identical pipeline over each stream and prints the
  figures side by side. It decides nothing; a measured distance does that.

Two smaller things ride along, because they are in the same code and the comparison is
worthless without them:

- **`hasSpeed()` and `hasBearing()` are now checked.** Android returns `0.0f` when the
  channel is absent, so "unknown" was being logged as "stationary" (17 §F4). Capture now
  writes `NaN`, and `FixClassifier` rejects such a fix with its own reason rather than
  letting a NaN into fifteen call sites that consume speed.
- **`LogWriter.writeGnssFix` has no default for `provider`.** It had one for about an
  hour. In that hour a fused fix reached the queue, was written back as `GNSS` by a
  dispatch that did not pass the field, and `tdb providers` reported one stream — the
  feature measuring nothing, silently, exactly as designed to fail. A default at a
  writer means "whatever the caller forgot", and what is forgotten at a writer is gone:
  the log is the only copy.

## Consequences

- One extra byte per fix: about 1 kB per 20-minute session.
- Older logs read back unchanged and their fixes are `FixProvider.GNSS`, which is what
  they were. `OlderLogsStillReadTest` runs over the committed Aruani fixtures, because
  those files will never be re-recorded and a reader that mis-framed them would produce
  plausible nonsense rather than an error.
- Battery: a second listener on an engine that is already running. Unmeasured, and worth
  watching on the four-hour thermal run.
- If the fused provider turns out to be the answer, this decision gets superseded by one
  about which provider the app *uses*. This ADR deliberately does not make that choice —
  it only makes it measurable.

## What would settle it

One ride over a measured distance, on a v3 build, then `tdb providers`. Nothing about
this needs a trackday.

## Verified so far

The tag works end to end: a bench capture indoors recorded six fused fixes and zero GNSS
fixes (no sky), and `tdb providers` reported exactly that. **Both streams populated at
once has not been observed** — that needs open sky, and it is the first thing the ride
will show.
