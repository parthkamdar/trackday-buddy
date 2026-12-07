# Project state

## Updated

2026-12-07

## Where we are

- Gantry 2.0.0 is installed and switched on. `CLAUDE.md` imports `.gantry/ORCHESTRATOR.md`, so the orchestrator contract is binding.
- `gantry-install` is merged into `main` and the branch is deleted.
- The previous delegation harness (`.handoff/` packets, with `scripts/guard-packet.sh` as the gate) was retired on 2026-12-07. It is deleted, not deferred; its history is in git.
- WP-001 is accepted and merged. It is the first work package to run end to end through Gantry. Commits on `main`: `1c5b1d6` (Thread A tests), `1a223af` (Thread B implementation), `7c8edf0` (changelog).
  - What it did: the map's start/finish button reads "Move start/finish" when the track already has a line, instead of always reading "Place start/finish". The save confirmation distinguishes a line created from a line moved. `MapController.save()` assigns the saved track back to `matchedTrack`, so a second save is not computed from stale state.
  - Two pure objects, `StartFinishText` and `StartFinishSave`, hold the decisions so they are testable without a device.
- Gate on `main` after the merge: 863 tests, 0 failures, 0 skipped, Android lint clean. Run with `--rerun-tasks`: all 51 Gradle tasks executed, none served from cache. Was 847 before WP-001.
- Project gate: `./gradlew :core:test :format:test :replay:test :app:testDebugUnitTest checkNoAndroidAll`.
- Aruani 2026-12-05 sessions: the three sessions showed wrong times in the app. The logs had been pushed back onto the phone with invented filenames (`20261205-101500` and two others, round minutes 75 apart, owned by `shell` not the app uid). `SessionCatalog` was reading those names correctly. The files were renamed to their manifest session ids (`20261205-075413`, `-092727`, `-095747`) and their mtimes set to each session's real end time. No code changed.
  - Known fragility, deliberately not fixed: the app derives a session's start time by parsing its filename, even though every log's manifest already carries the true wall-clock start as `startedAtEpochMs`. The filename is the weaker source — any copy or `adb push` that renames a file silently moves the session in time, which is exactly what happened here — but Parth's instruction was to correct the files and let it go rather than change the app.
- Testing stages: cases=subagent, tests=human, review=subagent, diagnose=subagent, accept=human.
  - Clarified 2026-12-07: the "human" in `tests=human` is the orchestrating Claude thread, not Parth. The orchestrating thread writes the tests. Parth's manual role is checking visual and flow changes on the device. This overrides `.gantry/ORCHESTRATOR.md` §1 under that clause's "unless the user says so" exception.
  - `tests=executor` was tried for one commit and reverted.
- Executor CLI: Antigravity (`GANTRY_EXECUTOR="antigravity"`).

## Open work packages

None.

## Next steps

1. Four rider-reported items remain open:
   - lap times on the two sessions reported "No laps timed" (blocked by the open question below);
   - continuous zoom-in on the map;
   - collapsible, date-grouped sessions;
   - the track layout cutting three corners.
2. WP-001 device check is outstanding. On the device: place a start/finish line, confirm the button then reads "Move start/finish", save a second line, confirm the confirmation says *moved*, and confirm no second track file appears. Nothing in the JVM gate can see this. It is the only check on the `matchedTrack` assignment.
3. Decide whether a server-side guard runs in CI on `wp/*` branches. Today `.gantry/verify.sh` runs only on the developer's machine, so nothing on GitHub checks a work-package branch. `scripts/guard-packet.sh` still sits in the CI workflow but exits immediately on any branch not named `packet/*`, so it is a no-op.

## Open questions for the user

- Whether to replace `scripts/guard-packet.sh` with a server-side package guard, and what it should check.
- Lap-timing accuracy gate: `MAX_TIMEABLE_MEDIAN_ACCURACY_M = 12.0` in core was derived at 1 Hz on a Galaxy Note 10. The Pixel 10 records at roughly 2 Hz. Two of three track sessions on 2026-12-05 were refused lap times by this gate; one missed by 0.24 m. The gate needs re-deriving at the Pixel's rate. Parth asked for this to stay open pending more data. It still blocks the "No laps timed" item.

## Recent decisions

- 2026-12-07: "human" in `tests=human` means the orchestrating Claude thread writes the tests. Parth checks visual and flow changes on the device.
- 2026-12-07: `gantry-install` merged into `main`. Delegation runs on Gantry; `.handoff/` retired.
- 2026-12-07: `docs/` is Gantry's for its own files (`STATE.md`, `changelog.md`, the gitignored `repo-index.md`). This project's engineering documentation lives in `handbook/`, listed in `GANTRY_PROTECTED`. A folder name with a space was ruled out: `GANTRY_PROTECTED` is a space-separated glob list that `verify.sh` word-splits, so such a name could not be protected at all.
- 2026-12-07: ADRs stay `handbook/decisions/NNNN-*.html`. Scribe is never briefed to write `docs/decisions/*.md`.
