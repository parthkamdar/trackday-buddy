# Friend hand-out: export, first-run setup, a screen a stranger can use

Branch `claude/friend-handout` (worktree `.claude/worktrees/friend-handout`), from `5a9c1c6`.
Not merged, not pushed.

**Gate:** `:core:test :format:test :replay:test :app:testDebugUnitTest checkNoAndroidAll`
plus `:app:lintDebug :app:assembleDebug`, green, **all four modules in the run**, counted
from the JUnit XML: core 402, format 88, replay 94, app 83 (was 56): 0 failed, 0 skipped.
`local.properties` was written in this worktree, so `:app` is genuinely in the build.

## Not done: the share is not verified on hardware

**This is the one thing the brief said must not be skipped, and it is not finished.**
The Pixel 10 dropped off adb partway through (no device, nothing on USB). I asked
the Master session to have the rider reconnect it. What was seen on the Pixel before it
went, on an earlier build of this branch installed fresh as a separate package:

- the first-run screen renders, after I fixed a title bar that hid the banner (targetSdk 36
  forces edge-to-edge on API 35+, so the window title sat over the content);
- the location dialog appears from "Allow location", and "Don't allow" returns to the step
  with its button still live;
- precise location was then granted. Nothing after that was observed.

**Still to do on the phone, in order:** notifications → phone check → rider label →
battery dialog → record ~1 min → STOP → SEND → Files by Google, "Save to Downloads". Then
compare `adb shell ls -l /sdcard/Download/tdb_*` against the on-phone session size.
Expected name: `tdb_<stamp>_Google-Pixel-10_<id>_<build>.tdblog`. Also try "Send all"
(zip) and Delete.

How I was testing without touching the rider's own install: a local, **uncommitted**
copy of `app/build.gradle.kts` with an `applicationIdSuffix ".share"` build type, saved
at `/tmp/claude-1000/-home-parth-Projects-trackday-buddy/76d76867-9be7-409a-9ec2-cbf2cb4e6c59/scratchpad/build.gradle.kts.with-share`.
A package `com.trackdaybuddy.app.share` built from it is **still installed on the Pixel**.
It holds no rider data and should be uninstalled once the check is done.

## The APK to hand out

The ordinary debug build, as the rider decided (section 4 of the brief dropped; the
`share` build type was removed and `app/build.gradle.kts` is byte-identical to `5a9c1c6`):

```bash
./gradlew :app:assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`. **Build it from a checkout that has
`.mapbox-token` (the main one) or with `MAPBOX_TOKEN` set.** A fresh worktree has neither,
and the APK then silently has no backdrop. The token handling is unchanged: it is not
logged, not in a filename and not in any printed URL by anything in this diff.

## What changed

| | |
|---|---|
| **Export** | Every recording has SEND, and "Send all N as one file" appears for two or more. System share sheet, `ACTION_SEND`, no destination named. A single session goes as itself; several go as one `.zip` (one attachment that arrives or doesn't; ~37 % smaller on the one fixture I measured with gzip). |
| `ShareProvider.kt` | Not androidx `FileProvider`. The app has no androidx, and adding it means editing `gradle/libs.versions.toml`, which is outside my allowlist. It is a ~100-line ContentProvider: not exported, `grantUriPermissions`, read-only, serves exactly one flat cache folder of copies made for sending, one path segment, only names `ShareName` can produce. Authority `${applicationId}.files`, so debug and probe co-install. No `file_paths` XML exists because that is a FileProvider format; the scoping is in `resolve()`. **Unverified on a device.** |
| `ui/ShareName.kt` | `tdb_<stamp>_<Maker-Model>_<phoneId>_<build>.tdblog`. The KDoc says why each field is there. `phoneId` is a random 4-character id per install (`InstallId`), shown in the header. Every friend gets the same APK, so the build stamp cannot tell them apart, and two may own the same model. The log's contents are untouched. |
| **Delete** | Per recording, always confirmed, names the recording and its size, says it cannot be undone and suggests sending first. No delete-all. Disabled while recording. `SessionCache.forget`. |
| **Profile quality** (`ui/ProfileQuality.kt`) | Two rules only, pinned over all five committed profiles: no fix → `NO_FIX`; a fix but `satellitesSeen == 0` or no measurement rate → `NO_MEASUREMENTS`. The 2026-11-08 Note 10 profiles fail; both Pixel profiles and the 2026-10-28 Note 10 profile pass. Pre-flight reports a distrusted profile as a WARN in words, not "present". |
| **Rider label** | Setup step 5 is optional: "a name, and the bike if you like". It is stored in `SetupMemory` and passed as `EXTRA_VEHICLE_ID` on every capture. `riderNote` has no extra in CaptureService, so `vehicleId` carries "rider, bike". It also goes in the share subject line. It is not in the filename. |
| **Setup** (`ui/Readiness.kt`, tested) | Precise location → Location on → notifications (API 33+, optional) → phone check → rider (optional) → battery (optional, "Not now"). Exactly one live primary button. A refusal says what will not work. A second location refusal sends you to Settings rather than looping. |
| **Automatic pre-flight** | Runs off the main thread on every resume, after permission results, after a phone check and after a stop. It never blocks the first frame. START is disabled until it lands, and the words "Checking the phone…" appear only if it takes over 200 ms. Outcomes: START, or the phone check as the primary action with START still offered secondary, or "Before you start: <the one problem>" with **START ANYWAY**. The old tap-twice-within-10-s override is gone. The phone check is **never started automatically**, and neither is recording. |
| `PhoneCheck.kt` | Owns the probe run, so rotation or leaving the app doesn't orphan it. Keeps the screen on while it runs. Writes exactly what the probe returns. `CapabilityProbe` gained a reporting-only `onPhase` callback; what it measures and writes is unchanged. |
| **Main screen** | One banner (SET UP / CHECK AGAIN / CHECKING / READY / ● RECORDING with clock / ✓ SAVED / ✗ FAILED): colour, symbol and words differ for each. The big START / ■ STOP button is always one of START, STOP, START ANYWAY, or disabled with the reason printed under it. Monospace on black kept; text ≥ 14 sp in `sp`; secondary text #B0B0B0 (~10:1); buttons ≥ 52 dp with spacing. All screen text is in `strings.xml`. The technical log and `MountChoice`'s labels stay in Kotlin. |
| **MAP on each recording** | Launches the existing `MapActivity`, plus one line saying the picture is downloaded over the internet the first time. Debrief stays under Rider tools, because a city ride in a track debrief reads as nonsense to a stranger. |
| Manifest | Provider; `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`; `configChanges` on MainActivity so a rotation mid-check keeps the screen. |

## Where I departed from what was asked, and why

- **I rebuilt the screen rather than improving the tabs in place.** Master's message said
  "nothing licenses a rewrite"; it arrived after the rewrite was done. The steps (probe,
  preflight, mount, record) and all the rider's tools are kept, with their behaviour.
  Three tabs became one scroll with sections named Record, Recordings and Rider tools,
  because a stranger should not have to find a tab to learn what state the phone is in.
- **Location is not overridable by START ANYWAY**, although Master's outcome 3 listed
  "location refused, GPS off". Capture's foreground service has type `location` and
  cannot start without the permission. With GPS off, a recording holds no positions. Both
  stay as setup steps with a button that fixes them. Storage, battery and heat are
  overridable.
- **A distrusted profile still allows recording**, as a secondary START ANYWAY. The Note
  10 has produced zero measurements outdoors, so a phone that never passes must not be
  locked out.

## Needs the rider's decision

- **Whether the rider label belongs in the filename too.** It is in the manifest and the
  subject line only. Putting a name in a filename that sits in someone's downloads felt
  like the rider's call, not mine.
- **Side-loading on a stranger's phone is untested.** That covers the "Install unknown apps"
  prompt from WhatsApp or Files, and whatever Play Protect says about a debug-signed APK. I
  had no clean phone to try it on.

## For other sessions' files (not touched)

**`CaptureService.kt`**
1. **The screen can claim a recording that is not happening.** When `buildManifest`
   returns null, `running` is set false before `stopSelf()`, so `onDestroy → stopCapture()`
   returns early. `captureStartElapsedNanos` stays set and the wake lock is held until
   timeout. This app avoids the first trigger by decoding the profile before starting. It
   cannot avoid the second: a `START_STICKY` restart with a null intent after an OEM kill
   takes the same path, so mid-ride the screen says RECORDING over nothing.
2. **Gap 4, the 90-minute wake lock: not established.** `acquire(MAX_SESSION_MS)` is the
   only use of `MAX_SESSION_MS`, so nothing stops the session at 90 minutes; the lock just
   releases. What follows with the screen off is my **inference, not a measurement**. The
   CPU may suspend between events; non-wake-up sensors batch into the FIFO and drop when it
   overflows; location callbacks probably keep arriving, because the framework wakes to
   deliver them. That would mean a log that keeps growing but with IMU gaps after minute 90.
   Testing it cheaply means setting `MAX_SESSION_MS` to ~2 minutes on a debug build, then
   recording 10 minutes in a pocket with the screen off and checking IMU continuity. That
   is a change to that file.
3. **The notification** still reads "trackday-buddy / Recording". Elapsed time and file
   size there would reassure someone who cannot see the screen. It needs a change in that
   file.

**`MapActivity.kt`.** MAP is now a button a stranger will press after a city ride. I did not
check what it shows when the nearest track is in another city.

**`docs/` and Notion** are untouched, as briefed.
