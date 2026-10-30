# Result — 0003-session-export

Branch: packet/0003-session-export
Acceptance: ./gradlew :format:test --tests "*CsvExportTest*" --tests "*VboExportTest*" :core:test --tests "*ExportBuilderTest*" :replay:test --tests "*ExportCommandTest*" — PASS

## Could not do
Nothing — all acceptance criteria, format requirements, and unit tests are satisfied and passing.

## Guessed
- In `CsvExport.kt`, notes in the commented preamble replace commas with semicolons (`note.replace(",", ";")`) so naive CSV readers/spreadsheets do not split preamble lines into misaligned columns.
- In `Export.kt`, argument parsing extracts the first positional argument not associated with a preceding option flag (`--format`, `--track`, `-o`), defaulting `-o` to `<session-dir>/<session-basename>.<format>`.
- In `ExportBuilder.kt`, lap assignment maps each fix timestamp `tNanos` to a lap if `startTNanos <= tNanos && tNanos < endTNanos`.

## Questions
- Regarding GPS time from `LogRecord.GnssClock`: Currently `SessionIngest` discards `GnssClock` records and retains only `Fix` records stamped with the Android elapsed capture clock (`tNanos`). Deriving true GPS time instead of relying on the manifest's wall-clock offset would require either: (1) preserving GnssClock records or a clock-offset regression model during ingest on `Session`, or (2) reading `LogRecord.GnssClock` directly. Since `GnssClock` provides `TimeNanos`, `FullBiasNanos`, and `BiasNanos`, synchronizing hardware clock drift against elapsed nanos requires interpolation across clock sync points.

## Outside the allowlist
Nothing.
