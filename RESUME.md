# RESUME — phase 9, Compose + Material 3 UI

Branch `claude/m3-ui-0f2759`. Delete this file in the final commit.

## Done (all committed; 142 app tests, lint and assembleDebug green)
- Foundation, theme, tabular `Figures`, semantic caution colours; `MountChoiceTest` guard widened.
- Record/Home (`HomeController`, `ui/HomeLayout`, `ui/SetupSteps`, `RecordScreen`, `SetupGuide`).
- Sessions (`SessionsController`, `ui/SessionListItem`, `SummaryCodec`, `SessionsScreen`).
- Debrief (`DebriefPage`: findings, laps with ladder bars, map card, numbers last), withheld state
  (`components/Figure.kt`, `RiderUnits.why`, `DebriefScreen.Line.why`), `ui/LapLadder`, `ui/FigureText`.
- Lap detail, Map (MapView wrapped via AndroidView; `MapController`), Checklist, Settings
  (setup, dynamic-colour switch, maps download, developer tools), `AppNav` (navigation-compose).
- Legacy activities DELETED; manifest cleaned; SetTextI18n suppression removed; unused strings pruned; adaptive icon added; `screens/Previews.kt` has light+dark previews per screen.

## Decisions held
- **Version:** material3 1.5.0 is stable but the whole 1.5 wave needs compileSdk 37/37.1; only
  platform 36 is installed. Staying on BOM 2026.06.01 = material3 1.4.0, Compose 1.11.4,
  lifecycle 2.10.0, navigation 2.9.8, activity 1.13.0. Explain + flip instructions in RESULT.md.
- Never persist the mount answer (guard test); no `rememberSaveable`/`SharedPreferences` in
  any file that touches `MountChoice`.
- Do not compute session summaries while recording (CPU/heat in a pocket).
- Dynamic colour default ON for API 31+, with a Settings toggle; caution amber stays fixed.

## Next
1. Rebase onto main once Master commits the :core lap change (`LapLine.note`, `timeTrustworthy`):
   then show `note` on CLEAN laps too (DebriefScreen.lapTable note, LapDetailScreen.warning) + tests.
2. Final: `--rerun-tasks` gate, RESULT.md (version finding, compileSdk 37.1 cost, what docs must say,
   unverified-on-device list), delete RESUME.md. Screenshots only if Master relays a yes for a device.
3. Optional polish if time: a unit test for HomeController-free logic only; app size/start notes.

## Open
- Master (2026-12-06): screenshots option (c) — do NOT touch the Pixel, no emulator image. Previews instead.
- Layout questions that need eyes: tabular figures on Google Sans (Pixel) — does `tnum` work? bottom nav
  with 2 items; Record button/placement chips height on small phones; accent-on-dynamic-colour.
- Screenshots need a device or emulator: no emulator image installed; Pixel 10 is on adb but I
  must not install without asking. Ask Parth (via parent session) once there is a real screen.
