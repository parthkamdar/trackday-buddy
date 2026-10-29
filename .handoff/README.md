# .handoff — the delegation directory

Where Claude hands implementation work to the executor agent, and where the executor
hands results back. No copy-paste: the filesystem and git are the channel.

```
.handoff/
├── README.md              this file
├── protected-paths        paths the executor may never change (used by the guard)
├── PACKET_TEMPLATE/       copy this to start a packet
└── packets/
    └── NNNN-<slug>/
        ├── BRIEF.md       written by Claude, before any implementation exists
        ├── allowlist      the files this packet may touch
        ├── BASE           tag naming the contract commit, for the guard
        ├── REVIEW.md      for the user, when tests cannot judge the result
        └── RESULT.md      written by the executor, when it stops
```

## The protocol

```
main                       packet/NNNN-<slug>
 │
 ├───────────────────────▶  types + FAILING tests        (Claude)
 │                          BRIEF, allowlist, BASE       (Claude)
 │                          REVIEW.md if a human must look
 │                          └─ tag: packet-NNNN-base
 │
 │                          implementation + RESULT.md   (executor)
 │                           │
 │  verify: acceptance green? guard clean? diff inside the allowlist?
 │          then REVIEW.md goes to the user
 │                           │
 ◀───────────────────────────┘  merge whole
```

**The tests go in first, and they fail.** That is the specification. The brief is short
precisely because the tests carry the detail — if a brief runs past a page, the packet is
too big or the tests are too weak, and both are fixed by going back to the tests.

**All of it is on the packet branch, and none of it on `main`.** Putting the failing
tests on `main` makes the branch everyone else works from red for as long as the packet
is open, and a red `main` cannot tell you the difference between "a packet is in
flight" and "something is broken". The branch carries its own contract and merges
whole.

`BASE` is a **tag**, not a SHA — a commit cannot contain its own hash. Tag the handoff
commit once everything Claude writes is in:

```bash
git switch -c packet/NNNN-<slug> main
# ... types, failing tests, BRIEF.md, allowlist, REVIEW.md ...
echo packet-NNNN-base > .handoff/packets/NNNN-<slug>/BASE
git add -A && git commit -m "Packet NNNN: the contract for <thing>"
git tag packet-NNNN-base
```

`guard-packet.sh` finds `BASE` and `allowlist` from the branch name, so the command
stays bare: no argument to forget, and the diff it judges contains only the executor's
work.

**A green gate is not the whole of acceptance when a person is on the other end.** No
test tells you a screen is legible in sunlight or that a step is in the wrong place. A
packet like that ships `REVIEW.md` — a numbered checklist the user walks through on the
real device, including the cases most likely to be broken. Claude does not tick it:
it cannot see the screen, and a verdict on something unobserved is a guess.

**The result is the branch.** `RESULT.md` carries only what a diff cannot: what was
impossible, what was guessed, what needs answering.

## Numbering

Sequential, never reused: `0001-`, `0002-`. A packet directory is kept after the branch
merges — it is the record of what was asked and what came back.

## Why the executor cannot touch tests

The cheapest way to make a test pass is to weaken it. The whole saving from delegation
comes from being able to trust a green gate instead of reading the implementation, and
that trust is only worth anything if the gate could not be edited by whoever was being
graded.

`scripts/guard-packet.sh` enforces it against `protected-paths`. See
`AGENTS.md` for the executor's side of the contract.
