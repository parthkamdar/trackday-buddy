# 0001 — Three tabs for the testing screen

Branch: `packet/0001-testing-ui-tabs`

> Read `AGENTS.md` first. Its hard rules outrank anything in this brief.

## Goal

`MainActivity` is seven buttons in a column over one shared text area. It is the only
way to operate the app, it is used in a paddock, and it gives no answer to the two
questions a tester has: *is it working*, and *did it work*. Pressing a button looks the
same as not pressing it.

Replace it with three tabs — **Actions**, **Logs**, **Sessions** — where Actions is a
short numbered sequence of steps rather than a pile of buttons, every button reports
what it is doing, a running capture shows a timer, and every recorded session is
listed and openable instead of only the most recent one.

This is a **testing** screen and stays one. The rider-facing UI is phase 9. Crude is
correct here; confusing is not.

## Base — note for this packet only

**0001 is the last packet whose contract sits on `main`.** From 0002 the contract is
the packet branch's own first commit and `main` never goes red; see
`.handoff/README.md`. This one is left as it is because the executor was already
working when the rule changed, and moving a branch out from under a running agent costs
more than a few days of red `main`.

So this packet's guard still diffs against `main`, with no `BASE` file:

```
./scripts/guard-packet.sh
```

## Acceptance

```
./gradlew :core:test --tests "*SessionCatalogTest*" :app:testDebugUnitTest
```

Run this **first** and confirm it fails: 8 failures in `SessionCatalogTest` and 3 in
`StepStateTest`, all from `TODO("packet 0001")`. If it already passes, stop and say so.

Then, before you finish:

```
./gradlew check :app:assembleDebug :app:lintDebug
./scripts/guard-packet.sh
```

Lint has `abortOnError` and it is not advisory — it has already caught a crash that
appears only on the Galaxy Note 10, which is the device this is tested on.

## How this is accepted

- the acceptance command is green
- `guard-packet.sh` is clean
- the diff stays inside the allowlist
- **`REVIEW.md` is walked through on the Note 10 by Parth.** Thirty rows, about fifteen
  minutes. No test in this packet can tell you the screen is legible in sunlight or
  that the timer survives a rotation, and those are the two things most likely to be
  wrong.

## You may create or modify

- `core/src/main/kotlin/com/trackdaybuddy/core/session/SessionCatalog.kt`
- `app/src/main/kotlin/com/trackdaybuddy/app/MainActivity.kt`
- `app/src/main/kotlin/com/trackdaybuddy/app/ui/` — new files welcome here; this is
  where the screen's own types live
- `app/src/main/kotlin/com/trackdaybuddy/app/CaptureService.kt` — **only** to expose
  when the current capture started, so the timer survives the activity being recreated.
  Nothing else in that file.

Nothing else. Anything outside this list fails the packet, however good the change.

## Do not touch

- any test file — `AGENTS.md` rule 1
- `app/build.gradle.kts`. **No new dependencies.** `:app` depends on `:core` and
  nothing else, deliberately: there is no androidx or Compose surface yet and phase 9
  brings it. Tabs here are three container views and a row of three buttons that swap
  which one is visible. That is enough.
- `CapabilityProbe.kt`, `PreflightCheck.kt`, `RecordQueue.kt` — their behaviour is not
  changing, only how it is presented.

## What the three tabs hold

### Actions

Three numbered steps, vertically, each with a heading, one line of plain subtext saying
what to do, and its button. Sequential — this is the order a tester uses them in, and
the numbering is the point.

**Step 1 — Check this phone.** *Once per phone, outdoors with a clear view of the sky.
Takes up to two and a half minutes. Nothing else works until this has run.*
→ the existing `runProbe()`.

**Step 2 — Before you ride.** *Checks permissions, GPS, storage, battery and heat.
Warns about problems; never stops you.* → the existing `preflight()`.

**Step 3 — Record.** The mount field belongs here, immediately above the button, because
it must be filled before starting — a session that does not say how the phone was
carried cannot be compared with any other, which is why the field is required.
→ `startCapture()` / `stopCapture()`.

End with a line pointing at where the results are: the Sessions tab. Not a button.

Keep the existing behaviour around these intact: the pre-flight warning that must be
acknowledged before capture arms, the `PREFLIGHT_OVERRIDE_MS` window, and the
nearest-track distance warning.

### Logs

The terminal-style text area exactly as it is now — monospace, white on black,
scrollable, full height. Every message the screen already writes keeps going here, so
nothing that is currently diagnosable stops being diagnosable. This tab is the reason
the Actions tab can afford to say very little.

### Sessions

Every recorded session, newest first, each row reading `29 Oct | 21:55 - 22:01`, with
its duration and size. `SessionCatalog` produces exactly this; the tests define it.

Tapping a row opens that session: the summary (`SessionSummarizer`, what
`checkLastSession()` prints today) and its lap times against the nearest bundled track
(what `lapsForLastSession()` prints today). **Both of those buttons disappear from
Actions** — they only ever worked on the most recent session, and a list makes that a
special case of something better.

Rows for zero-byte sessions must be visibly marked as empty rather than hidden. Six
such files exist on the test phone and they are evidence of a crash that survived eight
attempts partly because nothing on the phone showed them.

A session can be tens of megabytes and lap detection is not instant, so opening one runs
off the main thread and the row shows it is working.

## Button states

Every button is a `StepState` (already written, in `app/ui/StepState.kt`):

| state | what the tester sees |
|---|---|
| `Idle` | enabled, says what it will do |
| `Running` | disabled, visibly working, showing `note` if the step set one |
| `Done` | clearly succeeded, with the message |
| `Failed` | clearly failed, with the message, pressable again to retry |

`Done` and `Failed` must not be able to render the same way by accident — this is read
at arm's length in sunlight. Colour alone is not enough; shape or text has to differ
too.

A result stays on screen until that step is run again. It does not time out.

## The capture timer

Under the Step 3 button while a capture is running, as `HH:MM:SS`. `elapsedLabel()` is
written and its tests define the format.

Drive it from **when the service started**, not from a counter the activity keeps.
Android destroys and recreates an activity freely — rotating the phone, or Android
reclaiming memory while the phone is in a pocket — and a timer that restarts at zero
while the capture is still running is worse than no timer. This is the one reason
`CaptureService` is in the allowlist.

`SystemClock.elapsedRealtimeNanos()` is this project's only clock. Do not use
`System.currentTimeMillis()` for elapsed time.

## Notes

- `SessionCatalog` is deliberately cheap: filename for the start, last-modified for the
  end, nothing parsed. One of the sessions on the test phone is 34 MB and the list
  screen must not open it. The KDoc says why the end time is an assumption and what it
  may and may not be used for; keep that true.
- Match the surrounding code. It is plain framework views built in Kotlin with no XML
  layouts, and comments explain *why* rather than *what*. The existing `button()` helper
  in `MainActivity` is the idiom to extend, not replace.
- The screen currently does real work on the main thread in places. Where you touch it,
  move it off; where you do not, leave it and note it in `RESULT.md`.
- `minSdk` is 29 and the primary device is **API 31**. Lint checks this and it is the
  single most likely way this packet breaks on the actual phone — an API 33 method
  guarded at 31 is exactly the bug that shipped before.

## Out of scope

- Any rider-facing design. This is a testing screen; phase 9 is the real UI.
- androidx, Compose, Material, `TabLayout`, `ViewPager`, fragments, XML layouts.
- Deleting or renaming sessions from the list — packet 0002 if it is wanted.
- Exporting or sharing a session from the phone.
- Charts, maps or trajectories on the device. `tdb map` is the desktop harness's job and
  the map view is a phase 9 question.
- Changing what any existing check or report *says*. This packet changes where things
  appear and how state is shown, not the content.
