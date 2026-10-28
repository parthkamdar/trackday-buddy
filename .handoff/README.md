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
        └── RESULT.md      written by the executor, when it stops
```

## The protocol

```
main                       packet/NNNN-<slug>
 │
 ├─ types + FAILING tests  (Claude, on main)
 ├─ BRIEF.md               (Claude, on main)
 │
 └──────────────────────▶  implementation + RESULT.md  (executor)
                            │
 ◀──────────────────────────┘
   verify: acceptance green? guard clean? diff inside the allowlist?
```

**The tests go in first, and they fail.** That is the specification. The brief is short
precisely because the tests carry the detail — if a brief runs past a page, the packet is
too big or the tests are too weak, and both are fixed by going back to the tests.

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
