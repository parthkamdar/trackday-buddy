# Project state

## Updated

2026-12-07

## Where we are

- Gantry 2.0.0 is installed and switched on. `CLAUDE.md` imports `.gantry/ORCHESTRATOR.md`, so the orchestrator contract is binding.
- `gantry-install` is merged into `main` and the branch is deleted.
- The previous delegation harness (`.handoff/` packets, with `scripts/guard-packet.sh` as the gate) was retired on 2026-12-07. It is deleted, not deferred; its history is in git.
- WP-001 is accepted and merged (start/finish button reads "Move start/finish" when a line exists; save confirmation says *moved*; `MapController.save()` reassigns `matchedTrack`). Commits: `1c5b1d6` (Thread A tests), `1a223af` (Thread B), `7c8edf0` (changelog).
- WP-002 is accepted and merged: "Sessions list groups sessions by date, with collapsible day headers". Commits: `bf277db` (Thread A tests, written by the orchestrating thread), `055377c` (Thread B, Antigravity executor), `ee64310` (changelog), `319aa5f` (follow-up fix, below).
  - The list groups sessions by local date, newest day first, newest session first within a day. Each day has a tappable header with the date and session count. The newest day starts expanded, the rest collapsed; collapsed keys are a `Set<String>` in `rememberSaveable`. Rows inside a day show time only; the delete confirmation still shows the full date.
  - A session with no usable start (`startedAtMs <= 0`) goes into one "Date unknown" group that sorts last, not filed under 1970.
  - Pure object `SessionGroups` (`app/src/main/kotlin/com/trackdaybuddy/app/ui/SessionGroups.kt`), Android-free, generic over a `startedAtMs` selector. `SessionListItem.whenText` split into `dateText` + `timeText`, output unchanged. 24 new tests.
  - Follow-up `319aa5f`: `timeText` no longer has a default value, so a missing assignment is a compile error. The default had re-parsed `whenText`, which made the guarding test unable to fail. Editing `app/src/main/kotlin/com/trackdaybuddy/app/screens/Previews.kt` was needed because WP-002 never listed it in scope: the executor had added the default to avoid it. The package omitting that file is the package's defect.
- Gate on `main` after the WP-002 merge: 887 tests, 0 failures, 0 skipped, Android lint clean, `51 actionable tasks: 51 executed` with `--rerun-tasks`. Was 863 after WP-001.
- Documentation catch-up `0904904` is merged: `handbook/STATUS.html` brought current, ADR `handbook/decisions/0026-the-orchestrating-thread-writes-the-tests.html`, and a `CLAUDE.md` correction (STATUS.html is ~7,000 words against its own 4,000-word budget).
- Project gate: `./gradlew :core:test :format:test :replay:test :app:testDebugUnitTest checkNoAndroidAll`.
- Aruani 2026-12-05 sessions: the three sessions showed wrong times in the app. The logs had been pushed back onto the phone with invented filenames. The files were renamed to their manifest session ids (`20261205-075413`, `-092727`, `-095747`) and their mtimes set to each session's real end time. No code changed.
  - Known fragility, deliberately not fixed: the app derives a session's start time from its filename, though each manifest carries the true start as `startedAtEpochMs`. Any copy or `adb push` that renames a file silently moves the session in time. Parth's instruction was to correct the files and leave the app alone.
- Testing stages: cases=subagent, tests=human, review=subagent, diagnose=subagent, accept=human.
  - "human" in `tests=human` is the orchestrating Claude thread, which writes the tests. Parth's manual role is checking visual and flow changes on the device. This overrides `.gantry/ORCHESTRATOR.md` §1 under its "unless the user says so" clause.
  - `tests=executor` was tried for one commit and reverted.
- Executor CLI: Antigravity (`GANTRY_EXECUTOR="antigravity"`).
- Gantry defects from WP-002 (accept commit no-op, `--ff-only` vs a moving trunk, dispatch passing on a dirty tree, tests-mode gate running no checks) are logged in `docs/gantry-log.md`. The WP-002 `accept` was completed by hand.

## Open work packages

None.

## Next steps

1. WP-001 device check, still outstanding. The probe APK built from `main` at `0904904` is installed on the Pixel (`versionName=0.1.0-phase0+0904904-probe`), and the three Aruani sessions are intact, so it can run now. On the device: place a start/finish line, confirm the button reads "Move start/finish", save a second line, confirm the confirmation says *moved*, and confirm no second track file appears. Nothing in the JVM gate can see this.
2. WP-002 device check, from the package's Human review section. Headers collapse and expand on tap. The newest day starts expanded and older days collapsed. Collapse state survives rotation. A cold start with several days opens with only the newest day expanded. Rows show time only while the delete confirmation shows the full date. The header is comfortable to hit with a glove. An undated group, if it appears, reads "Date unknown" and is not collapsed away when it is the only group. None of this has a JVM seam; requirements 11-19 of the package compile-check only.
3. Rider-reported items still open:
   - lap times on the two sessions reported "No laps timed" (blocked by the open question below);
   - continuous zoom-in on the map;
   - the track layout cutting three corners.
4. Decide whether a server-side guard runs in CI on `wp/*` branches. Today `.gantry/verify.sh` runs only on the developer's machine, so nothing on GitHub checks a work-package branch. `scripts/guard-packet.sh` still sits in the CI workflow but exits immediately on any branch not named `packet/*`, so it is a no-op.

## Open questions for the user

- Whether to replace `scripts/guard-packet.sh` with a server-side package guard, and what it should check.
- Lap-timing accuracy gate: `MAX_TIMEABLE_MEDIAN_ACCURACY_M = 12.0` in core was derived at 1 Hz on a Galaxy Note 10. The Pixel 10 records at roughly 2 Hz. Two of three track sessions on 2026-12-05 were refused lap times by this gate; one missed by 0.24 m. The gate needs re-deriving at the Pixel's rate. Parth asked for this to stay open pending more data. It still blocks the "No laps timed" item.

## Recent decisions

- 2026-12-07: `timeText` carries no default value; the compiler enforces that every `SessionListItem.of` branch supplies it. A default that reconstructs a value from already-formatted text makes the test guarding it vacuous.
- 2026-12-07: WP-002 was accepted before the default was dropped, because `Previews.kt` was outside the package's scope and editing it on the package branch would have voided a run whose gate had already passed. The alternative, revise and re-dispatch, would have meant deleting the branch and the green implementation.
- 2026-12-07: "human" in `tests=human` means the orchestrating Claude thread writes the tests. Parth checks visual and flow changes on the device.
- 2026-12-07: `gantry-install` merged into `main`. Delegation runs on Gantry; `.handoff/` retired.
- 2026-12-07: `docs/` is Gantry's for its own files (`STATE.md`, `changelog.md`, `gantry-log.md`, the gitignored `repo-index.md`). Engineering documentation lives in `handbook/`, listed in `GANTRY_PROTECTED`. A folder name with a space was ruled out: `GANTRY_PROTECTED` is word-split by `verify.sh`, so such a name could not be protected.
- 2026-12-07: ADRs stay `handbook/decisions/NNNN-*.html`. Scribe is never briefed to write `docs/decisions/*.md`.
