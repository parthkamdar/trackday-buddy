# Phase 9 — the Compose + Material 3 UI

Branch `claude/m3-ui-0f2759`, rebased on `origin/main` at `31c8bf2`.

**Status in one line:** all five screens, plus Settings, are in Compose and build, and the
gate is green. **None of it has been seen on a screen.** No screenshots exist. Everything
in "What I could not do" below follows from that.

## What is in the branch

| Screen | Where | What it is |
|---|---|---|
| Record (home) | `screens/RecordScreen.kt`, `SetupGuide.kt` | A status line, "where will the phone be?" chips, one big record action. The setup checklist is a *mode* of this screen, shown only while something stops a recording. While recording it shows the state, the clock and Stop. Nothing else. |
| Sessions | `screens/SessionsScreen.kt` | Where, when, laps, duration, and the best lap in the accent. Size and filename are gone from the row. |
| Debrief | `screens/DebriefPage.kt` | One scroll: findings, laps (with a gap-to-best ladder), the ride on a map, raw numbers last and collapsed. |
| Lap detail | `screens/LapDetailPage.kt` | Lap time as the hero, standing, the lap's own map, figures. |
| Map | `screens/MapPage.kt`, `MapController.kt` | `MapView` wrapped in `AndroidView`, untouched. Chrome around it only. |
| Checklist | `screens/ChecklistPage.kt` | Same content (`TrackChecklist`), ticks kept. |
| Settings | `screens/SettingsPage.kt` | Phone setup, appearance, map download, checklist, and a Developer section (pre-flight, phone check, per-ride log readouts, technical log, build and phone ID). Every tool from the old screen still works. |

The old `MainActivity` and the four old activities are deleted. `MainActivity` is now a
Compose host over a navigation graph (`screens/AppNav.kt`).

## The version decision

**I picked Compose BOM 2026.06.01: material3 1.4.0, Compose UI 1.11.4, lifecycle 2.10.0,
navigation-compose 2.9.8, activity-compose 1.13.0. Not Material 3 1.5.0.** Your recommendation
was "take stable", and I did, but the question changed under it.

What the ADR said (checked 2026-11-14) is out of date. Checked against Google Maven on
2026-12-05:

- **material3 1.5.0 is stable** (released 2026-11-19). The fork in ADR 0023 — stable 1.4.0
  against a 1.5.0-rc01 for Expressive — no longer exists.
- **But the whole 1.5 wave declares `minCompileSdk` 37 or 37.1** in its AAR metadata: Compose UI 1.12+,
  material3 1.5.0, lifecycle 2.11, navigation 2.10. This project compiles against 36 and
  only platform 36 is installed here. The build fails with
  "requires libraries and applications that depend on it to compile against version 37.1 or later".
- **So the real cost of 1.5.0 is not the release status, it is installing Android SDK
  platform 37.1 on every machine** and setting `compileSdk`. `targetSdk` can stay at 36.
- Expressive is **still `@ExperimentalMaterial3ExpressiveApi`** in 1.5.0 (the annotation class is
  in the artifact). So even on 1.5.0 the Expressive components would be opt-in experimental,
  which is not the risk I wanted on a phone at a trackday. I use none of them.

Compose 1.11.4 and material3 1.4.0 need only compileSdk 35, so the pinned set builds on what is
installed. The upgrade is a four-line catalog change plus the platform install, written as a
comment above `[versions]` in `gradle/libs.versions.toml`.

**For the ADR follow-up (documentation session):** record that (a) the stable-vs-rc question
dissolved on 2026-11-19, (b) the binding constraint is compileSdk 37.1, not release maturity,
(c) the branch pins 1.4.0 and moving is its own decision, and (d) Expressive remains experimental.
That decision is Parth's, as a piece of work in its own right and not a side effect of the UI.

### The Compose compiler under AGP 9.4.1

`org.jetbrains.kotlin.plugin.compose` at the catalog's Kotlin version (2.4.21), applied to
`:app` next to `com.android.application`. **No extra configuration, no `kotlin-android`
plugin, no `composeOptions`.** It is declared `apply false` at the root like every other
plugin. I tried this expecting trouble and there was none. (Kotlin 2.5.0 exists; I did not move.)

## What I changed outside the UI files, and why

- `gradle/libs.versions.toml`, `build.gradle.kts`, `app/build.gradle.kts`: dependencies, the
  compose plugin, and **removed the `SetTextI18n` lint suppression** as asked.
- `app/src/test/.../MountChoiceTest.kt`: **widened an existing guard, not weakened it.**
  It read the source of `MainActivity.kt` and failed if it persisted the mount answer. That
  file no longer holds the answer, so the guard would have either failed or, worse, kept passing
  while guarding nothing. It now scans *every* file that uses `MountChoice` in code, fails if it
  finds none, and additionally forbids `rememberSaveable` and `SavedStateHandle` there.
  Because a restored mount answer is how all three Aruani sessions of 2026-11-01 claimed the wrong
  placement, the Record screen does not remember it, and I did not preselect "breast pocket" either.
- `ui/DebriefScreen.kt`, `ui/LapDetailScreen.kt`, `ui/RiderUnits.kt`: **extended**, with defaults, so
  existing callers and tests are unchanged. `Line.why`, `CornerLine.why`, `LapRow.deltaSeconds`,
  `LapRow.keptNote`, `LapDetailScreen.Ready.keptNote`, `RiderUnits.why(metric)`.
- New in `ui/` (pure JVM, tested): `HomeLayout`, `SetupSteps`, `SessionListItem`,
  `SessionSummary`/`SummaryCodec`, `LapLadder`, `FigureText`.
- **Not touched:** `:core`, `:format`, `:replay`, `docs/`, `MapView`, `TileBackdrop`, `Backdrop`,
  `CaptureService`, `CapabilityProbe`, `PhoneCheck`, `PreflightCheck`, `RecordQueue`,
  `SessionShare`, `ShareProvider`, `TrackStore`, `SetupMemory`. No API of any of them changed.
- The notes `:core` handed down (`LapLine.note`, a clean lap that is worth a sentence) are
  rendered: Debrief rows and Lap detail show it in a quiet colour, not the caution one, because
  it is not a doubt about the lap. `reason` is still the only thing that is a warning.

## Design decisions worth knowing

- **One accent, green, spent twice:** the record action and the best lap. Warnings are an
  amber that lives outside the Material colour scheme (`theme/Semantic.kt`), so dynamic colour
  cannot turn a warning blue.
- **Tabular figures** (`tnum`) on every time, speed, distance and count (`theme/Type.kt`).
- **A withheld metric is a first-class state** (`components/Figure.kt`): the row keeps its
  label, the number becomes "Not shown" beside a dashed ring, and the reason is stated once under
  the list in the rider's words (`SuppressionReason.riderFacing`, unchanged). No red, no warning
  triangle: nothing has gone wrong. A finding not yet checked at a track carries the same dashed mark.
- **Dark first**, light derived. Contrast ratios are computed, not eyeballed, and are in the
  `Palette` KDoc (body 15.2:1 dark / 16.1:1 light; the accent against its background 10.7:1 / 6.2:1).
- **Dynamic colour is on by default on Android 12+, with a switch in Settings.** That is a
  default I chose and you may want the other way: the app's own green is the identity, the wallpaper
  scheme is a bonus. It is one constant in `AppPrefs`.
- **Summaries are never computed while recording** (`SessionsController`): reading a 35 MB log is
  real CPU and heat with the phone in a pocket. They are cached in `filesDir/summaries`, not
  beside the logs, because a sidecar in the sessions folder would list as "Not a recording".
- The navigation bar is hidden while recording, so there is nothing to wander into.
- Stop is a single press, as before. I did not add a confirmation; that is a product call.
- **A bug I fixed in the port, not just moved:** `HomeController.poll` would have reported a
  start that never happened (the 3 s watchdog) as a *saved* ride, and a stop still winding down
  as a recording again. Both are handled; neither has a test, because they need a `Service`.

## What I could not do

- **No screenshots, in either theme, of any screen.** Master asked me not to touch your Pixel
  (it was on adb) or to install an emulator image, so there is no device or emulator here.
  What exists instead is `screens/Previews.kt`: light and dark previews, on realistic content,
  of the ready screen (ready, nothing picked, a pre-flight problem, just saved, failed, with a
  nudge), recording, setup steps, session rows, the debrief with and without laps, and withheld
  figures. **They compile; I have not rendered them.** One pass in Android Studio, or a device,
  captures everything.
- **Nothing has run on any device.** Not the permission flow, the phone check, a start and a
  stop, share, save, delete, the map's tiles and gestures inside `AndroidView`, or navigation.
  The logic that decides what to show is unit-tested; the wiring that performs it is not, and
  `:app` has no instrumentation.
- The CI gate says nothing about layout. Open questions that need eyes are in "Needs a look".
- Strings the pure-JVM `ui/` classes build (`DebriefScreen`, `LapDetailScreen`, `MountChoice`,
  `PlacementSummary`) are still English literals: they cannot see `R`. The strings file says so
  at the top. Localising them means giving those classes a text provider.

## What I guessed rather than read

- The ui-tooling `@Preview` annotations, `FlowRow`, and `FilterChip` APIs match 1.4.0: they compile, which is all I know.
- That `fontFeatureSettings = "tnum"` is honoured by the Pixel's system font. Roboto/Roboto Flex
  support it; I have **not** verified Google Sans. If a column of lap times jitters, bundling one
  font is the fix (`Type.kt` says so).
- Heights and spacings (72 dp record button, 24 dp gutters) are from Material guidance, not from
  seeing a phone.
- That a two-item navigation bar (Record, Sessions) reads well. It is the simplest honest
  structure; it may look thin.
- The launcher icon (an open loop around a dot) is drawn from path arithmetic. It has not been
  rendered either.

## Needs a look (first time a screen is in front of anyone)

1. Tabular figures on the Pixel: do `1:31.84` and `1:11.11` line up in the lap list?
2. The Record screen on a small phone: do the chips, the problem note and the button fit without scrolling?
3. The best-lap accent and the ladder bars in light mode (6.2:1 accent contrast).
4. Wallpaper colours on the Pixel: does a non-green accent read as "the record button"?
5. Predictive back out of a debrief; the map inside the scroll-free page.
6. The launcher icon, and its themed (monochrome) variant on Android 13+.

## What the documentation session needs to write

- **ADR 0023 follow-up:** the version finding above. Also: ADR 0023's note about a phase-number
  mismatch — this work is called phase 9 in the build file and the brief.
- **`docs/STATUS.html`:** phase 9 is built and unseen. The `:app` row now says Compose + M3, no longer
  "plain framework views". Add to *Unverified*: the Compose UI has not run on a device, and
  `MapView` inside `AndroidView` (gestures, tiles) in particular. Add to *Defects*: `HomeController`'s watchdog and stop
  grace are covered by reading only, as the old watchdog was.
- **`CLAUDE.md` / `11 §2`:** the architecture block can drop "plain views"; `:app` is Compose.
  The `ui/` package rule stands and is now enforced by a different shape of file: *Compose renders, `ui/` decides.*
- **`docs/15` (build and install):** new SDK requirement only if the 1.5.0 move is taken.
- **Notion:** the phase-9 item to review; and the product calls above (dynamic colour default,
  Stop without confirmation, placement asked every session, a two-tab bar).

## The gate

`./gradlew --rerun-tasks :core:test :format:test :replay:test :app:testDebugUnitTest checkNoAndroidAll :app:lintDebug :app:assembleDebug`
with `local.properties` present (it is git-ignored; I created it in this worktree). Result below.

**Result, 2026-12-06, `--rerun-tasks`, fixtures pulled (`git lfs pull`; without it five `:replay` tests fail with `LogFormatException`, which is the known cold-start step and not this branch):** BUILD SUCCESSFUL. :core 494, :format 88, :replay 111, :app 145 tests, 0 failures, 0 skipped; `checkNoAndroidAll`, `:app:lintDebug` and `:app:assembleDebug` green. :app went from 107 tests to 145 (+38 on the new `ui/` logic: `HomeLayout`, `SetupSteps`, `SessionListItem`/`SummaryCodec`, `LapLadder`, withheld figures, lap notes). Debug APK: `app/build/outputs/apk/debug/app-debug.apk`, about 32 MB.

## Branch history

Pushed as `claude/m3-ui-compose`. The earlier ref `claude/m3-ui-0f2759` holds the same work before a rebase onto
`origin/main` (31c8bf2) and can be deleted. One commit subject is stale: `ddad284` is titled "WIP … (not yet
compiled)", but a squash folded the next commit into it, so it contains the Debrief, lap, map, checklist and
settings screens and **does build**. Each commit was built when it was made; I did not re-build every one after the rebase onto `origin/main`.

## Round 2 — what the Pixel showed (2026-12-06)

Master built `assembleProbe` at 5d8c811, installed it on the Pixel 10 and walked every screen. Three defects the
838 passing tests could not see. All fixed in `:app` only; `MapView.kt`, `TileBackdrop.kt`, `Backdrop.kt` untouched.

| # | Defect | Cause | Fix |
|---|---|---|---|
| 1 | Lap detail page: near-black text on near-black, in light mode | `MapView.onDraw` does `canvas.drawColor(BACKGROUND)`. `drawColor` fills the canvas's **current clip**, not the view's rectangle. A Compose `AndroidView` has no parent View to clip it, so inside a `verticalScroll` column the clip was the whole scrolling body: `#111318` covered the page behind every figure, and kept covering it after the map scrolled away. The top bar and the area below stayed light because they are later siblings and paint over the spill. The map page looked right only for the same reason: its caption panel is a later sibling. | New `components/EmbeddedView.kt`: a `Box` sized by the caller that `clipToBounds()`, with the view filling it. `LapDetailPage` and `MapPage` use it. Nothing else in `:app` may call `AndroidView`. |
| 2 | Two title bars stack ("tdb probe", then "trackday-buddy") | `Theme.DeviceDefault.DayNight` has a system action bar, and every screen also draws its own Compose bar. | `windowActionBar=false` and `windowNoTitle=true` in both `values/themes.xml` and `values-night/themes.xml`. |
| 3 | "Hardest turn —" with no reason | `DebriefScreen.ride()` built its `Line`s without the `why` the core had supplied (`RiderUnits.why` existed, was tested, and was not called here). The same hole was in the two stat-row tiles ("top km/h", "ridden"). The lap page and the corner table already passed it. | `ride()` now passes `RiderUnits.why(...)` for all seven figures; `Tile` gained `why`/`isWithheld` and the stat row draws the withheld mark and one footnote. Audited every other `UNKNOWN` site: the lap-table `topSpeed`/`distance` strings are not drawn by the Compose UI. |

**Theme dependence.** Fix 1 does not depend on light or dark: the spill is the same either way and was only visible
against a light page. Dark mode is **still unchecked on a device** (changing Parth's display setting is his call).
In dark mode the same bug would have been invisible, which is a reason to look at it anyway.

**What the JVM layer can and cannot see.** All 838 tests run with no display. They decide what is *said*: figures,
reasons, order. They cannot see what is *drawn*: a canvas spilling out of its box, two bars stacked, dark on dark.
Defect 3 was in the layer tests cover and still got through, because `WithheldTest` checked that `RiderUnits.why`
works and nothing checked that the screen *called* it. That is fixed with a real test (`SuppressedSurfacesTest`,
which builds the lines the way the screen does and fails on a bare dash). Defects 1 and 2 are not testable here:
a pixel test needs a device, an emulator or Robolectric, and `:app` has none. `EmbeddedViewGuardTest` is a **source
guard, not a render test**: it fails if someone calls `AndroidView` directly or drops `clipToBounds`, or if either
theme file turns the action bar back on. It would not catch a new way to spill. It stops this exact one from coming
back by accident, which is a weaker claim than "the page is readable". The only check for that is a person looking at
the phone, which is how this was found.

**Gate after round 2:** BUILD SUCCESSFUL with `--rerun-tasks`: :core 494, :format 88, :replay 111, :app 151 tests (+6), 0 failures; `checkNoAndroidAll`, `:app:lintDebug`, `:app:assembleProbe` green. Probe APK `app/build/outputs/apk/probe/app-probe.apk`.

**Not verified by me.** I could not reach the Pixel: `adb devices` listed nothing and `lsusb` showed no device from
this session, so none of the three fixes has been seen on a screen by me. The clip fix rests on how Compose draws an
`AndroidView` (into the layout node's canvas, inside the node's layer) as I understand it from the code and the
screenshots; Master's pixel sample (`#111318` filling the scroll body, not just the 320 dp box) is consistent with it.
Please re-run it on the device.
