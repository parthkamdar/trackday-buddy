# 0001 — A Kotlin `:core` instead of a Python analyser

Date: 2026-10-28 · Status: accepted

## Context

The original plan (`docs/04-architecture.md`, moved to Notion 2026-10-30) was a thin Android
logger plus a fat Python analyser on a laptop. That was written before the project had
principles. Two of them then made it unworkable:

- **P1/P5** — the rider gets their debrief in the paddock between sessions, on the phone,
  with no laptop and no Python.
- **P4** — accuracy claims have to be tests. Two implementations of the same filter, one
  in Python for research and one in Kotlin for the app, would drift, and the tests would
  only ever cover one of them.

But the reason Python was attractive is real and did not go away: we need to iterate on
the maths a hundred times against a recorded ride without going to a track.

## Decision

One pure-Kotlin/JVM `:core` module with **zero Android dependencies**, consumed by both:

- `:app` on the phone, for live timing and the post-session debrief;
- `:replay`, a JVM CLI, for development against recorded fixtures and for CI.

A CI check (`checkNoAndroidAll`) fails the build if `:core`, `:format` or `:replay`
imports anything from `android.*`, `androidx.*` or `dalvik.*`, or if their build scripts
reference the Android plugin.

Python stays in `notebooks/` for exploration. Nothing that ships is written in it;
anything learned there is ported to `:core` with a test before it counts.

## Consequences

**Easier:** one implementation of the maths, so a test proves the thing the rider
actually runs. Phases 1–5 are desktop work with a feedback loop in seconds. If iOS ever
happens, `:core` is already Android-free, so it is a Kotlin Multiplatform move rather
than a rewrite.

**Harder:** numerical work in Kotlin is less pleasant than in NumPy — no broadcasting, no
SciPy, and plotting means exporting. We will hand-roll the ESKF and the smoother rather
than using an existing library.

**Forecloses:** reaching for a Python library mid-pipeline. If something genuinely needs
SciPy, it gets prototyped in a notebook and reimplemented, or it does not ship.

## Alternatives considered

- **Python analyser, phone shows lap times only.** Rejected: the debrief is the product
  (doc 10), and it has to be in the paddock.
- **Rust core with JNI bindings.** Better numerics than Kotlin, but adds a cross-compile
  toolchain, an FFI boundary and two languages, for a solo project on two machines.
  Revisit only if Kotlin's performance actually becomes the constraint, which for a
  25-minute session it will not.
- **Kotlin Multiplatform from the start.** Premature — P1 says Android only. Keeping
  `:core` dependency-free gets the option for free without paying for it now.
