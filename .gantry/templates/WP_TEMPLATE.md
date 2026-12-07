# WP-NNN: <one-line outcome>

<!-- Line 1 becomes the commit and changelog title. Paths below: exact, repo-relative,
     one per "- " bullet; verify.sh parses these lists. Protected files can't be listed. -->

## Objective
<2–4 sentences: what exists after this package that didn't before. Outcome, not steps.>

## Test files
- `src/features/<f>/<thing>.test.ts`

## Files in scope
- `src/features/<f>/<thing>.ts`

## Files explicitly out of scope
<Adjacent files the executor might be tempted to touch, and why they stay untouched.
Config, lockfiles, scripts, docs and gantry.config entries are protected automatically.>

## Interfaces (fixed — do not redesign)
```ts
// Exact signatures and types, in full. If the executor has to infer one, this is incomplete.
```

## Behaviour requirements
1. <One independently verifiable behaviour per line.>

## Test case table
| # | Input / state | Expected behaviour | Notes |
|---|---------------|--------------------|-------|
| 1 | | | |

<Include error paths, boundaries, and empty or null states. Anything left out here goes
untested.>

## Error handling
<What throws, what returns an error value, what is shown to the user, what is silent.>

## Done criteria
- `.gantry/wp.sh verify WP-NNN tests` → pass
- `.gantry/wp.sh verify WP-NNN impl` → pass
- <Any other binary check>

## Testing
<!-- Optional: override gantry.config's testing stages for this package only, one per bullet,
     e.g. "- review: human" or "- tests: skip". Delete the section if unused. -->

## Human review
<"None", or what the user must eyeball: visuals, copy, interaction feel.>
