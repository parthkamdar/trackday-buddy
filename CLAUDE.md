# trackday-buddy

An Android app that turns a phone in your pocket into honest trackday
coaching for beginner and intermediate riders.

**Read [handbook/STATUS.html](handbook/STATUS.html) first.** It says where the work is right now.

Delegation runs on Gantry. The orchestrator contract below is binding when you are
splitting work out to an executor, and `docs/STATE.md` after it is Gantry's own handoff —
which work packages are open and what the next step is:

@.gantry/ORCHESTRATOR.md

@docs/STATE.md

---

## Binding principles

Full text in [handbook/00-principles.html](handbook/00-principles.html). In short:

1. **Android only.** Desktop exists for development only.
2. **Phone hardware only.** No external GNSS, OBD, CAN or BLE sensors. Ever.
3. **Motorcycle track riding only.** Single-track physics is a hard assumption.
4. **Accuracy over quantity.** Every number ships with an uncertainty and a suppression
   rule. A metric we cannot test does not ship.
5. **Beginners and intermediates.** Teaching, not telemetry. Three findings beat forty
   charts. **No live UI at all** — the phone rides in the rider's breast pocket (mounts
   are not allowed at most Indian trackdays), so the app records and the rider looks
   afterwards. The IMU therefore measures the *rider*, never the motorcycle.
6. **Indian tracks, trivial track creation.** Primary path is "ride a lap, we learn it".

Out of scope, deleted not deferred: iOS, video, audio RPM/gear, external hardware, cloud
and accounts, prescribed racing lines, any live UI, phone mounts, and every metric that
needs motorcycle attitude — lean angle, roll rate, trail braking, wheelie detection.
What we can and cannot measure is settled in [13](handbook/13-metrics-feasibility.html).

## Targets

- **Devices:** **the Pixel 10 is the only benchmark** — every gate, reading and measurement —
  [ADR 0028](handbook/decisions/0028-the-note-10-is-out-as-a-benchmark.html). The Galaxy Note 10
  is out: a hardware defect produced wrong values. Its fixtures and figures remain in the repo
  and in [16](handbook/16-what-we-measured.html), mostly from before 2026-11-08, and no
  threshold may be derived from them. Road rides are excluded from threshold derivation too.
  No metric is validated on the Pixel yet.
- **Tracks:** first validation at Aruani Grid (Bangalore kart track, ~1 km), then
  Velocity International Circuit; MMRT / Kari / CoASTT are the circuit set.
- **Short tracks come first and are the harder case.** Every track-scale parameter —
  trap width, micro-sector length, lap debounce, segmentation thresholds — is *derived
  from the track*, never hard-coded. Corner segmentation is curvature-driven, never
  speed-thresholded.

## Roadmap

**The roadmap is the Notion board**
([track-buddy-roadmap](https://app.notion.com/p/40b8c80ae45380a7a724d11f933b9e02)) —
every item with its state, its priority and the measured reason it exists.
[11 §7](handbook/11-engineering.html#7-build-order) keeps the phases themselves: what each
one is and what it has to achieve, not where it stands. *Next* in
[handbook/STATUS.html](handbook/STATUS.html) mirrors the board's running order for anyone working
from the repo alone.

Building and validating are separate tracks
([ADR 0008](handbook/decisions/0008-build-and-validation-are-separate-tracks.html)). Build
every day against synthetic and road data; validate when track data arrives. Eight of
the nine accuracy gates need no trackday. Metrics ship `Suppressed` until a fixture
validates them.

## Architecture

```
:core    pure Kotlin/JVM, ZERO Android deps — geo, TDCP+smoother, track, laps,
         corners, metrics, debrief.  One implementation of the maths.
:format  raw log schema (hand-rolled framed binary, ADR 0002 — not protobuf),
         .tdbtrack JSON, CSV/VBO export
:replay  JVM CLI — runs :core over recorded sessions. Phases 1-5 are developed here,
         not on a phone.
:app     Android — capture service, debrief, map, checklist. Decides nothing;
         calls :core. The UI moves to Jetpack Compose with Material 3
         (ADR 0023); phase 0 and 8's screens are still plain framework views.
         Which Compose Material 3 version is an open question — see the ADR.
```

`:core` and `:format` must never gain an Android dependency; CI enforces it. They also
compile against the **Java 8 API surface**, because they run on the phone and Android
lint does not analyse them — a Java 9+ call is a compile error here rather than a
`NoSuchMethodError` on the bike ([ADR 0009](handbook/decisions/0009-core-and-format-compile-against-androids-api-surface.html)).
Logger writes **raw only**; every derived value is reproducible from raw.

## Conventions

- Units in every name: `speedMps`, `leanDeg`, `tNanos`. SI internally, rider units at
  the UI edge only.
- All geometry in local ENU metres. Lat/lon only at ingest and export.
- `SystemClock.elapsedRealtimeNanos()` is the only clock.
- A metric is `Value(x, uncertainty)` or `Suppressed(reason)`. Never a nullable double.
- Accuracy claims are CI tests over committed fixtures, not prose.
- Nothing is hard-coded that could be derived from the track or the device profile.

## Read this much, and no more

**Always:** this file, then [handbook/STATUS.html](handbook/STATUS.html). This file is short;
STATUS.html is currently **~7,000 words against its own 4,000-word budget** — over budget, and
STATUS.html says so in its own first section rather than hiding it. STATUS.html carries a
compressed product summary near its top, so **you do not need Notion to begin work.**

Then read *only* what the task needs:

| Reading | When |
|---|---|
| [index.html](handbook/index.html) | the table of contents for everything below. Start here when you do not already know which document you want. |
| [00-principles.html](handbook/00-principles.html) | before proposing anything that changes scope, or when something feels out of bounds. Binding — supersedes every other document. |
| [11-engineering.html](handbook/11-engineering.html) | §4 before touching the pipeline, §5 before an accuracy claim, §7 for the phase table and roadmap |
| [10-product-spec.html](handbook/10-product-spec.html) | when code cites a section number at you, or before changing what a metric means |
| [16-what-we-measured.html](handbook/16-what-we-measured.html) | before assuming anything about the Note 10, GNSS accuracy, or what a ride showed. Every number in it is measured, not guessed. |
| [13-metrics-feasibility.html](handbook/13-metrics-feasibility.html) | before proposing a new metric — it says what is impossible and why |
| [decisions/0006](handbook/decisions/0006-satellite-backdrop-with-an-offline-data-layer.html) | before arguing anything about the network, in **either** direction. It retired "the phone has no network" on 2026-10-29 — that was one spare handset's property, not the product's — and set the rule that replaced it: **no value a rider is shown may be computed from, or blocked by, a tile or a network call.** "We will always have a network" is the same mistake pointing the other way; rural Indian circuits have poor signal with a SIM. |
| [decisions/](handbook/decisions/) | when you are about to re-litigate something. Check here first. |
| [12-working-agreement.html](handbook/12-working-agreement.html) | cross-machine workflow and session handoff |
| [14-road-testing.html](handbook/14-road-testing.html) | planning a ride, or deciding whether something needs a trackday |
| [15-android-build-and-install.html](handbook/15-android-build-and-install.html) | building the APK, installing it, pulling sessions, reading crash logs |
| [03-accuracy-playbook.html](handbook/03-accuracy-playbook.html) | the twelve accuracy levers — background research, cited from source |
| [17-first-trackday-rca.html](handbook/17-first-trackday-rca.html) | before touching lap detection, the debrief's honesty, or anything about GNSS quality. It is what the first real track data showed, and what is still unexplained. |
| [18-what-the-competitors-do.html](handbook/18-what-the-competitors-do.html) | before building something RaceChrono or TrackAddict has already solved, or re-opening why our distance is short. The two teardowns beside it hold the evidence; 18 holds what it means for the plan. |
| [reviews/](handbook/reviews/) | checks that need a human, a phone and daylight. Each row says what to look for and what it would mean if it failed. |
| [AGENTS.md](AGENTS.md), [.gantry/EXECUTOR.md](.gantry/EXECUTOR.md) | only if you are an executor working a Gantry work package |

Notion (Track-buddy) holds the rest of the product: the brief, users, PRDs,
competitive analysis, UX flows. **Go there only when STATUS.md's summary is genuinely
not enough**, and say so rather than guessing.

## When you do not have the context

**Never assume. Ask.**

This project's whole premise is that a number nobody checked is worse than no number.
The same applies to context: a plausible guess about what Parth wants, or about how
something works, is the most expensive kind of mistake here, because it looks like
progress.

So when you hit something you cannot establish from the repo:

1. **Look first** — the table above says where. Grep the source; most constraints are
   in a KDoc next to the code that honours them.
2. **If it is still not there, stop and ask.** Parth will answer or point you at the
   right place. One question costs a minute; a day spent building against a guessed
   requirement costs the day.
3. **Never invent a fact to keep moving** — not a measurement, not a device
   capability, not a requirement, not what a past session decided. If you are
   inferring rather than reading, say which it is.
4. **Say what you did not verify.** A result reported without its caveats is a result
   that will be trusted more than it has earned.

### 5. If the data looks wrong or incomplete, stop and say so. Do not analyse it.

This one cost a whole session. A RaceChrono export was supposed to hold three
20-minute sessions and held **121 seconds each** — obvious from the row count in the
first minute of looking at it. That was analysed anyway, conclusions were drawn from
it, and the conclusions were wrong; the real lap tables were in the app and arrived as
screenshots a day later, and they reversed the answer.

So: when a file is shorter than it should be, a column is missing, a count does not
match, or a number is off by an order of magnitude — **say so in one line and ask.**
Parth can re-export or re-read in a minute. The cost of asking is a minute. The cost of
not asking is a day's tokens spent on a careful analysis of the wrong data, and a
confident answer that has to be retracted.

Partial data is not a reason to do a partial analysis. It is a reason to get the rest
of the data.

This applies hardest to anything a rider would see. We suppress metrics we have not
validated; hold your own answers to the same rule.

## Answering

Short, plain words. Lists and tables over paragraphs. No essays — if an analysis runs
long, it goes in a doc in this repo and the chat gets two or three lines pointing at it.

**A `bash` code block is a thing Parth will run as written.** His client puts a Run
button on them and he clicks it. So never put a placeholder, a `<path>`, or a line
needing a hand-edit in one — give a command that works as typed, or do not give a
command.

**Report what happened, not what should have happened.** If tests failed, say so with
the output. If a step was skipped, say that. If something is done and verified, say it
plainly without hedging.

## Where things live

**Notion is the source of truth. The repo holds what engineering work needs to hand.**

[Track-buddy in Notion](https://app.notion.com/p/Track-buddy-4078c80ae45380749e59ea407d43779b)
holds the brief, users, PRDs, competitive analysis, UX flows, the v1 definition of
done — and **the roadmap**, as a board at
[Roadmap](https://app.notion.com/p/40b8c80ae45380a7a724d11f933b9e02). Every item of
work, its state and its history belongs there, including items that are finished,
blocked or abandoned.

**`handbook/` holds engineering only**, and only what someone writing code needs open
beside them:

| Stays in the repo | Goes to Notion |
|---|---|
| principles, and the requirements code is cited against | the brief, users, PRDs, UX |
| architecture, conventions, ADRs | prioritisation, dates, what to build next |
| what we measured, and how to reproduce it | the roadmap and every item's state |
| how to build, install, pull sessions, debug | progress reporting, competitive work |
| review checklists a human walks with a phone | anything a non-engineer would read |

`handbook/STATUS.html` stays, and stays engineering: **where the work is right now** — what
is half-finished, what is broken, what to run next, what is unverified. It carries a
compressed product summary at the top so an agent can start without a Notion
round-trip, and that block is the only product context in `handbook/`. The ordered list of
what to build, with status, is Notion's.

### Two documentation folders, and which is which

Until 2026-12-07 there was one, `docs/`, and Gantry wanted the same name for its own
handoff files. Rather than fight it, `docs/` was given to Gantry and the engineering
documentation moved to `handbook/`.

| Folder | Whose | Holds | Written by |
|---|---|---|---|
| `handbook/` | this project's | the engineering HTML — principles, ADRs, what we measured, how to build | the documentation session, by hand |
| `docs/` | Gantry's | `STATE.md` (the delegation handoff), `changelog.md`, the gitignored `repo-index.md` | `wp.sh` and the `scribe` subagent |

Two consequences that are easy to get wrong:

- **`docs/STATE.md` is the work-package ledger, not the project handoff.** It says which
  packages are open, what the next step in the Gantry loop is, and what the executor
  reported. `handbook/STATUS.html` remains the answer to "where is the work" and is what
  a session reads first. If the two ever disagree about the project, `STATUS.html` wins.
- **ADRs are `handbook/decisions/NNNN-*.html` and nothing else.** `scribe`'s brief offers
  to write `docs/decisions/*.md` one-pagers; never ask it to. A second decisions
  directory, in a second format, is how a project ends up with two answers to the same
  question.

Both folders are protected from the executor — `handbook/*` through `GANTRY_PROTECTED`,
`docs/` through Gantry's own defaults.

### Engineering documentation is HTML

Everything under `handbook/` is `.html`, with `handbook/index.html` as the table of contents and
`handbook/style.css` as the only stylesheet. Write new documents and new ADRs as HTML.

- **`handbook/` only.** `CLAUDE.md`, `AGENTS.md`, the root `README.md`, `gantry.config`,
  everything under `.gantry/`, `packages/` and `docs/` stay markdown or plain text.
  Agents and tooling load those as plain text, and the one place that must stay cheap to
  read should not be wrapped in tags.
- **No CDN and no JavaScript.** A page must render correctly opened straight off disk
  with no network, like everything else in this project.
- **Cite docs by their `.html` path**, in KDoc and from other docs. Give every heading an
  explicit `id`, because things link to them.
- **Add a row to `handbook/index.html`** when you add a page. A document nothing links to is
  a document nobody reads.

One consequence worth knowing: GitHub shows these files as tags rather than as prose. Read
them from disk, starting at `handbook/index.html`.

When a session changes what is being built or finishes something, **update the Notion
board as well as `STATUS.md`.** A roadmap only in a git repo is a roadmap only
engineers can see.

## Orchestrating other sessions

When work is split across parallel sessions, one session is the architect and the rest
are hands. The architect's job is not to write the briefs — it is to close the loop,
and the loop is the part that gets forgotten.

1. **Split by files, not by topic.** Every session gets a file allowlist and no two
   allowlists intersect. Two writers on one file is the single failure that cannot be
   reviewed after the fact.
2. **A session's report is a claim, not evidence.** When one finishes, read its diff and
   run the gate yourself. "All tests green" has been reported truthfully by a session
   whose branch was still wrong, because it ran the gate against only its own work.
3. **Integrate before believing any of it.** Merge every finished branch into one
   integration branch and run the whole gate once:
   `./gradlew :core:test :format:test :replay:test :app:testDebugUnitTest checkNoAndroidAll`.
   Sessions cannot see each other, so the defects live at the seams — a parameter one
   session added that another was supposed to pass, a doc two sessions both corrected.
4. **Then brief the documentation session, once, on the merged result.** It moves the
   Notion board items, updates `handbook/STATUS.html`, and fixes whatever the work proved
   wrong in the docs. Never per-branch: the documentation should see one coherent change,
   not three partial ones.
   **The architect briefs; it never writes the documentation itself.** `handbook/` and Notion
   belong to the documentation session, and that holds even when the architect already
   knows exactly what the change should say — especially then, because knowing the answer
   is what makes writing it yourself feel efficient. It is not: it puts the one agent who
   cannot see the other sessions' diffs in charge of describing them, and it silently
   skips Notion, which no code change ever forces you to notice. A brief that carries the
   findings and their evidence is the deliverable. If a draft gets written anyway, hand it
   over uncommitted and say it is unreviewed — do not commit it.
5. **Then close the sessions.** A session kept alive "in case" is holding context nobody
   is reading. Verify the work is on `main` first — the artefacts present, the commits
   there, the branch merged and deleted — then archive.

Two things that are easy to get wrong:

- **Do not wait to be told a session finished.** A notification can be lost, and a
  session that dies at a usage limit reports nothing at all. `git log main..<branch>`
  is the truth, and it costs one command.
- **A session that died mid-turn has usually written nothing.** Check before assuming
  work was lost, and resume that session with its existing brief rather than starting a
  fresh one — the worktree and the branch are already there.

## Session ritual

Start: `git pull --rebase && git lfs pull`, then read `handbook/STATUS.html`.
End: update `handbook/STATUS.html` (Now / Done / In flight / Next), write an ADR if a real
decision was made, commit everything including WIP, push. Never leave a machine with
uncommitted work.
