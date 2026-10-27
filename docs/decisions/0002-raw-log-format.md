# 0002 — A hand-rolled framed binary log, not protobuf

Date: 2026-10-28 · Status: accepted
Supersedes the "protobuf" note in [11-engineering.md](../11-engineering.md) §3.

## Context

The raw log is the one artefact that must outlive everything else: derived data is
disposable and reproducible, raw data is not. It needs to

1. take ~430 records/second for 25 minutes without the writer becoming the bottleneck,
2. survive a crash or a dead battery with everything before the cut still readable,
3. still be readable by a much later build, since fixtures recorded now must replay for
   years,
4. and build identically on Ubuntu and macOS with no extra toolchain.

Doc 11 initially said "protobuf" without examining it.

## Decision

A hand-rolled container, documented in
[`LogFormat.kt`](../../format/src/main/kotlin/com/trackdaybuddy/format/LogFormat.kt):

```
header : magic[8] | formatVersion u16 | flags u16 | reserved[20]
frames : repeated { varint frameLen | recordType u8 | payload[frameLen-1] }
```

Fixed big-endian layouts per record type. Record type tags are permanent and never
reused. Unknown types are skipped via the length prefix and surfaced as
`LogRecord.Unknown`. A truncated final frame ends iteration cleanly and sets
`truncated`.

The session manifest and device profile are JSON (kotlinx.serialization) carried inside
a single frame — they are written once, so their encoding cost is irrelevant and
schema evolution matters more than bytes.

## Consequences

**Easier:** no `protoc`, no codegen, no native toolchain — one less thing to differ
between the two machines. The hot path writes into a reused buffer and allocates
nothing. Truncation and forward-compatibility behaviour is explicit and directly
tested rather than inherited.

**Harder:** schema evolution is manual. Adding a field to an existing record type means
a new record type or a format-version bump — the discipline is "tags are permanent,
never renumber". There is no language-agnostic schema file, so a future Python reader
would be written against the doc rather than generated.

**Risk accepted:** a hand-rolled format is a place to introduce subtle bugs. Mitigated by
the round-trip, truncation, forward-compatibility and byte-count tests in
`format/src/test`, which were written alongside it.

## Alternatives considered

- **Protobuf with `.proto` files.** Best schema evolution, but needs `protoc` wired into
  Gradle on both machines, and the per-record overhead is real at 500 Hz.
- **kotlinx.serialization protobuf wire format.** No `protoc`, and the obvious middle
  ground — but it reflects over data classes per record, which is the wrong cost on the
  hot path, and it still would not have given truncation tolerance for free.
- **MCAP.** Genuinely good, self-describing, with existing tooling. Rejected for now as
  a dependency and a concept to carry for a single-producer single-consumer file. Worth
  revisiting if we ever want third-party tools reading our logs directly.
- **CSV.** Trivially inspectable; far too slow and large at 500 Hz, and no truncation
  semantics. We export CSV at the edge instead (doc 04).
