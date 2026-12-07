# Gantry 2.0.0 installed — on disk, proven, deliberately not switched on

Branch `gantry-install`, one commit off `main` at `42a31df`.

**Status in one line:** Gantry is installed with its own installer, configured for Gradle
and Kotlin, and its gate has been run for real on this repo in both directions (pass and
void). **Nothing activates it.** `CLAUDE.md` does not import `.gantry/ORCHESTRATOR.md`,
so every future session still follows `.handoff/`. The one-line change that switches it on
is below, and it is yours to make, because Gantry and `.handoff/` are the same system and
only one of them can be in force.

## What Gantry is

A delegation harness for Claude Code, by you, MIT, v2.0.0 (tag `v2.0.0`, commit `b0fc022`).
Claude Code stays the architect: it decides, and it writes a *work package* —
`packages/WP-NNN.md`, with an objective, exact file lists, fixed interfaces and a test-case
table. Six small Claude subagents (`scout`, `packager`, `test-reviewer`, `verifier`,
`diagnoser`, `scribe`) do the reading, the package-writing, the test review and the notes,
each returning a capped reply. A cheap CLI — Antigravity (`agy`) or opencode — writes every
line of code unattended. A shell script, `.gantry/verify.sh`, judges the result **from git
alone** and prints one line. The point is that Claude's thread stays small.

Each package runs on `wp/WP-NNN` in two threads: Thread A writes only the test files, which
are then frozen by a tag; Thread B writes only the implementation and must satisfy them.
The gate voids (exit 2) a run that touches anything outside the package, anything protected,
a test file during impl, a suppression marker, or more than 600 added lines; fails (exit 1)
if a check goes red; passes (exit 0) otherwise. It runs the copy of itself committed at the
package's baseline, so an executor cannot weaken it.

## This is the same system as `.handoff/`

Not similar — the same, down to the reasoning. Both put the tests in first as the
specification, both forbid the implementer from touching them, both judge the diff
mechanically against a file allowlist and a protected list, and both say the saving only
exists if the gate could not be edited by whoever is being graded.

| `.handoff/` | Gantry |
|---|---|
| `.handoff/packets/NNNN-slug/BRIEF.md` | `packages/WP-NNN.md` |
| `allowlist` | `## Files in scope` / `## Test files` |
| `BASE` (a tag) | `wp/WP-NNN/base`, `wp/WP-NNN/tests` (tags) |
| `.handoff/protected-paths` | `GANTRY_PROTECTED` + Gantry's own `BASE_PROTECTED` |
| `scripts/guard-packet.sh`, run in CI | `.gantry/verify.sh`, run by `wp.sh` |
| `AGENTS.md` | `.gantry/EXECUTOR.md` + the project's `AGENTS.md` |
| `RESULT.md` per packet | `.verify/<WP>/<mode>/result.md` + `review-bundle.md` |
| Claude writes the failing tests, then hands off | Thread A writes them, then a tag freezes them |
| `REVIEW.md` for what tests cannot judge | the `test-reviewer` stage, and `accept=human` |
| Claude runs the gate and reads the diff | subagents and a one-line summary; Claude reads neither |

What Gantry adds that `.handoff/` has not got: the subagent tier, so the architect thread
never greps or reads a diff; `dispatch`, which runs the executor unattended and gates it in
one command; a repo index for the scouts; and a lifecycle script instead of a documented
sequence of git commands. What `.handoff/` has that Gantry has not: the guard runs in CI
(`.github/workflows/ci.yml`), so a packet branch is judged by the server and not only on
the machine that ran it.

**Running both would be incoherent**, not merely redundant: two protected lists, two
executor contracts, and Gantry's gate voids any change under `docs/` while this project's
session ritual requires updating `docs/STATUS.html`. So the decision is yours, and it is
one of: switch to Gantry and retire `.handoff/`; keep `.handoff/` and treat this branch as
an evaluation; or keep both with a written rule about which applies when. I have not
chosen, and I have not deleted anything.

## To switch it on

Add one line near the top of `CLAUDE.md`:

```
@.gantry/ORCHESTRATOR.md
```

That is the whole activation. Gantry's own `CLAUDE.md` template also imports
`@docs/STATE.md` and `@docs/conventions.md`; neither exists here, for the reason in the
next section.

## What the install changed

Installed with `~/gantry/install.sh --version v2.0.0 /home/parth/Projects/trackday-buddy`,
from a clone at `~/gantry`, pinned to the tag rather than to whatever the checkout was.
38 files, all additions except `.gitignore`.

| Path | What | Mine or Gantry's |
|---|---|---|
| `.gantry/` (29 files) | the scripts, the two contracts, the executor adapters, the templates | Gantry's, replaced on every re-install |
| `.claude/agents/*.md` (6) | the six subagents | Gantry's, replaced on every re-install |
| `gantry.config` | all project settings; written by hand, see below | mine, never overwritten |
| `packages/.gitkeep` | where work packages go | mine |
| `.gitignore` | `+ .verify/`, `+ docs/repo-index.md`, `+ .claude/settings.local.json` | first two Gantry's, third mine |

## Five deviations from what the installer left behind

Every one is because this project's rules say so, and every one is reversible.

**1. `core.hooksPath` unset again — this one is not optional.** The installer sets
`core.hooksPath = .gantry/githooks`, and `.git/hooks/` in this clone holds four git-lfs
hooks (`post-checkout`, `post-commit`, `post-merge`, `pre-push`). Pointing `hooksPath`
elsewhere retires all four silently, on a repo whose fixtures are 309 MB of LFS. Gantry's
three hooks only refresh `docs/repo-index.md`, which is gitignored, so the trade is not
close. Consequence: **run `.gantry/repo-index.sh` by hand** after a commit or checkout, or
the index's stamped commit will not be HEAD (it says so at the top of the file, and
`scout` is told to re-run it when the stamp is stale). `doctor` reports this as a warning
every time; that warning is expected here and should not be "fixed" by re-running
`install.sh`.

**2. `docs/STATE.md`, `docs/conventions.md` and `docs/changelog.md` deleted.** The installer
created all three. `docs/` here is hand-written HTML with `docs/index.html` as its table of
contents, and `docs/STATUS.html` already is the handoff that `STATE.md` would duplicate.
All three were empty templates — nothing was lost. The drafts, if you want them, are at the
end of this file. **Two loose ends follow from this**, and neither is fixed:

- `wp.sh accept` writes `docs/changelog.md` itself, in Python, with no config key for the
  path. The first accepted package will create it. (`.gantry/wp.sh:194`.)
- `scribe` is told to rewrite `docs/STATE.md` and to write `docs/decisions/YYYY-MM-DD-topic.md`
  one-pagers. This project's `docs/decisions/` holds numbered HTML ADRs. If Gantry is
  switched on, `scribe` needs retargeting at `docs/STATUS.html` or muzzling.

`docs/repo-index.md` **is** generated, and is the one Gantry file that lands under `docs/`
on disk. It is gitignored, machine-local and regenerated from git, so it is a build
artefact rather than a document; it is not committed and no docs page describes it.

**3. `gantry.config` written by hand.** The installer's detector reports
`unknown — no gate commands found` for a Gradle build, so it left every command empty. What
I set, and why:

| Key | Value | Why |
|---|---|---|
| `GANTRY_TEST_CMD` | the four-module gate plus `checkNoAndroidAll` | the gate `docs/STATUS.html` documents, verbatim |
| `GANTRY_TYPECHECK_CMD`, `LINT_CMD`, `BUILD_CMD` | empty | Kotlin has no separate typecheck step — the test tasks compile — and the documented gate has no build step. Empty commands are skipped. |
| `GANTRY_TEST_FILE_RE` | `(^\|/)src/(test\|androidTest)/` | **required.** Gantry's default matches `.test.ts`, `test_*.py`, `*_test.go` — no Kotlin file. Left alone, every Thread A run would void with `non-test-file-changed-in-tests`. Path-based, not suffix-based, because `src/test/` also holds specification helpers (`RiddenLap.kt`, `TrackGeometry.kt`, `SubframeBuilder.kt`). |
| `GANTRY_FORBIDDEN_RE` | `@Disabled\|@Ignore` | shorter than Gantry's default on purpose. `@Suppress(` is used in eight files, `assumeTrue` is how a fixture test reports "needs `git lfs pull`", and `TODO()` appears nowhere. Banning those would void honest work. |
| `GANTRY_PROTECTED` | fixtures, `tracks/*`, `tdb`, `scripts/*`, `.handoff/*`, the Gradle build files, `.gitattributes`, `.editorconfig` | `.handoff/protected-paths` translated into Gantry's globs, plus the Gradle files its defaults do not know (it knows `package.json`, `go.mod`, `Cargo.toml`, `Makefile` — not `*.gradle.kts`). |
| `GANTRY_INDEX_*` | `core format replay app`, `\.kt$`, entry regex for `Main.kt`/`MainActivity.kt` | the default is `src/` and JS/TS/Python/Go extensions |
| `GANTRY_DISPATCH_TIMEOUT` | 2400 | the gate alone is a full Gradle run over 847 tests; 1200 is not generous here |
| `GANTRY_STAGE_TESTS` | `human` | `AGENTS.md` rule 1 is "never create, edit, move or delete a test". The `balanced` preset has the executor write Thread A, which reverses it. `wp.sh` supports this as a first-class path: `start` says "tests=human: the user writes the '## Test files'". |
| `GANTRY_STAGE_ACCEPT` | `human` | you merge. `accept` then refuses without `--by-human`, and Claude is told to pass it only after your explicit yes. |

The JDK path is **not** in the config. `./gradlew` finds a JDK 17 on `PATH` or in
`JAVA_HOME`, and a machine-specific path in a committed file is the kind of constant this
project treats as a bug.

**4. Test paths removed from `GANTRY_PROTECTED` — and I only found this by running it.**
My first `GANTRY_PROTECTED` was `.handoff/protected-paths` translated straight across,
including `*Test.kt` and `*/test/*`. The first `verify ... tests` run voided:

```
  - protected-file-changed: core/src/test/kotlin/com/trackdaybuddy/core/GantryGateProbeTest.kt
```

The two systems freeze tests at different moments. `.handoff/` has Claude write the tests
*before* the executor sees the branch, so a test change is always a violation and the
protected list is the right place for it. In Gantry, Thread A **is** where tests are
written, on the same branch, and the protected check runs before the test-file check — so
protecting `*Test.kt` makes Thread A impossible. Gantry gets the same guarantee three other
ways: `TEST_FILE_RE` voids any test change during `impl`, the `wp/<WP>/tests` tag freezes
them, and `tests=human` keeps the executor out of them entirely. Fixtures stay protected;
they are reference data and no thread has business rewriting one.

**5. `.claude/settings.local.json` added to `.gitignore`.** It is untracked here only
because your *global* ignore file (`~/.config/git/ignore`) covers it. Gantry's gate treats
every untracked file as a change and `.claude/*` is protected, so on any clone without that
global rule **every single gate run would void** on a file nobody edited. Four words in
`.gitignore` closes it.

## What I ran, and what it printed

| Ran | Result |
|---|---|
| `tests/run.sh` in the Gantry clone | **51 passed, 0 failed** |
| `.gantry/wp.sh doctor` | **0 failed, 2 warnings.** Both expected: `gantry.config` not yet committed (it is now), and `core.hooksPath is not .gantry/githooks` (deliberate — deviation 1). It found `agy` at `/home/parth/.local/bin/agy`. |
| `.gantry/repo-index.sh` | wrote `docs/repo-index.md`, 347 lines, 240 Kotlin files, both entry points found |
| `wp.sh start` → `verify tests` → `approve-tests` → `accept-tests` → `verify impl`, on a throwaway `WP-000` | every step as documented; Thread A **pass** (exit 0), Thread B **pass** (exit 0, `test=pass`), and `next: the user decides; on their yes, accept --by-human` — so `accept=human` is in force |
| the same gate with a protected file and an out-of-scope file touched | **void** (exit 2), naming `protected-file-changed: tdb` and `non-test-file-changed-in-tests: .../LapDetector.kt` |
| `./gradlew :core:test :format:test :replay:test :app:testDebugUnitTest checkNoAndroidAll` | **BUILD SUCCESSFUL** |
| the same, `--rerun-tasks` | **BUILD SUCCESSFUL**, 42 actionable tasks: 42 executed |

Test counts, read out of the JUnit XML rather than the console, after the `--rerun-tasks`
run on this branch:

| | tests | failures | skipped |
|---|---|---|---|
| `:core` | 494 | 0 | 0 |
| `:app` | 154 | 0 | 0 |
| `:replay` | 111 | 0 | 0 |
| `:format` | 88 | 0 | 0 |
| **total** | **847** | **0** | **0** |

The baseline exactly. The install touches no Kotlin and no fixture.

`WP-000` was a probe, not work: a four-line `lapCountOrZero` in `:core` and two tests for
it. Its branch, its two tags and `.verify/` are deleted; `git status` on this branch is
clean and `git tag -l 'wp/*'` is empty. I did **not** run `wp.sh accept`: it would have
fast-forwarded into the trunk and created `docs/changelog.md`. I did **not** run
`wp.sh dispatch`: that runs `agy --dangerously-skip-permissions` unattended against this
repo, and Gantry's own README says to isolate it in a container or a throwaway machine
first. **So the executor leg is the one thing in the loop that has not been exercised
here.** Everything the gate decides has been.

## Ambiguous or conflicting in Gantry's docs

- **Nothing in the install instructions mentions existing git hooks.** `install.sh` sets
  `core.hooksPath` unconditionally. On any repo using git-lfs, Husky, or `pre-commit`, that
  silently retires every hook, and the only hint is a line in the README's appendix saying
  the path is per-clone. This is worth a guard in `install.sh` (refuse, or chain) rather
  than a note.
- **"Created only if missing" and "the contract is loaded by CLAUDE.md" contradict each
  other** on any project that already has a `CLAUDE.md`. The installer prints
  `kept CLAUDE.md` and moves on; nothing warns you that the orchestrator contract is now
  not loaded at all. A project could run `install.sh`, see nothing but green lines, and
  have an inert install.
- **`docs/` is hard-coded in five places** — `wp.sh` (changelog), `scribe.md` (STATE and
  decisions), `ORCHESTRATOR.md`, `repo-index.sh`, `opencode.base.json` — with no config key
  for any of them, while `GANTRY_INDEX_*`, `GANTRY_PROTECTED` and the gate commands are all
  configurable. A project whose `docs/` is not markdown has no supported way to redirect it.
- **The detector does not know Gradle, Maven or any JVM build**, and the README's claim
  "Any language, any stack" is true of the gate but not of the install: you get
  `unknown — no gate commands found` and fill in four keys by hand. `GANTRY_TEST_FILE_RE`
  is the sharp edge, because its default silently voids Thread A instead of failing loudly.
- **`doctor` says it checks the executor is "logged in"** (README, *First run*). It printed
  `ok executor antigravity: /home/parth/.local/bin/agy` — that is the binary found on PATH.
  I did not verify it checks a session, and I did not test a login.
- **The repo index's symbol column is empty for Kotlin.** Its extractor matches `export`,
  `def`, `func` and bare `class`; 96 of 240 rows got a symbol and almost all of those are
  `class FooTest`. Production Kotlin uses `internal class`, `data class`, `object` and
  top-level `fun`, all missed. Scouts get layout, line counts and entry points, not an API
  surface. `GANTRY_INDEX_EXT` lets you point it at `.kt`; nothing lets you teach it Kotlin.

## What I did not verify

- **No executor has been dispatched.** See above.
- **`checkNoAndroidAll` with Gantry's gate on a change that breaks it.** The gate ran it
  green; I never made it fail. Same for a red `test` check, so the `diagnoser` leg and the
  `fail` bundle are unexercised.
- **Nothing on a phone.** This install touches no app code.
- **CI.** `.github/workflows/ci.yml` is unchanged and still runs `scripts/guard-packet.sh`.
  Gantry adds no CI step and I added none. On a branch with no packet directory the guard
  skips, so CI should be unaffected — I did not push a branch to watch it.
- **Whether the six subagents behave on this repo.** They are on disk, unread by me beyond
  `scribe` and `packager`.

## Follow-ups, none of them done

1. **The decision above**: Gantry, `.handoff/`, or both with a rule. Everything else waits
   on it.
2. If Gantry: retarget or muzzle `scribe` (`docs/STATE.md`, `docs/decisions/*.md`), decide
   what `wp.sh accept` should do instead of writing `docs/changelog.md`, and decide whether
   `verify.sh` belongs in CI the way `guard-packet.sh` is.
3. A first real package, dispatched to `agy` **in a container**, to test the one leg this
   branch did not.
4. `docs/` and the Notion board say nothing about any of this. That is the documentation
   session's, not mine — I wrote nothing under `docs/`.

---

## Appendix: the three `docs/` files Gantry wanted, deleted from this branch

**Unreviewed drafts, not committed, and not documentation.** They are the installer's empty
templates as it wrote them, reproduced only so the decision above can be made without
re-running anything. `docs/` here is HTML and belongs to the documentation session; if any
of this is ever wanted, it needs rewriting as a page with a row in `docs/index.html`, by
that session and not by me.

`docs/STATE.md` — a handoff: *Updated*, *Where we are*, *Open work packages*, *Next steps*,
*Open questions for the user*, *Recent decisions*, under ~60 lines, rewritten (not appended)
by `scribe`. Its seeded body said only "Gantry installed. No work packages yet." and told
the reader to fill in `docs/conventions.md` and the project section of `CLAUDE.md`.
**`docs/STATUS.html` already does this job**, in more detail and with the product summary.

`docs/conventions.md` — code rules read by both Claude and the executor, with four empty
headings: *Stack*, *Layout*, *Rules*, *Tests*. **`AGENTS.md` and `CLAUDE.md` already carry
every line this would hold** — units in names, SI internally, `Metric.Known`/`Suppressed`,
no `android.*` in `:core`/`:format`, nothing hard-coded that could be derived.

`docs/changelog.md` — "Newest first. A few lines per entry. `wp.sh accept` appends one line
per package under 'Work packages'." **`git log` is this project's history**, and
`docs/STATUS.html` says so in as many words.
