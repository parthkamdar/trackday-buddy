# 0004 — No live UI, and the phone rides on the rider

Date: 2026-10-28 · Status: accepted · Supersedes [0003](0003-live-lap-board.md)

## Context

[0003](0003-live-lap-board.md) chose a line-triggered lap board: black screen all lap,
one number on crossing the line. It assumed the phone would be mounted on the
motorcycle, because a number you cannot see is not feedback.

Two things turned out to be false.

**Mounts are not allowed at most Indian trackdays.** The phone goes in the inside breast
pocket of the racing suit. There is no mounting decision to make — the constraint is the
venue's, not ours.

**A live number was never wanted.** The purpose is recording during the session and
looking at the data afterwards, most likely by hand. Nobody asked for feedback on track.

The 2026-10-28 road sessions then measured what body carriage costs. With the bike
stopped, the gravity direction moved a median of 14.5°/s in a trouser pocket and 1.09°/s
in a thigh bag, against a ±1.5° lean-angle budget. A chest pocket inside leathers will be
steadier than either, and it is still a torso rather than a chassis.

## Decision

**No live UI at all.** The app records a session and stops. Everything a rider sees is
after the session, off the bike.

**The phone is carried on the rider, never mounted.** Every design decision assumes the
IMU measures the rider's torso and that its orientation relative to the motorcycle is
unknown and changing.

Derived rule 3 in [00-principles.md](../00-principles.md) changes from "screen dark on
track, one line-triggered number" to "nothing on track". The out-of-scope table gains the
live lap board, TTS and on-track feedback of any kind.

## Consequences

**Killed.** Lean angle to ±1.5°, which was the most technically interesting target in the
spec and is unreachable from a pocket by any filter — the information is not in the data.
With it go bike roll rate, trail braking, wheelie detection and anything else needing
motorcycle attitude. The lap board, the TTS path, and the whole live-UI surface go too.

**Gained, and it is not a consolation prize.** Without a real-time constraint, the
session can be processed backwards as well as forwards. A forward-only filter is the best
any live app can do; a smoother that has seen the whole session beats it at every point.
That is a real accuracy advantage over RaceChrono, and it is available precisely because
we gave up being live.

**Unchanged.** Everything GNSS-derived: lap and sector times, speed trace, apex and top
speeds, consistency, time lost per corner. GNSS does not care how the phone is carried,
and that set is most of the product's value for a rider on their 1st to 30th trackday.

**Simpler.** No foreground UI work, no TTS, no screen-wake path, no glanceability
argument, no mount hardware. The app is a logger plus a debrief.

The full metric breakdown is in [13-metrics-feasibility.md](../13-metrics-feasibility.md).
