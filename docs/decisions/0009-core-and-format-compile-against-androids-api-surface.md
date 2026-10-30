# 0009 — `:core` and `:format` compile against Android's API surface

Date: 2026-10-30 · Status: accepted

## Context

On 2026-10-30 the debrief screen reported "That session could not be read" for a
commute that had recorded perfectly. The cause:

```
NoSuchMethodError: No virtual method readNBytes([BII)I in class Ljava/io/InputStream;
```

`InputStream.readNBytes(byte[], int, int)` is **Java 9**. Android did not add it until
**API 33**. The Note 10 is **API 31**.

The call had been in `LogReader` since the first commit of the project. So **reading a
session on the phone had never once worked** — not on the day "Check last session" was
shipped, not on the day "Lap times on the phone" was shipped. It compiled. 425 JVM
tests passed. The phone threw every time, and `MainActivity` caught the throwable and
printed it into the Logs tab as a line of text, where it read as a log entry rather
than as a feature that did not exist.

**Android lint is the check that should have caught this, and it is structurally blind
to it.** Every build prints:

```
Warning: Lint will treat :core as an external dependency and not analyze it.
Warning: Lint will treat :format as an external dependency and not analyze it.
```

`:core` and `:format` are plain Kotlin/JVM modules, not Android library modules, so
lint skips them — and they are precisely the modules that read files, parse formats and
do the maths that runs on the phone. `:app` is lint-checked and contains almost no
logic. The safety net covers the thin part and not the thick part.

This is the third API-level defect of the same family. The first was
`GnssMeasurementRequest.Builder.setIntervalMillis` (API 33, guarded at API 31), which
lint *did* catch because it was in `:app`. The second was `HIGH_SAMPLING_RATE_SENSORS`.
Both compiled and both failed on the primary device.

## Decision

**`:core` and `:format` compile their `main` source sets against the Java 8 API
surface**, with `-Xjdk-release=8` and a matching Java 8 bytecode target.

Java 8 is the baseline minSdk 29 can be relied on to provide. The modules are still
*built* with JDK 17 — only the visible API surface is restricted. A Java 9+ call is now
a compile error on this machine instead of a `NoSuchMethodError` on a motorcycle.

Test source sets keep Java 17. Tests run here and never reach a phone; JUnit 6 requires
17, and restricting them would buy nothing.

`:replay` is unrestricted. It is a desktop CLI and the binding principle is that
desktop exists for development only.

## Consequences

- A whole class of defect moves from "found by a rider, days later, on a ride that
  cannot be repeated" to "found by the compiler, in seconds".
- `java.time` remains available: it is Java 8, and Android has had it since API 26.
- Writing `List.of` or `Map.of` in `:core` is now a compile error. Kotlin's `listOf`
  and `mapOf` are the idiomatic forms here anyway and are unaffected.
- The restriction is verified rather than assumed: adding `List.of(1, 2)` to `:format`
  fails the build, and removing it passes. The shipped jars are class file version 52.
- `:app` is unaffected — it is an Android module and keeps Java 17 source compatibility
  with lint checking it.

## What this does not fix

Lint still does not analyse `:core` and `:format`, so an *Android* API misuse in them
would still slip through. Nothing there touches an Android API today, and
`checkNoAndroidAll` fails the build if that changes — so the two guards together cover
it. If `:core` ever gains an Android dependency, this ADR needs revisiting along with
that decision.
