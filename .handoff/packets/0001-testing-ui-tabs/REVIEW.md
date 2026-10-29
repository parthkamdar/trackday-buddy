# Review — 0001-testing-ui-tabs

For you, on the Note 10. The acceptance command proves the session list, the state
model and the timer format are right. It cannot tell you the screen is usable, and that
is the whole point of this packet.

I do not tick these. I cannot see the screen, and a verdict on something I have not
observed is a guess wearing the clothes of a verification.

Roughly fifteen minutes, most of it waiting for a two-minute capture.

## Before you start

```bash
./gradlew :app:assembleDebug :app:lintDebug && adb install -r app/build/outputs/apk/debug/app-debug.apk && adb shell dumpsys package com.trackdaybuddy.app | grep versionName
```

You need to be **outdoors with a clear view of the sky** for most of this. The probe
needs real satellites and so does the capture.

You already have eight old sessions on the phone, six of them zero bytes. Do not delete
them — rows 14 and 15 need them.

## Checklist

| # | Do this | It should |
|---|---|---|
| 1 | Open the app | Three tabs across the top: **Actions**, **Logs**, **Sessions**. Actions is showing. |
| 2 | Read Actions without touching anything | Three numbered steps, top to bottom, each with a heading, one line saying what it is for, and one button. Nothing else competing for attention. |
| 3 | Tap each tab in turn | The view changes. The tab you are on is obviously the one you are on. |
| 4 | Go to Logs | The black terminal view, monospace, filling the screen. |
| 5 | Back to Actions, tap **Step 1 — run the probe** | The button immediately shows it is working and cannot be tapped again. |
| 6 | Watch it for the full two minutes | It keeps showing it is working the whole time — never looks finished or dead. |
| 7 | When it finishes | The button shows it succeeded, with a short result next to it. |
| 8 | Go to Logs | The probe's full output is there, as before. |
| 9 | Back to Actions, tap **Step 2 — pre-flight** | Same pattern: working, then a clear pass or warning. |
| 10 | Look at Step 3 | The mount field is directly above the Start button, not somewhere else. |
| 11 | Leave the mount field empty and tap Start | It refuses and tells you why. It does not start. |
| 12 | Type `breast pocket` and tap Start | Capture starts, and a timer appears under the button. |
| 13 | Watch the timer for 30 seconds | It counts up in `HH:MM:SS` and the seconds move once a second. |
| 14 | Go to **Sessions** | Every session listed, newest first, each reading like `29 Oct \| 21:55 - 22:01`. |
| 15 | Look for the zero-byte ones | They are **visible** and visibly marked as empty, not hidden. |
| 16 | Tap the session from your Aruani-prep ride | It opens: the summary first, then lap times. Slow is fine; silent is not — it must show it is working. |
| 17 | Go back to Actions | The capture is still running and the timer has kept counting. |
| 18 | Tap Stop | Capture stops, the timer stops or disappears, the button says it finished. |
| 19 | Go to Sessions | The session you just recorded is at the top, with today's date and a two-ish minute span. |
| 20 | Tap it | Summary and lap times for that session. |

## Ways this could be wrong

These are the ones most likely to be broken. A checklist of things that obviously work
is a formality.

| # | Do this | It should |
|---|---|---|
| 21 | Start a capture, then **rotate the phone** | The timer keeps the real elapsed time. If it restarts at `00:00:00`, it is being counted by the screen instead of the service — the exact bug the brief warned about. |
| 22 | Start a capture, press **Home**, use another app for a minute, come back | Still recording, timer still correct. |
| 23 | Start a capture, lock the screen for two minutes, unlock | Same. This is what actually happens in a pocket. |
| 24 | Tap a step's button **twice quickly** | It runs once. A second tap while working does nothing. |
| 25 | Run pre-flight somewhere it will fail — indoors, or with GPS off | It shows a clear *failure*, visibly different from a success. Not just different-coloured text: tell me if colour is the only difference. |
| 26 | After that failure, tap it again | It retries. A failed step is not stuck. |
| 27 | Rotate the phone on the Sessions tab | The list is still there and still scrolled sensibly. |
| 28 | Tap a session, then immediately go back and tap another | No crash, no mixed-up results. |
| 29 | Leave a finished step alone for two minutes | Its result is still on screen. Results do not time out. |
| 30 | Look at the screen in **direct sunlight**, arm's length | You can tell at a glance which steps are done and whether any failed. This is the one that matters most and the one I cannot test at all. |

## Not in this packet

Deliberately absent — not faults:

- Any visual design. This is a testing screen; the rider-facing UI is phase 9.
- Deleting or renaming sessions from the list.
- Sharing or exporting a session from the phone.
- Maps, charts or trajectories on the device.
- The wording of any check or report — only where things appear and how state is shown
  changed in this packet.

## If something fails

Note the row number and what you actually saw. Rows 21, 25 and 30 are the ones I expect
to need a second pass; the rest should be right first time.
