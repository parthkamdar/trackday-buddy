# RESUME — phase 9, Compose + Material 3 UI

Branch `claude/m3-ui-0f2759`. Delete this file in the final commit.

## Done
- Foundation: Compose + M3 wired into `:app` (catalog-pinned), theme (`app/.../theme/`), tabular
  figures (`Figures`), semantic colours outside the scheme, window theme/night colours, manifest.
- Old `MainActivity` renamed `LegacyMainActivity` (kept launchable via adb until the last commit).
  New `MainActivity` is a one-screen proof for now.
- `MountChoiceTest` guard widened to every file that uses `MountChoice` in code (it read the one
  file `MainActivity.kt`, which no longer holds the mount state).

## Decisions held
- **Version:** material3 1.5.0 is stable but the whole 1.5 wave needs compileSdk 37/37.1; only
  platform 36 is installed. Staying on BOM 2026.06.01 = material3 1.4.0, Compose 1.11.4,
  lifecycle 2.10.0, navigation 2.9.8, activity 1.13.0. Explain + flip instructions in RESULT.md.
- Never persist the mount answer (guard test); no `rememberSaveable`/`SharedPreferences` in
  any file that touches `MountChoice`.
- Do not compute session summaries while recording (CPU/heat in a pocket).
- Dynamic colour default ON for API 31+, with a Settings toggle; caution amber stays fixed.

## Next three
1. Home/Record: HomeController + SetupGuide (pure, tested) + RecordScreen + nav shell with
   Record/Sessions bar. Port Setup steps, preflight, start/stop, watchdog from LegacyMainActivity.
2. Sessions list: SessionSummary + disk cache outside the sessions dir (sidecars there would
   show as "Not a recording"), SessionListItem (pure, tested), share/save/delete.
3. Debrief (findings → laps → map card → data), Withheld figure state in ui/ (extend
   `DebriefScreen.Line` with a `why`).

## Open
- Screenshots need a device or emulator: no emulator image installed; Pixel 10 is on adb but I
  must not install without asking. Ask Parth (via parent session) once there is a real screen.
