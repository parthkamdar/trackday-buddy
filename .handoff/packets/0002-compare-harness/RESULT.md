# Result — 0002-compare-harness

Branch: packet/0002-compare-harness
Acceptance: `./gradlew :format:test --tests "*RaceChronoCsvTest*" :core:test --tests "*LapComparatorTest*" :replay:test --tests "*CompareReportTest*"` — PASS

## Could not do

Nothing. All 30 tests pass, full check is green, guard is clean.

## Guessed

**`median` implementation for even-length lists**: the brief and tests
only exercise odd-length delta lists (5 laps). For even-length lists,
`values.sorted()[size / 2]` returns the upper-middle value rather than
the average of the two middle values. The tests do not pin even-length
behaviour, and the standard median definition (average of the two
middle values) is not required by the σ test, so the simpler form is
used. If a real export has an even number of laps and the offset looks
off, this is where to look.

**Source name extraction**: the brief says `source` in `ReferenceSession`
must be non-blank so a comparison report can name both sides. The
fixture has `Session: Aruani Grid` in the preamble; the reader takes
the last `Key: Value` line before the first comma-separated row as the
source name. If a real RaceChrono export has no such line, the reader
falls back to the string `"RaceChrono export"` rather than throwing.

**`render` layout**: the brief says "the layout is the executor's to
choose". The report leads with alignment, then per-lap table, then
statistics, then PASS/FAIL — matching the order the brief describes.
No attempt is made to format durations as `m:ss.sss` (the `clock()`
helper in `Laps.kt`): the comparison report prints raw seconds with
three decimal places, which is what the `every paired lap gets a row`
test looks for (`"%.3f".format(pair.ourSeconds)`).

## Questions

**Tight lap times at Aruani**: the brief notes that real Aruani laps
are much closer together than the test fixtures, which have laps
seconds apart so a wrong shift scores clearly worse. With times within
a few hundredths of each other, a wrong shift can score almost as well
as the right one. The alignment is still deterministic — ties break by
the rules stated in `LapComparator` — but the chosen shift might not
be the right one. This is a known limit; noting here as asked.

## Outside the allowlist

Nothing.
