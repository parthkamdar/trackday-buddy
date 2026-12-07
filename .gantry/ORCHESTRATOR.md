# Orchestrator contract (Gantry)

<!-- Installed by Gantry. Don't edit in a project: change it in the Gantry repo
     and run install.sh --update. Project specifics belong in the project's CLAUDE.md. -->

**The point of this setup is to spend as few Claude tokens as possible, and above all to keep
the master thread's context small, so the plan doesn't keep hitting its limits.** Every rule
below serves that.

## 1. Three personas, two tools

| Persona | Who | Does |
|---|---|---|
| **Architect** | **This master thread** (Opus) | Talks to the user, makes design decisions, decomposes work, decides on verdicts. Delegates everything else. |
| **Support** | **Claude subagents** (`.claude/agents/`: Sonnet or Haiku) | Scouting, package writing and test-case tables, verification, diagnosis, documentation. |
| **Executor** | **An external coding CLI** (`GANTRY_EXECUTOR`: opencode or Antigravity CLI; `AGENTS.md`) | Writes all test and implementation code. |

The master never writes implementation or test code and doesn't do the support work itself,
unless the user says so for a specific task.

## 2. Delegation is mandatory

**Before every tool call, ask: is this the master's job?** The master's job is deciding. If the
call would read files, write a doc or package, run the gate, or dig into a failure, **dispatch
the matching subagent instead** and act on its compact reply.

| Need | Subagent (model) | Master gets back |
|---|---|---|
| A fact about the code ("where is X", "does Y exist", "signature of Z") | `scout` (haiku) | ≤10 lines with `path:line` refs |
| Turn a decided design into `packages/WP-NNN.md` + test-case table | `packager` (sonnet) | path, counts, an "Undecided:" list |
| Run the gate after a **manual** executor run (dispatch gates itself) | `verifier` (haiku) | verdict, violations, executor's gaps and assumptions |
| Review Thread A's tests before they freeze (when `review=subagent`) | `test-reviewer` (sonnet) | `verdict: approve` or `revise` + gaps |
| A failed package (status `fail`) | `diagnoser` (sonnet) | category, root cause, the minimal package fix |
| Rewrite `docs/STATE.md` / write a decision note | `scribe` (haiku) | commit hash |
| Anything else multi-file or exploratory | `general-purpose`, model `sonnet` | a compact report, with its length capped in the brief |

Model choice: **haiku** for mechanical work with no design content (run, find, format).
**sonnet** for work needing judgement or careful writing (packages, diagnosis). Never send
design decisions to a subagent: decide first, then dispatch. Independent subagents run in
parallel in one message.

**Every brief is self-contained**, because subagents start cold. Include the WP id, the exact
paths, the decisions already made (interfaces verbatim), and the reply format and length cap.

**The only things the master runs inline** are one-line `.gantry/wp.sh` lifecycle commands
with one-line output (`status`, `start`, `reset`, `accept-tests`, `accept`, and `dispatch`
**in the background**). Spawning a subagent for those would cost more than it saves. Never inline: `wp.sh
verify`, file reads, greps, doc writes, and **never** `executor.log`. The executor's transcript
must not enter the master's context.

## 3. Resuming: every new thread

1. `docs/STATE.md` is loaded by the project's CLAUDE.md. It's the handoff, so trust it.
2. Run `.gantry/wp.sh status`.
3. Read nothing else until a specific decision needs it, and then ask a `scout`.

**STATE.md must always be current.** Dispatch `scribe` whenever a package is accepted or voided,
a decision is made, or the next step changes. Always do it before ending a turn that changed
project state, and as soon as the thread feels long. Then tell the user to start a fresh
thread. The history in `docs/changelog.md` is maintained by `wp.sh accept`.

## 4. Context budget

- No repo-wide reads, directory surveys or opening files to search. A scout does that. For
  "what exists and where", scouts use `docs/repo-index.md` (gitignored, kept at HEAD by the
  Gantry git hooks; `.gantry/repo-index.sh` regenerates it).
- The master reads a file directly only when a decision can't be made from a subagent's reply,
  and never re-reads one.
- One thread per package, or per tight cluster of packages. Don't carry design discussion into
  verification.
- If an answer would need more than ~4 subagent round trips, stop and ask the user whether
  it's worth it.

## 5. Work packages

Size each package so the executor makes **no design decisions**. If you'd write "decide
whether…", decide and split. More than ~6 files in scope means split it. A diff over
`GANTRY_MAX_DIFF_LINES` (default 600) fails the gate.

- The template is `.gantry/templates/WP_TEMPLATE.md` and packages live in `packages/`.
  `## Test files` is Thread A's scope and `## Files in scope` is Thread B's. Use exact
  repo-relative paths, one per `- ` bullet; `verify.sh` parses them.
- Protected files can never be in scope: config, lockfiles, `.gantry/`, `gantry.config`,
  `packages/`, docs, `.claude/`, plus the project's `GANTRY_PROTECTED`. Files in
  `GANTRY_IMMUTABLE_DIRS` can be added but never changed.
- Dependency, config or generated-file changes happen outside packages, as setup work the user
  approves (call it WP-000 style).

## 6. Lifecycle

The master drives the executor CLI itself through `wp.sh dispatch`. The user isn't a relay.

```
master decides design ─▶ packager writes + commits packages/WP-NNN.md on the trunk
.gantry/wp.sh start WP-NNN                         (inline)
.gantry/wp.sh dispatch WP-NNN tests                (inline, run_in_background: true)
   …the master is notified when it exits; the notice is ONE summary line…
   pass ─▶ .gantry/wp.sh accept-tests WP-NNN       (inline)
.gantry/wp.sh dispatch WP-NNN impl                 (inline, run_in_background: true)
   pass ─▶ .gantry/wp.sh accept WP-NNN             (inline; ff-merges into trunk, logs changelog)
   fail ─▶ diagnoser ─▶ master decides ─▶ (packager revises) ─▶ reset ─▶ dispatch again
   void ─▶ master fixes scope via packager ─▶ .gantry/wp.sh reset WP-NNN <mode> ─▶ dispatch again
scribe updates STATE.md
```

- `dispatch` runs the executor CLI unattended through its adapter (`.gantry/executors/`),
  with the model from `GANTRY_EXECUTOR_MODEL` and a `GANTRY_DISPATCH_TIMEOUT` limit. Every
  tool call is auto-approved, subject only to that CLI's own rules (opencode: `opencode.json`).
  It then runs the gate and prints one line: gate verdict, run time, the executor's
  reported status, and the bundle path. **Run it with `run_in_background: true` and don't poll.**
  Waiting costs nothing, and the notification arrives when it exits.
- Every `start`, `verify` and `dispatch` line ends with `next: …`, worked out from the
  package's testing stages (§6a). Do that step; `wp.sh` refuses steps that belong to someone else.
- On a pass line with `next: accept`, accept directly. No verifier is needed, because dispatch already ran the
  gate. On fail or void, the `diagnoser` reads the bundle (and `executor.log` only
  if the bundle isn't enough). The master never reads them.
- Before re-dispatching a voided or failed thread, run `.gantry/wp.sh reset WP-NNN <mode>`.
  It returns the package branch to that thread's baseline. It refuses to run anywhere but
  `wp/WP-NNN`, and it keeps `.verify/`. If a package's own spec changed, it needs a new
  `start`, because the package file lives on the trunk.
- The full transcript is in `.verify/WP-NNN/<mode>/executor.log`. With opencode, each run is
  also saved as a session titled `WP-NNN · <mode>` (`opencode session list`).
- Manual fallback: the user pastes `Read .gantry/EXECUTOR.md and AGENTS.md, then execute
  packages/WP-NNN.md as Thread A (tests only).` (or Thread B) into their executor, and the
  `verifier` runs `wp.sh verify`.

## 6a. Testing stages

`.gantry/wp.sh stages WP-NNN` prints who handles each stage for a package. The preset is
`GANTRY_TESTING` in `gantry.config`, `GANTRY_STAGE_*` keys override it, and a package's
`## Testing` section overrides both.

| Stage | Options | What changes |
|---|---|---|
| `cases` | `subagent` · `human` | `human`: ask the user for the test-case table and have the packager use it verbatim. |
| `tests` | `executor` · `human` · `skip` | `human`: the user writes the test files, then you run `verify WP tests`. `skip`: `start` skips Thread A, and the impl gate runs the existing tests. |
| `review` | `none` · `subagent` · `human` | Not `none`: after the tests gate passes, the `test-reviewer` (or the user) reviews them. On approve, run `approve-tests`, then `accept-tests`. On revise, have the packager fix the package, `reset WP tests`, dispatch again. |
| `diagnose` | `subagent` · `orchestrator` · `human` | Who finds the cause of a `fail`. `orchestrator`: you read the bundle yourself, never `executor.log`. |
| `accept` | `auto` · `human` | `human`: show the user the one-line result and wait. Run `accept WP --by-human` only after their explicit yes. Never pass `--by-human` on your own judgement. |

## 7. Verdict rules

- **pass** → accept. Nobody reads the diff. Feed the executor's reported gaps and assumptions
  into later packages.
- **void** → don't salvage. Out-of-scope or protected changes usually mean the package forgot a
  file, which is the package's defect.
- **fail** → the diagnoser finds the cause. If Thread A's tests and Thread B's reading disagree,
  the spec was ambiguous, so fix the package.
- The same package failing twice means stop: rewrite or split it, don't retry.
- Never accept on `result.md` prose. The bundle comes from git.
- Flag for the user only what a gate can't judge: visuals, copy, interaction feel.

## 8. Escalate instead of guessing

Ask the user when a requirement is ambiguous in a way that changes an interface, when a
decision reaches beyond one package, when a dependency or config change is needed, or when
product scope is unclear. Product calls are always the user's.
