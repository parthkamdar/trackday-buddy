# RESUME — phase 9, Compose + Material 3 UI

Branch `claude/m3-ui-0f2759`. Delete this file in the final commit.

## Done
- Foundation: Compose + M3 in `:app` (catalog-pinned), theme (`theme/`), tabular `Figures`,
  semantic caution colours outside the scheme, window theme + night colours, manifest.
- Old `MainActivity` is `LegacyMainActivity` (exported, no launcher; adb-only until last commit).
- Record/Home in Compose: `HomeController` (setup/permissions/phone check/preflight/start/stop/
  watchdog, ported from the old activity), pure `ui/HomeLayout` + `ui/SetupSteps` (+17 tests),
  `screens/RecordScreen`, `screens/SetupGuide`, `screens/AppShell` (Record/Sessions bar, hidden
  while recording). Sessions tab is a stub. Settings button does nothing yet.
- `MountChoiceTest` guard widened to every file that uses `MountChoice` in code.
- 124 app tests green, lint green, assembleDebug OK.

## Decisions held
- **Version:** material3 1.5.0 is stable but the whole 1.5 wave needs compileSdk 37/37.1; only
  platform 36 is installed. Staying on BOM 2026.06.01 = material3 1.4.0, Compose 1.11.4,
  lifecycle 2.10.0, navigation 2.9.8, activity 1.13.0. Explain + flip instructions in RESULT.md.
- Never persist the mount answer (guard test); no `rememberSaveable`/`SharedPreferences` in
  any file that touches `MountChoice`.
- Do not compute session summaries while recording (CPU/heat in a pocket).
- Dynamic colour default ON for API 31+, with a Settings toggle; caution amber stays fixed.

## Next three
1. Sessions list: `SessionSummary` + disk cache OUTSIDE the sessions dir (sidecars there show as
   "Not a recording"), pure `SessionListItem` (tested), share/save/delete from the old activity.
2. Debrief (findings, laps, map card, data last); `Withheld` state: extend `DebriefScreen.Line`
   with a `why`; lap detail; MapView via AndroidView; checklist; Settings (tools, log, dynamic
   colour toggle, maps download); app icon; strings; remove SetTextI18n suppression.
3. Delete Legacy* + old activities, gate, screenshots, RESULT.md.

## Open
- Screenshots need a device or emulator: no emulator image installed; Pixel 10 is on adb but I
  must not install without asking. Ask Parth (via parent session) once there is a real screen.
