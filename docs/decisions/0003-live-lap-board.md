# 0003 — A line-triggered lap board, because there is no helmet audio

Date: 2026-10-28 · Status: superseded by [0004](0004-no-live-ui-body-carried-phone.md)

## Context

The product was designed voice-first: spoken lap times and deltas through a helmet
intercom, screen dark, nothing competing for the rider's attention
([00-principles.md](../00-principles.md) derived rule 3).

The rider does not use an intercom and does not intend to. A phone speaker under a
helmet at track speed is inaudible. So the safest channel is simply not available.

Doing nothing live is defensible — the debrief is where the value is — but a rider who
gets no live lap time will run a second lap-timer app alongside this one, which defeats
the point.

## Decision

A **lap board**: the screen is black for the whole lap; on crossing the line it wakes
and shows one number — the lap just completed, largest type that fits, with a colour cue
for faster/slower than session best. It holds ~6 seconds and goes black again.

Nothing else. No delta bar, no sector times, no map, no trace, no touch targets. The
rider can turn it off entirely and run debrief-only.

Build order puts it at phase 7, after the debrief at phase 5.

## Consequences

**Accepted risk, stated plainly:** a number that changes once a lap still competes for
attention at the moment the rider is accelerating onto a straight. The mitigations are
that it changes once per lap, needs no interaction, and is positioned for peripheral
vision. This is weaker than audio would have been and we are not pretending otherwise.

**Easier:** no TTS tuning, no Bluetooth audio routing, no voice-phrasing work in v1.

**Kept open:** the TTS layer stays in the architecture because it costs nothing to keep.
If a headset ever appears, voice becomes primary and the board becomes the fallback —
no redesign.

## Alternatives considered

- **Voice anyway, through the phone speaker.** Inaudible at speed. Would have been a
  feature that does not work, which is worse than one that is absent.
- **Debrief only, no live feedback.** Safest, and genuinely tempting. Rejected because
  the rider then runs RaceChrono alongside, and we lose the single-source-of-truth that
  makes the progress view honest.
- **Full live delta graph.** Rejected by P5 on safety grounds, and it is exactly the
  thing this project criticises the paid apps for putting on a handlebar.
