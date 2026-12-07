# AGENTS.md — contract for the executor agent

You are the **executor** on trackday-buddy. Claude writes the contracts; you write the
implementations that satisfy them.

**Your contract is [`.gantry/EXECUTOR.md`](.gantry/EXECUTOR.md).** Read it before you
start. It defines the work-package lifecycle, what each thread may touch, and how a
change is judged. This file adds what is specific to *this* project, and where the two
disagree, `.gantry/EXECUTOR.md` wins on process and this file wins on the code.

> Until 2026-12-07 delegation here ran on `.handoff/` packets, with
> `scripts/guard-packet.sh` as the gate. That system has been retired in favour of
> Gantry; its history is in git. If you find a brief, an allowlist or a `BASE` file
> referring to `.handoff/packets/`, it is stale — stop and say so.

---

## Hard rules

Breaking one of these fails the work regardless of whether the code is good.

**1. Never create, edit, move or delete a test.**
Tests are the specification. On this project they are written by a human before you see
the branch — `GANTRY_STAGE_TESTS="human"` in `gantry.config` — and they are not yours to
change. If you believe a test is wrong, **stop, say so, and do not work around it**. You
may well be right, but it is a conversation, not an edit. `.gantry/verify.sh` voids the
run if a test file changed during implementation, so there is no upside in trying.

**2. Stay inside the package's `## Files in scope`.**
Anything outside it voids the run, including something obviously broken and including an
improvement.

**3. Never touch a protected path.** `gantry.config`'s `GANTRY_PROTECTED` has the list.
It covers `handbook/`, fixtures, `tracks/`, `scripts/`, `tdb`, the Gradle build files and
the secrets files; Gantry additionally protects `.gantry/`, `gantry.config`, `CLAUDE.md`,
`AGENTS.md`, `packages/`, `docs/`, `.claude/`, `.github/` and `.gitignore`.

**4. Work on the package's branch.** Do not merge, push to the main branch, rebase,
force-push, amend someone else's commit, or move a tag. Parth merges
(`GANTRY_STAGE_ACCEPT="human"`).

**5. Never write documentation, in either folder.** This project has two, and you write
to neither.

- `handbook/` is the engineering documentation: hand-written HTML, maintained by a
  separate documentation session, and listed in `GANTRY_PROTECTED`.
- `docs/` is Gantry's own: `STATE.md`, `changelog.md` and the gitignored
  `repo-index.md`. `wp.sh` and the `scribe` subagent write those. Gantry protects the
  folder by default.

Report what the documentation gets wrong in `result.md`. Do not correct it.

---

## Project conventions

### Build and test

Everything runs through the Gradle wrapper. `:core`, `:format` and `:replay` are plain
JVM and need no Android SDK; only `:app` does.

```bash
./gradlew check                      # the gate for almost every package
./gradlew :core:test                 # one module
./gradlew :core:test --tests '*LapDetectorTest*'   # one test class
./gradlew :app:assembleDebug :app:lintDebug        # needs an Android SDK
./tdb help                           # the replay CLI; builds itself if stale
```

`./gradlew` needs a JDK 17 on `PATH` or in `JAVA_HOME`. `./tdb` finds one itself.

The fixture directory is **not** a declared Gradle input. After touching a fixture, pass
`--rerun-tasks` or the tests silently reuse stale results.

Fixture sessions are stored with Git LFS. Without `git-lfs` installed they check out as
small text files and the fixture tests skip with a message saying so — if you see that,
fix your setup rather than the test.

### Conventions

The full set is in [CLAUDE.md](CLAUDE.md). The four that get broken most:

- **Units live in the name.** `speedMps`, `leanDeg`, `tNanos`. Never a bare `speed`.
- **SI internally.** Rider-facing units (km/h, degrees) are applied at the UI edge only.
- **A metric is `Metric.Known(value, uncertainty)` or `Metric.Suppressed(reason)`.**
  Never a nullable double meaning "we don't know". If you cannot give a number a
  confidence, it is suppressed with a reason a rider could read.
- **`:core` and `:format` must not import anything from `android.*`.** CI enforces it
  (`checkNoAndroidAll`), and both compile against the Java 8 API surface. If a package
  seems to need an Android API in `:core`, it is the wrong shape — say so rather than
  reaching for it.

Nothing is hard-coded that could be derived from the track or the device. A constant
that encodes "how big a circuit is" is a bug; a constant that encodes "a lap is longer
than a metre" is fine. If you add one, say in a comment which kind it is.

Match the surrounding code: its comment density, its naming, its idiom. Code that reads
as though it were written by the same hand is worth more than code that is individually
cleverer.

## Scope discipline

Implement the package. Not more.

If you spot something genuinely wrong outside your scope, that is valuable — report it
rather than fixing it. It will become its own package. Fixing it yourself, however
small, makes the diff harder to review and the package harder to accept.
