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

The guard takes no arguments: it reads this packet's `BASE` and `allowlist` itself.

## Base

This branch already carries the contract as its first commit. It is tagged
`{{packet-NNNN-base}}`, which is what `BASE` names and what the guard diffs against.
Branch from here, not from the main branch.

## How this is accepted

- the acceptance command is green
- `guard-packet.sh` is clean
- the diff stays inside the allowlist
- {{and, when a human has to look at it: `REVIEW.md` is walked through on the real
  device by the user. Delete this line when the tests settle it entirely.}}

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
