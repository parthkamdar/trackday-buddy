# Map anywhere: what was wrong, what changed, what is still unknown

Branch `claude/map-anywhere`, one commit on `5a9c1c6`. Not merged, not pushed.

Gate `:core:test :format:test :replay:test :app:testDebugUnitTest checkNoAndroidAll`:
green, all four modules ran. **662 tests, 0 failures** (main: 640). Per module: core 420,
format 88, replay 98, app 56.

## 1. Why the map "doesn't work outside Aruani"

**I could not reproduce a failure in the phone's code path.** Framing it exactly as
`MapActivity` does over every committed fixture gives a sane, ride-framed request:
walk z17 240x462, r3 z15 304x1042, every road ride z15-z17, no NaN, no 64x64.

What the Pixel shows (read over adb, 2026-11-13 02:22):

- App `0.1.0-phase0+650b61d`, token compiled in (the Aruani download worked at 02:10).
- Only one cached backdrop: Aruani's (`..._z17_217x185.jpg`, fetched 02:10 by
  *Download track maps*). **No cache file for the walk, and no `tdb.backdrop` failure
  in logcat.** Logcat shows only `MainActivity` launched; `MapActivity` was not opened
  in the window logcat still holds. So on the Pixel the city map was probably never
  opened with a connection, rather than opened and failing.
- I could **not** open the map on the Pixel: it is locked (keyguard), and I do not
  enter PINs. **Not verified on hardware.**

Most likely what the rider has been seeing, from the code (inference, not observed):

1. **Offline at the moment of opening.** Away from a track, the image is framed on the
   ride and can only be fetched when the map is opened. At Aruani it was pre-fetched at
   home. A phone without data (the Note 10?) gets "offline and nothing is cached".
2. **A headline naming the wrong place.** A city ride opened as
   `Aruani Grid … That is 16 km away — this session was probably not ridden there`,
   even though the picture had already dropped Aruani. **Fixed.**
3. **The 64x64 z22 stub** in STATUS (Note 10, 2026-11-06, home area) came from a build
   before the 11-02 zoom-17 cap: a frame with no extent (one fix, or a stationary phone).
   Current code asks z17 64x64 (~75 m) for that — tested.

## 2. What changed

- **`core` NaN fix.** `MapScene` takes top speed over finite speeds only; a fix with no
  speed gets `speedFraction = NaN`, `speedKnown = false`; `SpeedScale.rgb` is total and
  draws NaN as `NO_SPEED_RGB` grey (outside the ramp); the scene counts them
  (`fixesWithoutSpeed`) and adds a note; `topSpeedKnown` stops "top 0 km/h".
  The `MapSvg` flat-grey workaround is gone. `tdb map` now opens every committed
  session with `gps` and `fused` (test).
- **One backdrop decision: `BackdropFrame.plan`.** Phone and `tdb map --satellite` call
  it. Before, `tdb` framed every raw record (walk: 242x465) and the phone the usable
  fixes (240x462): two images. Now both 240x462 (test pins phone == tdb on walk and r3).
- **Suppress past one road per pixel.** If a delivered pixel (`@2x`) is wider than
  `ASSUMED_TRACK_WIDTH_M` (7 m), no image; the footnote gives the ride's size and why.
  At 13°N that is a padded frame over ~11.9 km on its long side (z13 and below).
  **Rider's call** whether that edge is right.
- **Fetch policy on the phone** (`Backdrops.bind`): cached image used on any connection,
  even with no token; no network → said at once, no 10 s timeout; **metered → not
  fetched until the rider taps "Download satellite image"**; unmetered → fetched.
  *Download track maps* still fetches on any connection (pressing it is asking).
  **Fetching is lazy**: only when the map screen opens, never when a session ends or
  in the background. The token now ships in shared builds (Master, 2026-11-13), so
  whoever pays for the data often did not install the app; the reasoning is in the
  KDoc on `Backdrops.bind`. The no-token path is kept and still reached (a developer
  build without `.mapbox-token`, a 429, no signal, a bad decode).
  Measured image sizes: walk 132 KB, r3 410 KB (608x2084 delivered). A city ride does **not** usually
  hit the API ceiling: r3 (7 km ridden) is 304x1042. A ride is only at 1280 px on its
  long side when its frame is near the suppression edge. The worst case (2560x2560
  delivered) has not been measured.
- Long thin rides keep their shape (short side may widen to 64 px, never stretched) —
  tested. Max request 1280 px + @2x is unchanged; memory worst case 13 MB per screen.
- `tdb map` over satellite now says when fixes fall outside the image.

## 3. Not mine — needs other sessions

- **Prefetch at session end** is deliberately *not* done (lazy fetch, above). If the
  rider wants a city map to work when first opened offline, the only defensible form
  is: on an unmetered connection, when recording stops, through
  `BackdropFrame.plan(session, track)` + `Backdrop.fetch(context, view)`. That code is
  in `CaptureService`/`MainActivity`, not my files. **Rider's call.**
- `LapDetailActivity` uses the default (no offer button): on mobile data it says
  "open the session's map to download it".
- `replay/Satellite.kt` keeps its own `1280` and `@2x`; `MapSvg` checks its request
  equals the plan, so drift fails loudly. Should use `BackdropFrame.MAX_SIDE_PX` /
  `IMAGE_DENSITY`. Its URL `%.6f` has no `Locale.ROOT`.
- `GeoPoint` throws on a NaN latitude, so a log with one fails in `SessionIngest`
  before any map ("Could not draw"). No committed fixture has one.
- `tdb map --satellite` run from a worktree finds no `.mapbox-token` (it looks for the
  worktree's root). I passed it via `MAPBOX_TOKEN` from the main checkout's file.
- **Doppler distance:** `MapSvg.dopplerPathLengthM` is unchanged and still separate.
  The log-correctness session has `PathLength.dopplerDistance(…, standstillSpeedMps)`
  uncommitted in its worktree and not yet in its RESULT.md; switch to it once merged.
- Docs/Notion: STATUS row about the 64x64 stub can be closed with section 1 point 3.

## 4. Pictures

`/home/parth/Projects/trackday-buddy/.claude/worktrees/map-anywhere-svgs/`
`before/` and `after/`: walk and r3, plain and `-sat`, plus r3 `--provider fused`
(49 grey fixes). Narrow SVGs crop their legend text (pre-existing, cosmetic).

What I looked at:

- **Walk over satellite:** the line sits on the lane between the houses.
- **r3 over satellite** (`after/r3-sat-composite.png`, plus `r3-crop-north.png` and
  `r3-crop-south.png` at full resolution): the north half follows the streets block by
  block, so the image is registered correctly. In the south, for roughly 300 m, the
  line crosses a park 60-80 m west of the arterial it presumably rode. That fits the
  receiver's own error with the phone in a pocket, not an offset in the imagery,
  because the same image lines up elsewhere. **Not established**: telling them apart
  needs the rider's memory of the route, or a second phone on the same ride.
