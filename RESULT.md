# Friend hand-out build — PARTIAL, stopped at a usage limit

Branch `claude/friend-handout` (worktree `.claude/worktrees/friend-handout`), from `5a9c1c6`.
Not merged, not pushed. **Not finished: the share has NOT been verified on hardware.**

## Done (compiled, unit-tested, lint clean)
- **Export.** `ShareProvider.kt` — a small non-exported, read-only ContentProvider (not
  androidx `FileProvider`: the app has no androidx and the version catalog is outside my
  allowlist). Serves only `cacheDir/share/`, one path segment, names `ShareName` made.
  Authority `${applicationId}.files`. `SessionShare.kt` copies a session under its shared
  name; several sessions go as one `.zip` (one attachment, ~37% smaller on one fixture).
  System chooser, `ACTION_SEND`, read grant via ClipData.
- **Filename** (`ui/ShareName.kt`, KDoc says why):
  `tdb_<stamp>_<Maker-Model>_<phoneId>_<build>.tdblog`. `phoneId` is a random 4-char
  per-install id (`InstallId`), shown on the main screen header — the only field that tells
  two friends with the same phone and the same APK apart.
- **Onboarding** (`ui/Readiness.kt`, tested): location (precise only) → Location on →
  notifications (API 33+, optional) → phone check (probe) → battery exemption (optional,
  declinable). `PhoneCheck.kt` owns the probe run so rotation/locking does not orphan it;
  screen kept on while it runs. `CapabilityProbe` gained a reporting-only `onPhase` callback;
  what it measures and writes is unchanged. `SetupMemory.kt` holds setup flags (kept out of
  MainActivity so `MountChoiceTest`'s no-persistence guard stays strict).
- **Main screen** rewritten: one banner (SETUP / CHECKING / READY / ● RECORDING / SAVED /
  FAILED), big START/■ STOP, per-recording SEND, "Send all", rider tools collapsed.
  Strings in `strings.xml`. No live data.
- **`share` build type**: `./gradlew :app:assembleShare` → `app/build/outputs/apk/share/app-share.apk`,
  `applicationIdSuffix ".share"`, `-share` version suffix, `MAPBOX_TOKEN` blanked.

## Seen on the Pixel 10 (API 37)
Installed `app-share.apk` fresh beside the rider's builds. First-run screen renders
correctly (after fixing a title-bar overlap from forced edge-to-edge). Location dialog
appears; "Don't allow" returns to the step with the button live. Granted precise location
at the end; nothing after that was observed.

## NOT done — next session must
1. Walk the rest on the Pixel: notifications, phone check, battery dialog, record ~1 min,
   STOP, SEND via Files by Google, confirm name + byte count in Downloads.
2. Confirm the token is absent: build `assembleShare` and `assembleDebug` with
   `MAPBOX_TOKEN` set from the main checkout's `.mapbox-token`, grep the dex of each.
3. Run the full gate with all four modules (`local.properties` is in the worktree):
   only `:app:testDebugUnitTest` (green) and `:app:lintShare` (clean) were run.
4. Polish: done-step labels lose their numbers ("✓ Location is on").

## For another session's file (CaptureService.kt — not touched)
When `buildManifest` returns null, `running` is set false before `stopSelf()`, so
`onDestroy → stopCapture()` returns early: `captureStartElapsedNanos` stays set (the
screen would show RECORDING over nothing) and the wake lock is held until timeout. Same
path runs on a `START_STICKY` restart with a null intent after an OEM kill — mid-ride, the
app would claim to be recording when it is not. MainActivity avoids the first case by
decoding the profile before starting; it cannot avoid the second.
