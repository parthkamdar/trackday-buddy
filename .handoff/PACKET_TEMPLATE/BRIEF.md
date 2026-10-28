# NNNN — {{Title}}

Branch: `packet/NNNN-{{slug}}`

> Read `AGENTS.md` first. Its hard rules outrank anything in this brief.

## Goal

{{Two or three sentences. What should be true when this is done. Not how to do it —
the tests say how it will be judged, and the design is yours within the allowlist.}}

## Acceptance

```
{{exact command, e.g. ./gradlew :format:test --tests "*VboExportTest*"}}
```

Run this **first** and confirm it fails. If it already passes, stop and say so — the
packet is wrong.

Then, before you finish:

```
{{full check command}}
./scripts/guard-packet.sh
```

## You may create or modify

- `{{path/to/file}}`
- `{{path/to/other}}`

Nothing else. Anything outside this list fails the packet, however good the change.

## Do not touch

- any test file — see `AGENTS.md` rule 1
- {{anything else specific to this packet}}

## Notes

{{Gotchas, the published spec to follow and where to find it, prior art in the repo
worth matching, known traps. Keep it to things that are not discoverable from the tests
and the surrounding code.}}

## Out of scope

{{Nearby things deliberately not in this packet, so they are not invented. "X is packet
NNNN+1" is the clearest way to say it.}}
