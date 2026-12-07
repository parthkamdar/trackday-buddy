# Gantry feedback — from trackday-buddy

First project to run Gantry 2.0.0 (`v2.0.0`, `b0fc022`). Installed 2026-12-06, switched
on 2026-12-07. This file is written **to be carried upstream into the gantry repo**; it
is not project documentation. Running issues go in [gantry-log.md](gantry-log.md).

Everything below was verified by reading `.gantry/` or by running a command, not inferred.
Where a claim rests on someone else's note rather than my own check, it says so.

**Language-agnostic lens.** This project is Gradle/Kotlin/Android. Every defect below is
written as the general case, because most of them are not about Kotlin — they are about
Gantry assuming one language's conventions, or trusting something the graded party can
write.

---

## 1. Defects, ranked

### D1 — `accept` merges on a cached verdict the executor can write

`wp.sh accept` does exactly one thing before it ff-merges into the trunk:

```bash
grep -q '"status": "pass"' ".verify/$WP/impl/verify-output.json" || die "impl gate has not passed"
```

It does not re-run the gate and does not check that the tree still matches what the gate
judged. And `.verify/` is invisible twice over: it is in `.gitignore`, **and**
`verify.sh` explicitly filters `^\.verify/` out of its changed-file list. `dispatch`
auto-approves every executor tool call.

So an executor that writes `{"status": "pass"}` into that one file is merged into the
trunk with the gate never having run. The verdict file is writable by the party being
graded and excluded from the integrity check that would notice.

This is the whole premise of the harness — "trust a green gate instead of reading the
diff" — resting on a file the executor can forge.

**Fix:** `accept` re-runs `verify` itself. On a warm cache that is seconds. Second-best:
record a tree hash in `verify-output.json` and have `accept` require it to match.

### D2 — gitignored files escape every integrity check

`verify.sh` builds its changed-file list from:

```bash
git diff --name-only "$BASELINE"
git ls-files --others --exclude-standard
```

Neither reports an ignored file. The protected-path loop iterates over that list only, so
**a path in `GANTRY_PROTECTED` that is also gitignored is not protected at all.**

Demonstrated here with a file that exists on disk right now:

```
docs/repo-index.md      gitignored, present, 12,942 bytes
git ls-files --others --exclude-standard | grep repo-index   →  0
git diff --name-only HEAD      | grep repo-index             →  0
```

This matters most for secrets, which are gitignored *by definition*. This project lists
`.mapbox-token` and `local.properties` in `GANTRY_PROTECTED`; both are gitignored; neither
is actually protected. Every language has this shape — `.env`, `credentials.json`,
`local.settings.json`, `secrets.yml`.

**Fix:** hash every `GANTRY_PROTECTED` entry that `git check-ignore` matches, before and
after dispatch, and report a change as a violation. The glob list is already there; it
just needs checking by a means other than `git diff`.

### D3 — a `pass` does not mean the tests ran

`verify.sh` runs the gate in the **working tree**, with whatever incremental build state
is on disk. Ran twice here with nothing changed in between:

```
> Task :core:test UP-TO-DATE
> Task :format:test UP-TO-DATE
> Task :replay:test UP-TO-DATE
> Task :app:testDebugUnitTest UP-TO-DATE
BUILD SUCCESSFUL in 2s
```

Exit 0, verdict `pass`, zero tests executed. Any build tool with up-to-date checks does
this — Gradle, Bazel, `make`, `pytest` with a cache plugin, `turbo`, `nx`.

Worse, it means the verdict depends on state that is neither committed nor recorded: a
stale configuration cache, a previous branch's build outputs, a generated file nobody
declared as an input. This project has already been bitten by exactly that class of bug
in a different context (a stale `git describe` served from Gradle's configuration cache
produced three recordings stamped with a commit that could not have built them).

**Fix:** run the impl gate in a clean `git worktree`, or expose
`GANTRY_GATE_CLEAN_BUILD=1` that does. At minimum, record in `verify-output.json` how
many tests actually executed, so `pass` with zero executions is visible.

### D4 — zero tests is a pass

Related to D3 but independent. Nothing in `verify.sh` asserts that the test command
executed any tests, or that none were skipped. A test runner that collects nothing exits
0 in most languages: `pytest` with no matching files, `go test ./...` on a tree with no
tests, `jest --passWithNoTests`, Gradle with a filter that matches nothing.

Here, 17 test files call `assumeTrue` to skip themselves when a fixture is absent — which
is the honest behaviour, and which Gantry's `GANTRY_FORBIDDEN_RE` default would have
banned. So a run with the fixtures missing is green with the accuracy tests not run.

**Fix:** parse the runner's own count where a project declares how
(`GANTRY_TEST_COUNT_CMD`, or a results-file glob), and fail when executed is 0 or skipped
is above a configured ceiling. Language-agnostic because it is the project that says how
to count.

### D5 — language defaults that silently match nothing

`GANTRY_TEST_FILE_RE` defaults to:

```
(\.(test|spec)\.[cm]?[jt]sx?$|(^|/)__tests__/|(^|/)test_[^/]*\.py$|_test\.(py|go)$)
```

JS/TS, Python and Go. A Kotlin/Java/JVM test is `FooTest.kt` under `src/test/` and matches
none of it. Same for C#, Ruby, Rust, Swift, PHP.

The failure mode is the problem, not the omission. In `tests` mode `verify.sh` voids any
file that does **not** match this regex. A default that matches nothing therefore **voids
every Thread A run** on an unsupported language — and the message is `non-test-file-changed-in-tests`,
which reads as a scope violation by the executor rather than a misconfiguration.

**Fix:** ship no default. Refuse to run with exit 3 and "set `GANTRY_TEST_FILE_RE`" if it
is unset. A wrong default that blames the executor costs more than a required setting.
Same argument for `GANTRY_FORBIDDEN_RE`, which this project had to replace wholesale
because the default banned three established idioms here (`@Suppress(`, `TODO()`,
`assumeTrue`).

### D6 — `GANTRY_PROTECTED` cannot express a path containing a space

```bash
set -f
for pat in $PROTECTED; do
  case "$f" in $pat) set +f; return 0 ;; esac
done
```

Word-split on whitespace. A directory named `Project docs` splits into two broken
patterns and is silently unprotected — no error, just no protection.

This project hit it directly: the chosen name for a protected documentation folder was
`Project docs`, and it had to become `handbook` for this reason alone. On Windows and
macOS projects this is not an edge case (`Application Support`, `My Documents`,
`Assets.xcassets` is fine but `Supporting Files` is not).

**Fix:** newline-separated, or a `GANTRY_PROTECTED_FILE` pointing at one-glob-per-line.
Either way, validate at startup and exit 3 on a pattern containing a space.

### D7 — `docs/` is hard-coded, and collides with projects that own it

Three places assume Gantry owns `docs/`:

| Where | Writes |
|---|---|
| `verify.sh` `BASE_PROTECTED` | protects `docs/*` unconditionally |
| `wp.sh accept` | creates and commits `docs/changelog.md` |
| `agents/scribe.md` | rewrites `docs/STATE.md`, offers `docs/decisions/*.md` |
| `templates/` | `STATE.md`, `conventions.md`, `changelog.md`, all under `docs/` |

None is configurable. This project already owned `docs/` with a rule that everything in it
is hand-written HTML, which forced a choice between deleting the `scribe` agent or
breaking the rule — the install chose to delete `scribe`, which then left
`ORCHESTRATOR.md` §2/§3/§6 instructing sessions to dispatch an agent that did not exist.
Resolved here by giving `docs/` to Gantry and moving 48 pages to `handbook/`, which is a
fine outcome but should not have been the only one available.

**Fix:** `GANTRY_DOCS_DIR` (default `docs`), used by all four. Projects with an existing
`docs/` then set it to `.gantry/state` or anything else and nothing moves.

### D8 — nothing can be enforced server-side

`wp.sh` contains **zero `git push` calls**. `start` cuts `wp/<WP>` locally; `accept`
ff-merges into the trunk, deletes the branch, deletes both baseline tags. The baseline
tags that `verify.sh` reads from — the thing that makes the config and the package
unforgeable — never leave the machine, and are destroyed on accept.

So the harness is entirely local by construction, and no CI system can re-check a package.
The first server-side check any project gets is on the trunk, after the merge. For a
harness whose stated principle is "enforced, not asked for", that is the structural gap:
every integrity guarantee is enforced on the same machine as, and by the same process
that invoked, the agent being graded.

**Fix:** either an opt-in `GANTRY_PUSH_PACKAGES=1` that pushes the branch and tags so CI
can run `verify.sh` against them, or a documented `gantry ci` entry point that re-derives
scope from the package file on the trunk and checks the merge commit. The second needs no
tags and no workflow change, and is probably the right default.

### D9 — the gate is one command, so a project with several kinds of check must choose

`GANTRY_TYPECHECK_CMD`, `LINT_CMD`, `TEST_CMD`, `BUILD_CMD` is a four-slot model drawn
from the JS world. It does not fit a project whose checks do not divide that way, and
there is no fifth slot.

Concretely here: the project's real gate is four test tasks plus a structural guard, and
that went in `GANTRY_TEST_CMD`. Android lint — which in this repo is the only check that
catches an API-level call that compiles fine and throws `NoSuchMethodError` on the actual
device — had nowhere natural to go and was left out, so for a day the gate that decided
whether a package merged did not look for the single most expensive bug class in the
project. Same for a CLI smoke test that is a shell script rather than a build task.

**Fix:** `GANTRY_CHECKS` as an ordered list of `name:command` pairs, with the four
existing keys kept as sugar. The review bundle already prints per-check status; it just
needs to stop being a fixed four.

### D10 — `tests` mode assumes tests need no non-test files

In `tests` mode any file that is not a test file voids the run. That forbids adding a
fixture, a factory, a golden file or a test helper in the same thread that adds the test
needing it. This project worked around it by defining `GANTRY_TEST_FILE_RE` as a *path*
pattern (`(^|/)src/(test|androidTest)/`) rather than a filename pattern, so helpers under
the test root count as tests. That works and is worth documenting as the recommended
idiom — but it is a workaround, and it means the regex now serves two purposes that pull
in opposite directions (what Thread A may write, and what Thread B may not touch).

**Fix:** separate the two: `GANTRY_TEST_SCOPE_RE` (what Thread A may write) and
`GANTRY_TEST_FROZEN_RE` (what Thread B may not change). They are the same by default.

---

## 2. What works, and should not be changed

Specific, so it is clear what not to break while fixing the above.

- **Reading `gantry.config` and the package file from the baseline tag, not the working
  tree.** This is the single best idea in the harness. The graded party cannot widen its
  own scope or soften its own gate. Keep it, and extend it — D1 is exactly this idea not
  being applied to the verdict.
- **The review bundle as the orchestrator's only input.** `review-bundle.md` plus a
  one-line dispatch result keeps the master thread's context genuinely small, which is the
  stated point of the whole design and it delivers. The explicit "All gates green. Accept.
  Do not read the diff." is the right instruction and worth keeping that blunt.
- **`files changed (from git, not self-reported)`.** The parenthetical is doing real work.
  Keep the wording.
- **The stage matrix** (`cases`/`tests`/`review`/`diagnose`/`accept` × who). The right
  axis to make configurable, and `tests=human accept=human` expressed this project's
  pre-existing rules exactly. `wp.sh stages` printing who owns each step is well judged.
- **`GANTRY_MAX_DIFF_LINES` with "split the package" in the message.** Treats an oversized
  diff as a packaging defect rather than an executor defect, which is correct and is the
  harder call to get right.
- **Voiding rather than failing on out-of-scope changes, and "don't salvage".** Correct,
  and the explanation that a void usually means the package forgot a file is the kind of
  thing that stops an orchestrator wasting a turn.
- **Tags as baselines rather than commits on a long-lived branch.** Lets the contract live
  on the package branch instead of leaving the trunk red. Right call.

---

## 3. Documentation gaps found by using it

- `ORCHESTRATOR.md` §2/§6 dispatch `scribe`, §3 says `docs/STATE.md` "is loaded by the
  project's CLAUDE.md. It's the handoff, so trust it." Neither is true until the project
  does something Gantry never asks it to do: the install does not add the import, and
  nothing creates `STATE.md`. A fresh thread following §3 trusts a file that does not
  exist. Either have `install.sh` write a stub and the import, or soften §3 to "if
  present".
- Nothing tells a project **where its own rules go** so they survive `install --update`.
  The answer turns out to be `gantry.config` + `AGENTS.md` + the project's `CLAUDE.md`,
  with `.gantry/` strictly off-limits — but that has to be worked out rather than read.
  Worth a short "extending Gantry" section naming `AGENTS.md` as the project's override
  layer for code rules and `gantry.config` for everything mechanical.
- `install.sh` ships templates for `docs/STATE.md`, `docs/conventions.md` and
  `docs/changelog.md` without saying they are optional, so a project that must not have
  them has no documented way to decline.

---

## 4. Project rules a language-agnostic harness has to carry

This is the second thing using Gantry made visible, and it is not a defect list — it is a
missing layer. A project's rules divide into three kinds, and Gantry has a home for only
one of them.

| This project's rule | Kind | Where it lives | Gantry support |
|---|---|---|---|
| The executor never creates, edits or deletes a test | mechanical | `GANTRY_STAGE_TESTS="human"` + the frozen-test check | **good** — expressed exactly |
| Parth merges; no agent does | mechanical | `GANTRY_STAGE_ACCEPT="human"` | **good** |
| `:core` and `:format` must never import `android.*` | mechanical | a task inside `GANTRY_TEST_CMD` | **good** — it is just a command |
| Fixtures are reference data and no thread may rewrite one | mechanical | `GANTRY_PROTECTED` | **good** |
| Secrets are never committed and never appear in a command line | mechanical | `GANTRY_PROTECTED` | **broken** — D2: they are gitignored, so the protection silently does nothing |
| Accuracy claims are tests over committed fixtures | mechanical | the gate | **weak** — D4: a run that skips them all is green |
| Units live in every identifier (`speedMps`, not `speed`) | code convention | `AGENTS.md`, prose | **by accident** — see below |
| A metric is `Known(value, uncertainty)` or `Suppressed(reason)`, never a nullable double | code convention | `AGENTS.md`, prose | **by accident** |
| Nothing is hard-coded that could be derived from the track or the device | code convention | `AGENTS.md`, prose | **by accident** |
| All engineering documentation is hand-written HTML in one folder | project structure | `CLAUDE.md` + `GANTRY_PROTECTED` | **fought** — D7 |
| ADRs are numbered HTML, never dated markdown | project structure | `CLAUDE.md` | **fought** — `scribe`'s brief offers the opposite |
| No live UI; the phone rides in a pocket | product | `CLAUDE.md` principles | **correctly none** — not the harness's business |

Three conclusions.

**1. The mechanical layer is well designed.** Commands, globs, regexes and stages in
`gantry.config`, read from the baseline tag. Nothing to change but the specific defects
above. This is the part to be proud of.

**2. The code-convention layer works, but only by convention.** It lives in `AGENTS.md`,
and the reason that holds is that this project's `AGENTS.md` says so in its own second
paragraph — *"where the two disagree, `.gantry/EXECUTOR.md` wins on process and this file
wins on the code."* Nothing in Gantry establishes that. `EXECUTOR.md` does not mention
`AGENTS.md` as an override layer, and `install.sh` ships an `AGENTS.md` template without
saying that is what it is for. A project that does not work this out ends up putting code
conventions in `.gantry/EXECUTOR.md`, where `install --update` erases them.

> **Recommendation.** Name it in the contract. One paragraph in `EXECUTOR.md`: project
> code rules live in the project's `AGENTS.md`, that file wins on code, `.gantry/` wins on
> process, and `.gantry/` is never to be edited by a project. Then make the
> `AGENTS.md` template a skeleton with those headings empty, so filling them in is the
> obvious move.

**3. Nothing distinguishes a rule the gate enforces from a rule that is only prose.**
This is the gap worth closing, and it is the same principle this project runs on — a rule
that exists only in prose will be broken silently. An orchestrator reading
`gantry.config` today cannot tell which project invariants are machine-checked. A
`GANTRY_INVARIANTS` list — rule, the command that proves it, or `prose` where there is
none — would make the unenforced ones visible instead of implicit, and would cost nothing
in a language-agnostic design because the project supplies both halves.

---

## 5. Summary table

| # | Defect | Severity | Language-agnostic | Fix lives in |
|---|---|---|---|---|
| D1 | `accept` trusts a verdict file the executor can write | **critical** | yes | `wp.sh` |
| D2 | gitignored protected paths are unprotected | **high** | yes | `verify.sh` |
| D3 | gate runs in a dirty tree; cached pass possible | high | yes | `verify.sh` |
| D4 | zero executed tests is a pass | high | yes | `verify.sh` |
| D5 | defaults that match nothing void honest work | high | yes | `verify.sh` |
| D6 | protected globs cannot contain a space | medium | yes | `verify.sh` |
| D7 | `docs/` hard-coded in four places | medium | yes | all |
| D8 | nothing enforceable server-side | medium | yes | `wp.sh` + docs |
| D9 | four fixed check slots | medium | yes | `verify.sh` |
| D10 | `tests` mode forbids test helpers | low | yes | `verify.sh` |

D1 and D2 are the two where the harness currently claims a guarantee it does not provide.
Everything else is a sharp edge.
