# Project state

## Updated

2026-12-07

## Where we are

- Gantry 2.0.0 is installed and switched on. `CLAUDE.md` imports `.gantry/ORCHESTRATOR.md`, so the orchestrator contract is binding.
- The previous delegation harness (`.handoff/` packets, with `scripts/guard-packet.sh` as the gate) was retired on 2026-12-07. It is deleted, not deferred; its history is in git.
- No work package has been run through Gantry yet. `packages/` holds no real packages.
- Gantry's gate has only been exercised on a throwaway test during installation. It produced both a pass and a void, as intended.
- Work is on branch `gantry-install`, not yet merged into `main`. `main` is at `42a31df`.
- Project gate: `./gradlew :core:test :format:test :replay:test :app:testDebugUnitTest checkNoAndroidAll`. Green on 2026-12-07 at 847 tests, 0 failures, 0 skipped.
- Testing stages: cases=subagent, tests=human, review=subagent, diagnose=subagent, accept=human. The executor never writes tests here, and Parth merges.
- Executor CLI: Antigravity (`GANTRY_EXECUTOR="antigravity"`).

## Open work packages

None.

## Next steps

1. Merge `gantry-install` into `main`.
2. Decide whether a server-side guard runs in CI on `wp/*` branches. Today `.gantry/verify.sh` runs only on the developer's machine, so nothing on GitHub checks a work-package branch. `scripts/guard-packet.sh` still sits in the CI workflow but exits immediately on any branch not named `packet/*`, so it is a no-op.
3. Run the first real work package through the loop end to end.

## Open questions for the user

- Whether to replace `scripts/guard-packet.sh` with a server-side package guard, and what it should check.
- Lap-timing accuracy gate: `MAX_TIMEABLE_MEDIAN_ACCURACY_M = 12.0` in core was derived at 1 Hz on a Galaxy Note 10. The Pixel 10 records at roughly 2 Hz. Two of three track sessions on 2026-12-05 were refused lap times by this gate; one missed by 0.24 m. The gate needs re-deriving at the Pixel's rate. Parth asked for this to stay open pending more data.

## Recent decisions

- 2026-12-07: Delegation runs on Gantry; `.handoff/` retired.
- 2026-12-07: `docs/` is Gantry's for its own files (`STATE.md`, `changelog.md`, the gitignored `repo-index.md`). This project's engineering documentation moved to `handbook/`, listed in `GANTRY_PROTECTED`. A folder name with a space was ruled out: `GANTRY_PROTECTED` is a space-separated glob list that `verify.sh` word-splits, so such a name could not be protected at all.
- 2026-12-07: ADRs stay `handbook/decisions/NNNN-*.html`. Scribe is never briefed to write `docs/decisions/*.md`.
