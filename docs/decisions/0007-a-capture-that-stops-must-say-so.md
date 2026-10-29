# 0007 — A capture that stops recording must say so, and must always be stoppable

Date: 2026-10-29 · Status: accepted

## Context

On 2026-10-29 a drive to the office recorded nothing. The service ran for sixty-eight
minutes with a wake lock held and a notification reading "Recording", over a log file
that was thirty-two bytes long the whole time.

Three independent faults had to line up, and all three did:

1. **The writer's frame limit was smaller than the reader's.** `LogWriter` capped its
   scratch buffer at 8 KiB; `LogReader` accepts 1 MiB. The Note 10's device profile
   serialises to a manifest of 8191 bytes — one byte inside the cap. The only
   variable-length field in a manifest is the mount note, which a rider types freehand
   on the day. That day it was 26 characters longer than the session before, the
   manifest did not fit, and `writeManifest` threw on the session's very first record.

2. **A dead writer thread was a logged line and nothing else.** The exception was
   caught, written to logcat, and the thread returned. Sensors kept firing into a queue
   nobody drained, the service stayed in the foreground, the notification kept saying
   "Recording". By the time anyone read logcat the buffer had rolled.

3. **There was no way to stop it.** The service is not exported, so nothing outside the
   app could reach it. The notification carried no action. The in-app button *was* a
   toggle, but the shared step renderer disables any step whose state is `Running`, so
   the Stop button was drawn greyed out and labelled "⟳ Capturing…". Force-stopping
   from Settings was the only exit.

Each one alone is a bug. Together they are a design that can lie about whether it is
working, for as long as the battery lasts.

## Decision

**The writer accepts every frame the reader accepts.** One limit, `LogFormat.MAX_FRAME_BYTES`,
enforced on both sides. The scratch buffer starts at 8 KiB — enough that no repeating
record ever grows it — and grows on demand for the ones that do not repeat. A writer
that refuses what the reader would accept is not a conservative limit; it is a second,
undocumented definition of the format, and the way it announces itself is a thread
dying on a record that was always legal.

**A capture that cannot write is over.** If the writer thread stops for any reason other
than being asked to, the service ends the capture, releases the wake lock, and raises a
separate dismissible notification naming the failure. The reason is also held in
`CaptureService.lastWriterFailure` so the screen reports it whenever it next exists —
the activity may well be gone at the moment the writer dies.

**There is always a reachable stop control.** The notification carries a Stop action,
because it is the only part of the app that survives the activity being swiped away. In
the app, capture renders its `Running` state as an enabled "■ Stop capture" button:
capture is the one step whose running state means *now you may press it*, not *wait*.

**Accuracy claims are tested at real sizes.** The synthetic manifest already under test
was about 1 KB and could never have caught this. The Note 10's real profile is now a
committed fixture, and `RealProfileManifestTest` writes and reads a manifest built from
it, including the exact mount note that lost the session.

## Consequences

- The format's frame limit is now stated once. The 8 KiB figure was never written down
  anywhere as a limit, which is why nothing noticed it was one.
- Session loss becomes loud. The failure mode that costs a trackday is not a crash —
  a crash is obvious — it is an app that looks like it is working.
- A rider can end a capture from the lock screen without unlocking, which matters more
  than it sounds for someone in gloves.
- Fixtures now carry real device output, so size regressions are caught by the same
  gate as everything else. This follows the standing rule that accuracy claims are CI
  tests over committed fixtures, not prose.

## What this does not fix

The writer loop spins on `while (running.get() || queue.size() > 0)` with no blocking
wait, so it burns CPU whenever the queue is briefly empty. Not the cause of this
failure, and untouched here, but it is a battery cost over a four-hour trackday and
should be a bounded blocking take.
