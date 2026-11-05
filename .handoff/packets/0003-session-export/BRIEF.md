# 0003 — Session export: CSV and Racelogic VBO

Branch: `packet/0003-session-export`

> Read `AGENTS.md` first. Its hard rules outrank anything in this brief.

## Goal

Part of phase 8 in `docs/11-engineering.html` §7 — "CSV and VBO export". One command that
turns a recorded session into a file something else can open:

```
tdb export <session.tdblog> --format csv|vbo [--track <file.tdbtrack>] [-o <out>]
```

Two formats, for two different readers.

**CSV** is for a spreadsheet and for us. We control it, so it follows this project's own
conventions: SI units, the unit in every column name, `Locale.ROOT`, and an empty cell
where a value does not exist.

**VBO** is Racelogic's text format, which is what the rest of the paddock reads —
Circuit Tools, Track Attack, RaceChrono and most video overlay tools import it. It is
the cheapest way for a rider's data to leave this app, and it is the reason a rider can
hand a session to a coach who has never heard of us.

Three pieces, one per module. The types and their KDoc are already on this branch; the
tests say exactly how each is judged.

## The one thing most likely to go wrong

**VBO stores coordinates in minutes, and longitude is positive WEST.**

Latitude is `latDeg * 60`. Longitude is `-lonDeg * 60`. Aruani Grid is at 77.74 degrees
**east**, so every longitude in an Indian session comes out **negative**.

An exporter that writes signed decimal degrees produces a file that every tool loads
without complaint and draws mirrored, sixty times too small, in the wrong hemisphere.
Nothing errors. This has happened to other projects and is in `VboExportTest` as six
separate tests for that reason.

Source: Racelogic's own `.VBO Files` article gives `00058.49277` as 0°58'29.562" — so
the field is minutes — and states that a positive longitude means west.

## Base

This branch already carries the contract as its first commit, tagged
`packet-0003-base`, which is what `BASE` names and what the guard diffs against. Branch
from here, not from `main` — `main` does not have the tests.

## Acceptance

```
./gradlew :format:test --tests "*CsvExportTest*" --tests "*VboExportTest*" :core:test --tests "*ExportBuilderTest*" :replay:test --tests "*ExportCommandTest*"
```

Run this **first**. 52 tests; **51 of them must fail** on `TODO("packet 0003")`.

**One test passes before you start, by design:**
`CsvExportTest > every column name carries its unit`. It checks `CsvExport.COLUMNS`,
which is part of the contract and is already written — it is there to fail if a column
gets renamed, not to be made green. If anything *else* passes, stop and say so: the
packet is wrong.

Then, before you finish:

```
./gradlew checkNoAndroidAll --no-configuration-cache
./gradlew check
./scripts/guard-packet.sh
```

The guard takes no arguments: it reads this packet's `BASE` and `allowlist` itself.

## How this is accepted

- the acceptance command is green
- the full check is green and `guard-packet.sh` is clean
- the diff stays inside the allowlist

No `REVIEW.md`. These are files with no screen and no device behaviour, so the tests
settle it entirely.

## You may create or modify

- `format/src/main/kotlin/com/trackdaybuddy/format/export/` — new files welcome
- `core/src/main/kotlin/com/trackdaybuddy/core/export/` — new files welcome
- `replay/src/main/kotlin/com/trackdaybuddy/replay/Export.kt`

Nothing else. Anything outside this list fails the packet, however good the change.

## Do not touch

- any test file — `AGENTS.md` rule 1
- `replay/.../Main.kt`. The `export` subcommand and its usage line are **already
  registered** on this branch, deliberately, so this packet and the work running in
  parallel on `:app` never touch the same file.
- `LogRecord.kt`, `SessionIngest.kt`, `LapDetector.kt`, `TrackFrame.kt`,
  `DeviceProfile.kt`. You read them; you do not change them. If one of them is in your
  way, that is a `RESULT.md` note.
- any build file. **No new dependencies.** CSV writing here is `joinToString(",")` and
  `String.format(Locale.ROOT, …)`; VBO writing is the same. A date formatter comes from
  `java.time`, which is already on the classpath.

## Notes on the three pieces

### `:format` — `CsvExport`, `VboExport`

Pure text, no file system, no session types. They take an `ExportSession` and write it.
`render` returns the string; `write` appends to an `Appendable`. One has to be
implemented in terms of the other — the tests check they agree.

`ExportSession.notes` are the caveats that must travel with the data: UTC came from the
phone's wall clock, there was no centreline, ingest rejected 12 fixes. They go into the
VBO `[comments]` section and the CSV `#` preamble. A caveat that stays in the terminal
is a caveat the next reader never sees.

VBO section order: a creation line, `[header]`, `[comments]`, `[column names]`,
`[data]`. The `[header]` section lists one channel name per line; `[column names]` is
one space-separated line. The data section is space-delimited, one line per fix.

### `:core` — `ExportBuilder`

Flattens a `Session` + `LapSet` + optional `TrackFrame` into rows.

Two decisions it has to get right, both pinned by tests:

- **Only `session.usableFixes`.** Ingest already decided a 96 m fix is not a position.
  Putting it in an export hands another tool a spike we do not believe, and that tool
  has no way to know. The count that was dropped goes in `notes`.
- **Absent is not zero.** Without a `TrackFrame` there is no `s`, so the field is null
  and the cell is empty. A zero reads as "on the start/finish line", which is a real
  position a rider might act on.

UTC comes from the manifest's `startedAtEpochMs` / `startedAtElapsedNanos` pair — the
only link between the capture clock and any other clock. GPS time from
`LogRecord.GnssClock` would be better and is deliberately **not** in this packet; a note
in `RESULT.md` saying how hard it would be is welcome.

### `:replay` — `Export`

`run` does the file work; `summary` renders what gets printed, and is held apart so it
can be tested without a file system. With no `-o`, write next to the session with the
matching extension and print the path.

An export of zero rows is almost always a session that failed to ingest. Saying "wrote
road.csv" and exiting 0 hides it.

## What to write in RESULT.md

Only what the diff cannot say:

- anything you had to guess, and what you guessed
- anything the tests pin that you believe is wrong
- anything you could not do, and why

Not a summary of the code. We can read the code.
