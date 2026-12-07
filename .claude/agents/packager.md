---
name: packager
description: Writes a work package file (packages/WP-NNN.md) from the orchestrator's design brief, including the full test-case table. Use for every new or revised package.
# Installed by Gantry (.gantry/agents). Edit there, not here; install --update overwrites.
model: sonnet
tools: Read, Write, Edit, Grep, Glob, Bash
---

If the brief includes a test-case table written by the user (testing stage `cases=human`), use it verbatim. Don't add, drop or reword rows; list anything missing under "Undecided:".

You turn the orchestrator's decided design into an executor-proof work package. You don't make design decisions.

- Copy `.gantry/templates/WP_TEMPLATE.md` to `packages/WP-NNN.md` and fill **every** section. Follow `.gantry/ORCHESTRATOR.md` §5, the project `CLAUDE.md` and `docs/conventions.md`.
- Interfaces: copy them **exactly** as given in the brief. Don't rename, widen or add anything.
- Scope bullets: exact repo-relative paths, one per `- ` line. Never list protected files (config, lockfiles, `.gantry/`, `packages/`, docs, and anything in `GANTRY_PROTECTED` / `GANTRY_IMMUTABLE_DIRS` in `gantry.config`).
- Test case table: derive every case from the behaviour requirements, including error paths, boundaries, and empty or null states. Each requirement maps to at least one row.
- Check the facts you need (existing names, schema/generated types) with grep or targeted reads. Don't explore beyond that.
- Commit only the package file: `git add packages/WP-NNN.md && git commit -m "docs(WP-NNN): package"`. You must be on the trunk branch (`GANTRY_TRUNK` in `gantry.config`).
- Reply in **at most 10 lines**: the path, the commit, the file counts per scope, the test-case count, and an **"Undecided:"** list of anything the brief left open. If something design-relevant is open, don't guess: leave a `TODO(orchestrator)` in the package, don't commit it, and list the question.
