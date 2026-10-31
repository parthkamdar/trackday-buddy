# 12 — Working agreement (Ubuntu ⇄ macOS)

The project moves between two machines and the work happens in local Claude Code
sessions that do not share memory. Everything needed to resume must therefore be **in
the repo**, not in a conversation.

---

## 1. The rule

> Any work session must be resumable by someone — or some agent — who has only the repo
> and no memory of the previous session.

Three artefacts carry that load:

| File | Answers | Updated |
|---|---|---|
| `CLAUDE.md` | "what is this project, what are the rules" | rarely, when principles or architecture change |
| `docs/STATUS.md` | "where are we right now, what is next, what is half-finished" | **every work session, always** |
| `docs/decisions/NNNN-*.md` | "why is it like this" | when a decision is made that someone would otherwise re-litigate |
| `docs/16-what-we-measured.md` | "what do we actually know about the device, the rides, the receiver" | when something is measured |

`STATUS.md` is the handoff. If only one thing is updated at the end of a session, it is
this one.

---

## 2. `docs/STATUS.md`

Short, current, no history. Git holds the history.

**Hard limit: 200 lines.** Not a style note — an enforceable one. This file reached 967
lines by being appended to every session and never pruned, at which point the onboarding
it exists to provide cost ~15k tokens and nobody read to the end. Pruning is part of
updating it: a session that adds to the top takes something off the bottom.

Where things go when they come off:

- **what happened** → nowhere. `git log` has it.
- **what we measured** → [16-what-we-measured.md](16-what-we-measured.md)
- **why we chose it** → an ADR in [decisions/](decisions/)
- **what the code is held to** → [10-product-spec.md](10-product-spec.md), with a
  section number, because source cites it

```markdown
# Status

Updated: <date> · Machine: <ubuntu|mac> · Branch: <branch>

## Now
Phase N — <what is being built>

## Done
- <phase//milestone, one line each>

## In flight
- <what is half-finished, which files, what state it is in>
- <anything that does not compile or does not pass, and why>

## Next
1. <the very next concrete action>
2. ...

## Blocked / needs a real ride
- <things that cannot progress without going to a track or capturing a fixture>

## Open questions
- <decisions deferred, with the options>
```

**"In flight" is the important section.** Being honest that the smoother is half-written
and currently fails the closed-loop drift gate saves an hour of rediscovery on the other
machine.

---

## 3. ADRs

One file per decision that a future reader would otherwise question.
`docs/decisions/0001-kotlin-core-over-python-analyser.md`, and so on.

```markdown
# NNNN — <title>
Date · Status: proposed | accepted | superseded by NNNN
## Context      (what forced a decision)
## Decision     (what we chose)
## Consequences (what this makes easy, what it makes hard, what it forecloses)
## Alternatives (what else was considered and why not)
```

Write one when: a principle changes, a dependency is chosen, a filter formulation is
settled, a format is fixed, or a tempting option is rejected. Do not write one for
ordinary code.

The ADRs that already need writing are listed in `STATUS.md` under open questions.

---

## 4. Session ritual

**Start of a session, on either machine:**

```bash
git pull --rebase && git lfs pull
```
Then read `docs/STATUS.md`. That is the entire onboarding.

**End of every session, without exception:**

1. Update `docs/STATUS.md` — Now / In flight / Next / Blocked / Open questions, and
   **prune it back under 200 lines**. There is no "Done" section: that is `git log`.
2. Write an ADR if a real decision was made.
3. Commit everything, including work in progress. A `wip:` commit on a branch is
   infinitely better than uncommitted work stranded on the other machine.
4. Push.

Never leave a machine with uncommitted changes. The cost of a messy commit is zero; the
cost of stranded work is an evening.

---

## 5. Keeping the two machines identical

- **Gradle wrapper + version catalog.** Nobody installs a build tool by hand.
- **JDK 17**, pinned. Record the exact version in `docs/dev-setup.md`; use SDKMAN on
  both machines so they match.
- **Two gitignored files a fresh clone needs**, and nothing else is machine-specific:
  - `local.properties` — the Android SDK path.
  - `.mapbox-token` — a public `pk....` token. Without it the app builds and runs, the
    map draws from geometry, and *Download track maps* fails with "this build has no
    Mapbox token". Nothing breaks; the satellite backdrop is simply absent, which is
    ADR 0006's rule holding. Put it in place before building an APK you intend to take
    to a trackday.
- **No absolute paths** anywhere in committed code or config.
- **CI is the arbiter.** If it passes in GitHub Actions, the machines agree. Any
  "works on my machine" is a bug in the build, not a quirk to live with.
- **Git LFS for fixtures.** Raw sessions are tens of MB. `git lfs pull` is part of the
  start ritual precisely because forgetting it produces confusing test failures.
- **One branch at a time across both machines.** Do not start parallel work on the two
  laptops; the merge cost is not worth it for a solo project.

## 6. `CLAUDE.md`

Lives at the repo root and is loaded automatically by Claude Code on both machines. It
holds the principles in compressed form, the architecture in one diagram, the
conventions, and a pointer to `STATUS.md`. It is the reason a fresh session on the other
laptop is productive in one message instead of ten.

Keep it short. It is context, not documentation — when it starts duplicating `docs/`,
cut it back to pointers.
