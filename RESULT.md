# Friend hand-out: export, first-run setup, a screen a stranger can use

Branch `claude/friend-handout` (worktree `.claude/worktrees/friend-handout`), from `5a9c1c6`.
Not merged, not pushed.

**Gate:** `:core:test :format:test :replay:test :app:testDebugUnitTest checkNoAndroidAll`
plus `:app:lintDebug :app:assembleDebug :app:assembleProbe`. Green, **all four modules in the
run**, counted from the JUnit XML: core 402, format 88, replay 94, app 95 (was 56). 0 failed,
0 skipped. `local.properties` exists in this worktree, so `:app` is really in the build.

## The share path is UNTESTED on a phone

**Sending a file has compiled, and its parts that need no phone are unit-tested, but it has
never run on a device.** No share sheet has opened from this code. No receiving app has
read a file through `ShareProvider`. No file has been seen to arrive. The Pixel was
physically unplugged partway through (`lsusb` showed no device). Until the check below
passes, tell the rider that export is **unverified**.

What was seen on the Pixel before it went: an earlier build of this branch, installed fresh
as a second package. The first-run screen rendered, after I fixed a title bar that hid the
banner. "Allow location" opened the system dialog. "Don't allow" brought the step back with
its button still live. Precise location was then granted. Nothing after that was observed.

### What needs the phone, and what does not

| Check | Needs the phone? | Where it stands |
|---|---|---|
| Share sheet opens; the target gets the file through the provider's read grant; name, size and bytes arrive intact | **Yes** | **Untested** — check A |
| Permission dialogs on API 37: precise / approximate / refuse / refuse twice → Settings; notifications | **Yes** | Location dialog and one refusal seen; the rest **untested** — check B |
| Phone check runs, writes the profile, the banner turns to READY | **Yes**, and outdoors for a pass | **Untested** — check B |
| Battery dialog, and "Not now" | **Yes** | **Untested** — check B |
| Record → STOP → appears in the list, with notification | **Yes** | **Untested on this branch** — check A |
| Delete dialog appears, names the recording, deletes only on "Delete" | **Yes.** It is an `AlertDialog`, and this project has no Robolectric. Your guess that it unit-tests was wrong; the logic behind it is two lines | **Untested** — check C |
| Profile quality (no fix / no measurements / good) | No | Pinned over all 5 committed profiles — `ProfileQualityTest` |
| Pre-flight resolution: START, START ANYWAY with the one problem, blocked with the step, waiting without flicker, STOP always live | No | Pinned — `RecordActionTest` (10 tests). The screen only paints `RecordAction.resolve` |
| Setup order, optional steps never blocking | No | Pinned — `ReadinessTest` |
| Shared filename, including read from a real 19 MB Note 10 log's manifest | No | Pinned — `ShareNameTest`, `SessionShareTest` |
| A zip of several holds exactly the bytes and names that went in, with no half-file left | No | Pinned — `SessionShareTest` |
| Provider refuses names it did not make (`..`, `/`, `.part`, the on-phone name) | Name rule: no. The provider itself: yes | `ShareName.isShareable` pinned; `ShareProvider.resolve` **untested** |

### Running checks A–C

These assume **exactly one phone on USB**. If two are connected, every `adb` line needs
`-s <serial>`. Send me the serial and I will rewrite them; I will not guess it.

The verify build installs as a **second app**, `com.trackdaybuddy.app.verify`, beside the
rider's own. It starts with no permissions and no device profile, as a friend's phone would.
The rider's app and sessions are not touched.

Build it:

```bash
cd /home/parth/Projects/trackday-buddy/.claude/worktrees/friend-handout && JAVA_HOME="$HOME/.local/opt/jdk-17.0.21+9" ./gradlew :app:assembleDebug -PappIdSuffix=.verify
```

Remove my earlier test copy. "Failure" here only means it is already gone:

```bash
adb uninstall com.trackdaybuddy.app.share
```

Install and open:

```bash
adb install -r /home/parth/Projects/trackday-buddy/.claude/worktrees/friend-handout/app/build/outputs/apk/debug/app-debug.apk
```

```bash
adb shell am start -n com.trackdaybuddy.app.verify/com.trackdaybuddy.app.MainActivity
```

**Check B: first run (on the phone, in this order).**

1. Banner: amber **SET UP THIS PHONE**. Step 1 has the only live button, **Allow location**.
   Tap it, choose **Precise**, then **While using the app**.
   *Pass:* step 1 turns green, "✓ 1. Precise location allowed".
2. **Allow notifications** → Allow. *Pass:* "✓ 3. Notifications allowed".
3. **Check this phone**, ideally outdoors. The screen stays on, the banner turns blue
   **CHECKING THIS PHONE** with a seconds count, and it finishes within 2½ minutes.
   - *Pass outdoors:* "✓ 4. This phone is checked and ready".
   - *Pass indoors:* amber **CHECK THIS PHONE AGAIN** with "Run the check again outside…",
     and the button reads **START ANYWAY**. That is the honest result indoors, not a fault.
4. Step 5: type a name, tap **Save**. *Pass:* "✓ 5. Recordings are labelled: <name>".
5. Step 6: **Allow** → the system dialog → Allow. *Pass:* "✓ 6. Allowed to run with the
   screen off". Tapping **Not now** instead must leave START usable.

**Check A: record and send one file.**

1. Under **Record**, pick **Trouser pocket**. The big button is green **START**, or
   **START ANYWAY** after an indoor check. Tap it.
   *Pass:* a red **● RECORDING** banner with a running clock, a "Recording" notification,
   and the button reads **■ STOP**.
2. Wait about a minute, then tap **■ STOP**.
   *Pass:* green **✓ SAVED**, and one row under **Recordings** with a duration of about
   1 min and a size. I have no measured Pixel rate, so I give no size to expect. The check
   below compares hashes, not sizes.
3. On that row tap **SEND**. The share sheet opens. Pick **Files by Google** (in the share
   row it may read "Files"), choose the **Download** folder and save. I have not seen this
   app's save screen on this phone, so its exact wording is unverified.
4. *Pass:* the file is in Download, named
   `tdb_<yyyyMMdd-HHmmss>_Google-Pixel-10_<Phone ID>_<build>.tdblog`. `<Phone ID>` is the
   four characters at the top of the app's screen. `<build>` is the commit the APK was
   built from. List it:

```bash
adb shell 'ls -l /sdcard/Download/tdb_*'
```

   Then compare it with the recording on the phone. **Pass: two lines with the same hash.**

```bash
adb shell 'md5sum /sdcard/Android/data/com.trackdaybuddy.app.verify/files/sessions/*.tdblog /sdcard/Download/tdb_*.tdblog'
```

   I have not confirmed that the adb shell can read `Android/data` on API 37. If that line
   says "Permission denied", the size from `ls -l` above against the size in the app's row
   is the weaker check.

5. Optional, for how the name looks in a messaging app: **SEND** → **Gmail**. The draft's
   attachment should show the same `tdb_…` name and a size. **Discard the draft**; do not
   send it.

**Several as one file.** Record a second short session (steps 1–2 again). Then **Send all 2
as one file** → Files → Download. *Pass:* `tdb_<newest stamp>_Google-Pixel-10_<Phone ID>_2-sessions.zip`
holds two `tdb_….tdblog` entries:

```bash
adb exec-out 'cat /sdcard/Download/tdb_*_2-sessions.zip' > /tmp/tdb-verify.zip && unzip -l /tmp/tdb-verify.zip
```

**Check C: delete.** On one row tap **Delete**. *Pass:* a dialog "Delete this recording?"
naming its date, time and size and saying it cannot be undone. **Keep it** leaves the row;
**Delete** removes it. While recording, all three row buttons are disabled.

**Afterwards:** remove the verify copy. It is not the build to hand out.

```bash
adb uninstall com.trackdaybuddy.app.verify
```

## The APK to hand out

The ordinary debug build, per the rider's decision on the token. There is no share build
type; `app/build.gradle.kts` differs from `5a9c1c6` only by the opt-in `appIdSuffix` hook
above, which is inert without the flag. **Build it from the main checkout after merging.**
It has `.mapbox-token`; a worktree has none, and its APK silently has no backdrop:

```bash
cd /home/parth/Projects/trackday-buddy && JAVA_HOME="$HOME/.local/opt/jdk-17.0.21+9" ./gradlew :app:assembleDebug
```

Output: `/home/parth/Projects/trackday-buddy/app/build/outputs/apk/debug/app-debug.apk`.
Token handling is unchanged: nothing in this diff logs it, names a file after it or prints
a URL containing it.

## What changed

| | |
|---|---|
| **Export** | SEND on every recording. "Send all N as one file" appears for two or more. System share sheet, `ACTION_SEND`, no destination named. One session goes as itself; several go as one `.zip`. Copies are written to `.part` and renamed when complete. |
| `ShareProvider.kt` | Not androidx `FileProvider`. The app has no androidx, and adding it means editing `gradle/libs.versions.toml`, outside my allowlist. It is a ~100-line provider: not exported, `grantUriPermissions`, read-only, serving one flat cache folder of copies made for sending, one path segment, only names `ShareName` makes. Authority `${applicationId}.files`. There is no `file_paths` XML because that is FileProvider's format; the scoping is in `resolve()`. |
| `ui/ShareName.kt` | `tdb_<stamp>_<Maker-Model>_<phoneId>_<build>.tdblog`. The KDoc says why each field is there. `phoneId` is a random 4-character id per install, shown at the top of the screen. Every friend gets the same APK and may own the same model, so nothing else tells them apart. The log's contents are unchanged. |
| **Delete** | Per recording, always confirmed, names the recording and its size. No delete-all. Disabled while recording. |
| **Profile quality** (`ui/ProfileQuality.kt`) | Two unambiguous rules only: no fix; or a fix with `satellitesSeen == 0` or no measurement rate. The two 2026-11-08 Note 10 profiles fail; both Pixel profiles and the 2026-10-28 Note 10 profile pass. Pre-flight says this in words instead of "present". |
| **Rider label** | Setup step 5, optional. Passed as `EXTRA_VEHICLE_ID` on every capture; `riderNote` has no extra. Also in the share subject; not in the filename. |
| **Setup** (`ui/Readiness.kt`) | Precise location → Location on → notifications → phone check → rider → battery. One live primary button at a time. A refusal says what will not work. A second location refusal goes to Settings instead of looping. |
| **Automatic pre-flight** | Runs off the main thread on every resume, after permission results, after a phone check, after a stop and after a delete. The first frame is never blocked. "Checking the phone…" appears only after 200 ms. The phone check and recording **never start by themselves**. |
| `PhoneCheck.kt` | Owns the probe run so a rotation or a trip away does not orphan it, and keeps the screen on while it runs. `CapabilityProbe` gained a reporting-only `onPhase` callback; what it measures and writes is unchanged. |
| **Screen** | One banner: SET UP / CHECK AGAIN / CHECKING / READY / ● RECORDING + clock / ✓ SAVED / ✗ FAILED. Colour, symbol and words differ for each. Monospace on black, text ≥ 14 sp, secondary text ~10:1, buttons ≥ 52 dp, one filled primary button. Screen text is in `strings.xml`; the technical log and `MountChoice`'s labels stay in Kotlin. |
| **MAP** | On each recording, opening the existing `MapActivity`, with one line saying the picture is downloaded the first time. Debrief stays under Rider tools. |
| `app/build.gradle.kts` | Only the inert `-PappIdSuffix` hook. |

No screen shows a fix rate or a distance. The probe summary in the technical log prints the
probe's own fix rate, from its single `GPS_PROVIDER` listener, not the merged stream.

## Where I departed from what was asked, and why

- **The screen was rebuilt, not improved in place.** "Nothing licenses a rewrite" arrived
  after it was done. Every step and every rider tool is kept. Three tabs became one scroll
  (Record, Recordings, Rider tools), because a stranger should not need to find a tab to
  learn what state the phone is in.
- **Location is not overridable** by START ANYWAY. Capture's foreground service is type
  `location` and cannot start without the permission, and a recording with Location off
  has no positions. Storage, battery and heat are overridable.
- **A distrusted profile still allows recording**, as START ANYWAY. The Note 10 has given
  zero measurements outdoors, and a phone that never passes must not lock a friend out.

## Needs the rider's decision

- Whether the rider label should also go in the filename. I kept a name out of files that
  sit in other people's download folders.
- Side-loading on a stranger's phone ("Install unknown apps", Play Protect on a
  debug-signed APK) is **untested**. I had no clean phone.

## For other sessions' files (not touched)

**`CaptureService.kt`**
1. **The screen can say RECORDING over nothing.** When `buildManifest` returns null,
   `running` is set false before `stopSelf()`, so `onDestroy → stopCapture()` returns early.
   `captureStartElapsedNanos` stays set and the wake lock is held until its timeout. This
   app avoids that trigger by decoding the profile first. It cannot avoid a `START_STICKY`
   restart with a null intent after an OEM kill, which takes the same path mid-ride.
2. **Gap 4, the 90-minute wake lock: not established.** `MAX_SESSION_MS` is used only in
   `acquire`, so nothing stops the session; the lock just releases. My **inference, not a
   measurement**: with the screen off the CPU may suspend between events, so non-wake-up
   sensors would overflow their FIFO while location probably keeps arriving. That would
   mean a growing log with IMU gaps after minute 90. Cheap test: set `MAX_SESSION_MS` to
   about 2 minutes on a debug build, record 10 minutes in a pocket, check IMU continuity.
3. **Notification** still reads "Recording". Elapsed time and size there would reassure
   someone who cannot see the screen.

**`MapActivity.kt`:** MAP is now something a stranger presses after a city ride. I did not
check what it shows when the nearest track is in another city.

**`docs/` and Notion:** untouched, as briefed.
