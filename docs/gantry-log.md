# Gantry log — tests, issues and bugs

Running record of everything hit while using Gantry on trackday-buddy, kept as feedback
for the harness. Analysis and proposed fixes live in [gantry-feedback.md](gantry-feedback.md);
this file is the raw log, newest first. Append, do not rewrite.

**State of play: no work package has been run through Gantry yet.** Every entry below
comes from installing it, switching to it, and probing it — not from a real package. The
log will be thin on *test* evidence until the first package runs, and that is worth
remembering when weighing any of it.

Columns: `D#` refers to a defect in gantry-feedback.md. `Status` is **open** (still true
of Gantry), **worked around** (true, but this project has a local answer), or **fixed**
(no longer true anywhere).

---

## 2026-12-07 — probing the harness

| # | What | Kind | D# | Status |
|---|---|---|---|---|
| 15 | `GANTRY_STAGE_TESTS` has three values — `executor`, `human`, `skip` — and none of them names the case this project actually runs: the orchestrating Claude thread writes the tests. It was set to `executor` for one commit on the reasoning that Gantry's `wp/<WP>/tests` tag plus `GANTRY_TEST_FILE_RE` already stop an executor weakening a test it wrote, then reverted, because the thing being protected against is not tampering but a *misread package* — tests and implementation from one reading of the spec agree with each other and not with the spec, and the gate goes green on the wrong behaviour. `human` is the setting that holds, and it reads as "Parth types them" when it means "they arrive from outside the executor dispatch". A fourth value, or renaming `human` to `external`, would say what is true. | defect | — | open |
| 14 | `wp.sh accept` ff-merges into the trunk after only `grep '"status": "pass"'` on `.verify/<WP>/impl/verify-output.json`. That file is gitignored *and* filtered out of `verify.sh`'s changed-file list, and `dispatch` auto-approves every executor tool call — so the executor can write its own pass. | defect | D1 | open |
| 13 | A path in `GANTRY_PROTECTED` that is also gitignored is not protected: `verify.sh` derives changes from `git diff` + `git ls-files --others --exclude-standard`, neither of which reports an ignored file. Demonstrated with `docs/repo-index.md`. Affects `.mapbox-token` and `local.properties` here. | defect | D2 | open |
| 12 | Gate exits 0 with every test task `UP-TO-DATE` and zero tests executed. Reproduced by running the gate twice with no change: `BUILD SUCCESSFUL in 2s`. `verify.sh` runs in the working tree, so the verdict depends on uncommitted build state. | defect | D3 | open |
| 11 | Nothing asserts that any test ran or that none were skipped. 17 test files here call `assumeTrue` and skip themselves when a fixture is missing, which is the honest behaviour — but a run with fixtures absent is green with the accuracy tests not run. | defect | D4 | open |
| 10 | `wp.sh` contains zero `git push` calls, and `accept` deletes both baseline tags. Nothing can be re-checked server-side; the first CI run happens on the trunk after the merge. | defect | D8 | open |
| 9 | Android lint is absent from the gate. Measured the task-graph delta between `./gradlew check` (what CI runs) and `GANTRY_TEST_CMD`: the difference is entirely `:app:lint*`. Lint is the only check here that catches an API-level call that compiles and then throws `NoSuchMethodError` on the device — it previously caught `setIntervalMillis` (API 33) against the Note 10 (API 31). | project gap | D9 | open |
| 8 | The `./tdb synth` + `inspect` smoke test (clean session passes, degraded session is reported as degraded) runs only in CI. It is a shell step, not a build task, so no `check` target includes it and the gate cannot see a regression in integrity reporting. | project gap | D9 | open |
| 7 | `.gantry/MANIFEST` lost its `scribe` row when the agent was deleted, and the row was not restored with the file. Self-inflicted, not Gantry's. | our bug | — | fixed |

## 2026-12-07 — switching delegation to Gantry

| # | What | Kind | D# | Status |
|---|---|---|---|---|
| 6 | The documentation folder could not be called `Project docs`: `GANTRY_PROTECTED` is word-split by `for pat in $PROTECTED`, so a glob containing a space becomes two broken patterns and silently protects nothing. Renamed to `handbook/`. | defect | D6 | worked around |
| 5 | `wp.sh accept` writes and commits `docs/changelog.md`, which broke this project's rule that everything under `docs/` is hand-written HTML. Not configurable. | defect | D7 | worked around — `docs/` was given to Gantry and the 48 engineering pages moved to `handbook/` |
| 4 | The `scribe` agent was deleted during the install because its job is writing markdown under `docs/`. That left `ORCHESTRATOR.md` §2 and §6 instructing every future session to dispatch an agent that no longer existed, and §3 telling it to trust `docs/STATE.md`, which did not exist either. Restored 2026-12-07. | defect | D7 | worked around |
| 3 | `ORCHESTRATOR.md` §3 states that `docs/STATE.md` "is loaded by the project's CLAUDE.md". Nothing in the install makes that true — it adds no import and creates no `STATE.md`. Made true here by hand. | doc defect | §3 | open |

## 2026-12-06 — installing Gantry 2.0.0

| # | What | Kind | D# | Status |
|---|---|---|---|---|
| 2 | `GANTRY_FORBIDDEN_RE`'s default bans `@Suppress(`, `TODO()` and `assumeTrue`, all of which are established idioms here — `assumeTrue` is specifically how a fixture test reports "needs `git lfs pull`" rather than failing. Left as-is it would void honest work. Replaced with `@Disabled|@Ignore`. | defect | D5 | worked around |
| 1 | `GANTRY_TEST_FILE_RE`'s default matches no Kotlin test file. In `tests` mode `verify.sh` voids any file that does *not* match, so the default would void **every** Thread A run, reporting it as `non-test-file-changed-in-tests` — which reads as an executor scope violation rather than a misconfiguration. Replaced with a path pattern, `(^\|/)src/(test\|androidTest)/`. | defect | D5 | worked around |
| 0 | Putting `*Test.kt` in `GANTRY_PROTECTED` voids every Thread A run, because the protected check runs before the test-file check. Reported by the install session as verified by trying it. Resolution: do not protect test paths under Gantry — the `wp/<WP>/tests` tag and `GANTRY_STAGE_TESTS="human"` give the same guarantee. | design friction | — | resolved (config comment records why) |

---

## Still to be tested

Nothing below has been exercised. Each is a thing the log should gain an entry for the
first time it runs.

- A complete package through the full loop: `start` → `dispatch tests` → `accept-tests` →
  `dispatch impl` → `accept`.
- `dispatch` against the Antigravity CLI unattended, including the
  `GANTRY_DISPATCH_TIMEOUT=2400` ceiling.
- A deliberate `fail`, and whether `diagnoser` reading only the bundle is enough.
- A deliberate `void`, and whether the message identifies the package's missing file.
- `reset` returning a branch to its baseline.
- `test-reviewer` on a real test set (`review=subagent`).
- `accept --by-human` refusing without the flag.
- Whether a 600-line diff cap is the right size for this codebase.
