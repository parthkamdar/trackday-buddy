# 0002 — The comparison harness

Branch: `packet/0002-compare-harness`

> Read `AGENTS.md` first. Its hard rules outrank anything in this brief.

## Goal

Phase 10 of `docs/11-engineering.html` §7. One command that takes a session we recorded
and a lap export from another timing system, lines the two lap lists up, and reports
where they disagree:

```
tdb compare <session.tdblog> --track <file.tdbtrack> --reference <export.csv>
```

This is the *competitive baseline* accuracy gate in `docs/11-engineering.html` §5 — our
lap times against RaceChrono's on the same ride, consistent offset, σ < 50 ms — turned
into something that runs in CI instead of being rebuilt in a spreadsheet after every
trackday. Track time comes round about once a week, so an analysis that takes an
evening gets done once; an analysis that takes a command gets done every time.

Three pieces, one per module. The types and their KDoc are already on this branch; the
tests say exactly how each is judged.

## Base

This branch already carries the contract as its first commit, tagged
`packet-0002-base`, which is what `BASE` names and what the guard diffs against.
Branch from here, not from `main` — `main` does not have the tests.

## Acceptance

```
./gradlew :format:test --tests "*RaceChronoCsvTest*" :core:test --tests "*LapComparatorTest*" :replay:test --tests "*CompareReportTest*"
```

Run this **first** and confirm it fails: 30 tests, all 30 failing on
`TODO("packet 0002")`. If any of them already passes, stop and say so — the packet is
wrong.

Then, before you finish:

```
./gradlew checkNoAndroidAll --no-configuration-cache
./gradlew check
./scripts/guard-packet.sh
```

The guard takes no arguments: it reads this packet's `BASE` and `allowlist` itself.

`checkNoAndroidAll` is the rule that `:core` and `:format` carry no Android dependency.
Nothing in this packet should go near it, and if it fires, something is badly wrong.

## How this is accepted

- the acceptance command is green
- the full check is green and `guard-packet.sh` is clean
- the diff stays inside the allowlist

No `REVIEW.md`. This is a CLI report with no screen and no device behaviour, so the
tests settle it entirely.

## You may create or modify

- `format/src/main/kotlin/com/trackdaybuddy/format/compare/` — new files welcome
- `core/src/main/kotlin/com/trackdaybuddy/core/compare/` — new files welcome
- `replay/src/main/kotlin/com/trackdaybuddy/replay/Compare.kt`

Nothing else. Anything outside this list fails the packet, however good the change.

## Do not touch

- any test file — `AGENTS.md` rule 1
- `replay/.../Main.kt`. The `compare` subcommand and its usage line are **already
  registered** on this branch, deliberately, so that this packet and the work running
  in parallel on `core/` never touch the same file.
- `LapDetector.kt`, `SessionIngest.kt`, `TrackDefinition.kt`. You read them; you do not
  change them. If one of them is in your way, that is a `RESULT.md` note.
- any build file. **No new dependencies.** CSV parsing here is `split(',')` and
  `trim()`; a library for it would be the largest thing in the dependency graph.

## The three pieces

### 1. `RaceChronoCsv.parse` — read a lap list out of a CSV

Finds its two columns by **alias, not position**, because we have never seen a real
RaceChrono session export. There is a track share in `tests/fixtures/tracks/`, and no
session export at all, so the column names in `LAP_NUMBER_ALIASES` and `TIME_ALIASES`
are the documented ones rather than observed ones. Keeping the match loose and the
alias list in one place is what makes the first real export a one-line fix.

A lap runs **from its first sample to the first sample of the next lap**. Do not read
any lap-time column the file may also carry — one rule, one source of truth, and it
works on an export that numbers its samples and nothing else.

The last lap in a file has no end. Drop it, and say so in `notes`. Everything the
reader assumes or discards goes in `notes`: a reader that silently tidies its input is
how a comparison ends up clean while comparing the wrong things.

A missing column throws `IllegalArgumentException` naming **what was wanted and what
the file actually had**. This message gets read after a trackday by someone holding the
only copy of the data, and "parse error at line 7" costs another trip.

### 2. `LapComparator.compare` — line the two sequences up

**Align by sequence, never by clock.** Both systems rode the same laps in the same
order, but one may have armed a lap earlier or stopped a lap later, so the lists can be
offset at either end. Matching on wall-clock time would mean trusting two phones'
clocks to agree — and a 400 ms clock skew would be indistinguishable from a 400 ms
timing error, which is the exact thing being measured.

Score every shift that gives at least `MIN_OVERLAP_LAPS` overlapping laps by the
**median** absolute delta over that overlap, and take the lowest. Median rather than
mean so one wrong lap — a missed crossing on either side — cannot drag the alignment
onto a worse shift. Ties break towards the larger overlap, then the shift nearest zero,
then the smaller shift; the tests pin all of it, because a comparison that answers
differently on a re-run cannot be a gate.

`offsetMs` is the **median** of the deltas and `sigmaMs` is the **sample** standard
deviation (n−1, about the mean). The gate is on σ alone. A consistent offset is not a
fault: two systems place their start/finish line in different spots, so every lap is
measured from a different point. Scatter is the fault.

Below three paired laps, return no pairs and a note saying why. Three is not a good
sample; it is the point below which a standard deviation is arithmetic rather than
evidence.

### 3. `Compare.render` and `Compare.run` — the report

`render` is pure: a `LapComparison` and two source names in, a string out, no file and
no clock, so a test can pin it. `run` does the IO around it.

Lead with the alignment — how many laps matched, at what shift, how many fell off each
end — before any statistic. Every number underneath is conditional on the alignment
being right, and four matched laps of an eleven-lap session can produce a very
convincing σ.

Then a row per paired lap: our index, their number, both times, the delta in ms, and a
mark on any lap of ours that was not clean. An unclean lap is the one most likely to
explain a bad σ, so it is shown rather than dropped.

Then offset, σ, and the verdict. When nothing could be aligned, print the note and **no
statistics at all** — σ over zero laps is 0.0, and a report showing "σ = 0 ms" for a
comparison that never happened reads as perfect agreement. That is the single most
dangerous line this command could print.

Exit codes follow the rest of the CLI: `0` when the gate passes, `1` when it fails or
the lists could not be aligned, `2` for a usage or file error. Match `Laps.run` for
argument handling and error messages — it is the closest prior art and `tdb compare`
takes the same `--track`.

## Notes

- Lap times at Aruani are much closer together than the fixtures in
  `LapComparatorTest`, which use laps seconds apart so a wrong shift scores clearly
  worse. Tighter real laps are a known limit of sequence alignment. Do not try to fix
  it here; note it in `RESULT.md` if you see a clean way.
- `:core` already depends on `:format` through `api(project(":format"))`, so
  `ReferenceLap` imports into `:core` with nothing added.
- Match the surrounding code: `Laps.kt` and `MakeTrack.kt` are the idiom for a `:replay`
  command, down to how they print a refusal. Comments explain *why*, not *what*.
- SI internally, units in every name. `deltaMs`, `durationSeconds`, `sigmaMs`.

## Out of scope

- Reading a VBO file, or RaceChrono's `.rcz`/`.vbo` binary formats. CSV only.
- Comparing anything but lap times. Their speed trace is their filter's opinion, not a
  measurement, and sector times are packet 0003 at the earliest.
- Any automatic fetch of a RaceChrono export off a phone.
- Committing a real RaceChrono fixture. There isn't one yet — it comes off the next
  road ride, with both apps running — and adding a fabricated one would make the gate
  lie.
- Wiring this into CI as a gate. That happens when the first real fixture lands.
