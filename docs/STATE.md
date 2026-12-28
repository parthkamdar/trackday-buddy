# Project state

## Updated

2026-12-28

## Where we are

- Development is moving from the Linux box to macOS. As of 2026-12-28 everything is pushed to origin: `main` = `18f8590`, `wp/WP-003` = `33c2c62`, `claude/focused-bassi-50b831` = `5828f81`, tag `wp/WP-003/base`, and all 22 Git LFS fixture objects. Working tree clean, nothing unpushed.
- A fresh macOS clone needs `git lfs install` BEFORE cloning. Otherwise the 363 MB of session fixtures arrive as text pointers and the accuracy tests fail as if the code were broken.
- Handover kit at `~/trackday-buddy-handover` on the Linux box (outside the repo: it holds `.mapbox-token`). Holds Claude memory files, project and user Claude settings, a `git bundle` of the `claude-harness` skill repo (no git remote, one disk only), a README runbook, and the recovered Pixel analysis. Chat transcripts were not carried; resuming one written on another machine is unverified.
- Gantry 2.0.0 is installed and switched on. `CLAUDE.md` imports `.gantry/ORCHESTRATOR.md`, so the orchestrator contract is binding. The old `.handoff/` harness was retired 2026-12-07; its history is in git.
- Accepted and merged: WP-001 (start/finish line can be moved; save says *moved*; no second track file) and WP-002 (sessions list grouped by date with collapsible day headers; `SessionGroups` object; "Date unknown" group sorts last). Gate on `main` after WP-002: 887 tests, 0 failures, Android lint clean. The WP-002 `accept` was completed by hand; its Gantry defects are in `docs/gantry-log.md`.
- WP-003 is **void pending rewrite**. Its premise is false: "A 2 Hz receiver can time laps out to 14 m". The Pixel 10's raw `gps` stream runs at **1.00 Hz** in all three Aruani 2026-12-05 sessions. The ~2-3 Hz figure came from `tdb inspect`, which medians across three GNSS streams at once (`gps/LocReq`, `gps/legacy`, `FUSED_PROVIDER`). `gps/LocReq` and `gps/legacy` are byte-identical: one receiver logged twice, then again as FUSED. `SessionIngest` consumes raw `gps`, so that is the population every gate judges. `tdb inspect` pooling providers is a defect and the origin of the wrong figure.
- Commit `33c2c62` on `wp/WP-003` preserves 25 Thread A tests, **6 of which fail deliberately**. Do not make them pass as written, and do not run `accept-tests` on that branch. Worth keeping: the `hz` parameter on the sample generator, and the fixture assertions.
- Pixel 10 on track (raw `gps`, Aruani Grid 2026-12-05, n=2323 pooled): hAcc p50 12.76 m, p90 25.00 m, satellites p50 25, 4.3 % of fixes rejected above 32 m, rate 1.00 Hz.
  - Per session (s1/s2/s3): hAcc p50 9.69 / 15.31 / 13.78 m; satellites p50 while moving 29 / 20 / 24; usable fix ratio 1.000 / 0.913 / 0.955; laps 6/6, 6/6, 13/13, all matching the RaceChrono export; worst lap delta 73 / 188 / 1224 ms.
  - `FUSED_PROVIDER` is about twice as accurate (p50 4.57 / 10.66 / 9.89 m) but reports no satellite count and has a 2.02 s worst fix interval.
  - Detection is correct in all three sessions. Only precision degrades; the gate refuses two of three.
- Proposed constant changes in `core/.../session/SessionTrust.kt`, **none applied**:
  - `MAX_TIMEABLE_MEDIAN_ACCURACY_M` 12.0 → 16.0 (12.0 sits below the middle of this device's ordinary track accuracy).
  - `MIN_USABLE_FIX_RATIO` 0.99 → 0.90 (s2 discards 8.7 % of fixes and still times all six laps within 188 ms).
  - `MIN_RIDING_SATELLITES` stays 17. An earlier proposal to lower it to 15 came from road rides and was withdrawn; track medians are 20-29 while moving.
  - `MAX_GOOD_HORIZONTAL_ACCURACY_M` stays 16.0, now with a Pixel justification (16.84 m is s1's p90).
  - `EXPECTED_FIX_RATE_HZ` stays 1.0.
  - 16.0 then appears twice from two independent measurements. That is a coincidence of this data set; do not merge them into one constant.
- Device policy: the Galaxy Note 10 is **out as a benchmark entirely**, because a hardware defect produced incorrect values. The Pixel 10 is the sole reference device for every gate, reading and measurement. Road rides were a means of collecting data and are excluded from threshold derivation. About 20 test files still assert Note 10 figures.
- Recovered analysis: the full re-derivation was lost with a cleared session scratchpad and was extracted from a chat transcript on 2026-12-28. The only copy outside a transcript is `~/trackday-buddy-handover/recovered/pixel-rederivation.md`. Its findings are not yet in `handbook/16-what-we-measured.html`.
- ADR 0027 on `claude/focused-bassi-50b831` is **deliberately unmerged**: it says Parth agreed to a decision he was never asked about, and names him as the decider.
- Testing stages: cases=subagent, tests=human, review=subagent, diagnose=subagent, accept=human. "human" in `tests=human` is the orchestrating Claude thread, which writes the tests; Parth checks visual and flow changes on the device.
- Executor CLI: Antigravity (`GANTRY_EXECUTOR="antigravity"`).
- Aruani 2026-12-05 session files were renamed to manifest ids (`20261205-075413`, `-092727`, `-095747`) with mtimes set to real end times. Known fragility, deliberately not fixed: the app derives start time from the filename, though the manifest carries `startedAtEpochMs`. Any rename silently moves a session in time.

## Open work packages

- WP-003: void pending rewrite (see above). Do not dispatch until the stream question is answered.

## Next steps

1. Answer the stream question (below), then rewrite WP-003.
2. WP-001 device check on the Pixel: place a start/finish line, button reads "Move start/finish", a second save says *moved*, no second track file.
3. WP-002 device check: headers collapse and expand on tap; state survives rotation; cold start shows only the newest day expanded; rows show time only; header is glove-friendly; "Date unknown" is not collapsed away when it is the only group.
4. Fold the recovered Pixel re-derivation into `handbook/16-what-we-measured.html` and bring `handbook/STATUS.html` current. Documentation session work, not the architect's.
5. Correct ADR 0027's attribution (or confirm it with Parth), then merge `claude/focused-bassi-50b831`.
6. Rider-reported items still open: continuous zoom-in on the map; the track layout cutting three corners. "No laps timed" is understood and waits on the stream decision, not on investigation.
7. Decide whether a server-side guard runs in CI on `wp/*` branches. `.gantry/verify.sh` runs only on the developer's machine, and `scripts/guard-packet.sh` exits immediately on any branch not named `packet/*`, so it is a no-op.

## Open questions for the user

- Which GNSS stream the pipeline trusts: raw `gps` or `FUSED_PROVIDER`. FUSED would make sessions 2 and 3 pass today with no threshold change, but it reports no satellite count, its worst interval crosses the gap threshold, and smoothing across corners could hide a worse trajectory on a 1 km kart track. Asked three times, not yet answered. It blocks the WP-003 rewrite and every re-derived gate.
- Whether to raise `MAX_TIMEABLE_MEDIAN_ACCURACY_M` to 16.0 now and treat the stream choice separately.
- Whether to replace `scripts/guard-packet.sh` with a server-side package guard, and what it should check.

## Recent decisions

- 2026-12-28: Development moves to macOS. The repo is the handover; GitHub holds every branch, tag and LFS object. Only the Claude memory, the two gitignored secrets and the remote-less `claude-harness` repo need carrying by hand.
- 2026-12-28: WP-003 is void pending rewrite. Its 2 Hz premise was a measurement artefact of `tdb inspect`, not a property of the device.
- 2026-12-28: The Note 10 is out as a benchmark. The Pixel 10 is the only reference device. Road rides are excluded from threshold derivation.
- 2026-12-07: "human" in `tests=human` means the orchestrating Claude thread writes the tests. Parth checks visual and flow changes on the device.
