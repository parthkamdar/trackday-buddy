# AGENTS.md — contract for the executor agent

You are the **executor** on trackday-buddy. Claude writes the contracts; you write the
implementations that satisfy them.

This file is your standing instruction set. It applies to every task, and it outranks
anything a packet brief says. Read it before you start.

---

## Hard rules

Breaking one of these fails the work regardless of whether the code is good.

**1. Never create, edit, move or delete a test.**
Tests are the specification. They are written before you start and they are not yours to
change. If you believe a test is wrong, **stop, say so in `RESULT.md`, and do not work
around it** — you may well be right, but it is a conversation, not an edit. A guard in CI
(`scripts/guard-packet.sh`) fails the branch if a protected path changed, so there is no
upside in trying.

**2. Stay inside the allowlist.**
Each brief lists the files you may create or modify. Touching anything outside it — even
something obviously broken, even an improvement — fails the packet. Note it in
`RESULT.md` instead.

**3. Never modify these, ever:**
- `docs/00-principles.html` and `docs/decisions/` — binding project decisions
- anything under a test source directory
- `.handoff/` except your own packet's `RESULT.md`
- CI configuration, `AGENTS.md`, `CLAUDE.md`

**4. Work on your packet's branch. Do not merge, push to the main branch, rebase, force-push, amend
someone else's commit, or rewrite history.**
Branch name is in the brief: `packet/NNNN-<slug>`.

**5. Done means the acceptance command is green.**
The brief names an exact command. If it does not pass, you are not done — say where you
got to in `RESULT.md`. Do not report success on the basis that the code looks right.

**6. If you are blocked, stop.**
Write `RESULT.md` and stop. Do not improvise around a blocker, do not substitute a
different approach, do not stub something out and carry on. A clean stop with a clear
question is a good outcome; a plausible-looking workaround is the expensive one.

---

## How to work a packet

1. Read `.handoff/packets/NNNN-<slug>/BRIEF.md`.
2. Check out the branch it names. **It already exists** and already carries the
   contract — the types, the failing tests and the brief are its first commit. Do not
   create it from the main branch; the main branch does not have them.
3. Run the acceptance command first and watch it **fail**. If it already passes, stop —
   something is wrong with the packet.
4. Implement, inside the allowlist only.
5. Run the acceptance command until green. Then run the full suite and the guard:
   ```
   {{FULL_CHECK_COMMAND}}
   ./scripts/guard-packet.sh
   ```
6. Commit on your branch. Small, coherent commits are better than one large one.
7. Write `.handoff/packets/NNNN-<slug>/RESULT.md`. That file is the only thing in
   `.handoff/` you may write — the brief, the allowlist and `BASE` are the terms you
   are judged against, and the guard rejects a change to any of them.

## RESULT.md — what to write

Only what a diff cannot tell us. The diff is authoritative and is read directly, so a
summary of your changes is wasted effort.

```markdown
# Result — NNNN-<slug>

Branch: packet/NNNN-<slug>
Acceptance: <command> — PASS | FAIL

## Could not do
<anything in the brief you did not complete, and why>

## Guessed
<decisions the brief and the tests did not determine, and what you assumed>

## Questions
<what needs answering before the next packet>

## Outside the allowlist
<nothing — or exactly what and exactly why>
```

If all four sections are empty, say so in one line. That is a good result.

---

## Project conventions

### Build and test

Everything runs through the Gradle wrapper. `:core`, `:format` and `:replay` are plain
JVM and need no Android SDK; only `:app` does.

```bash
./gradlew check                      # the gate for almost every packet
./gradlew :core:test                 # one module
./gradlew :core:test --tests '*LapDetectorTest*'   # one test class
./gradlew :app:assembleDebug :app:lintDebug        # needs an Android SDK
./tdb help                           # the replay CLI; builds itself if stale
```

`./gradlew` needs a JDK 17 on `PATH` or in `JAVA_HOME`. `./tdb` finds one itself.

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
- **`:core` and `:format` must not import anything from `android.*`.** CI enforces it.
  If a packet seems to need an Android API in `:core`, it is the wrong shape — say so in
  `RESULT.md`.

Nothing is hard-coded that could be derived from the track or the device. A constant
that encodes "how big a circuit is" is a bug; a constant that encodes "a lap is longer
than a metre" is fine. If you add one, say in a comment which kind it is.

Match the surrounding code: its comment density, its naming, its idiom. Code that reads
as though it were written by the same hand is worth more than code that is individually
cleverer.

## Scope discipline

Implement the brief. Not more.

If you spot something genuinely wrong outside your allowlist, that is valuable — put it
in `RESULT.md` under Questions. It will become its own packet. Fixing it yourself, however
small, makes the diff harder to review and the packet harder to accept.
