# CLAUDE.md

@.gantry/ORCHESTRATOR.md
@docs/STATE.md
@docs/conventions.md

<!-- Project-specific rules for the orchestrator go below. The generic workflow lives in
     .gantry/ORCHESTRATOR.md (managed by Gantry — don't edit it here). -->

## Project ground rules

- Trunk branch: see `GANTRY_TRUNK` in `gantry.config`. Never commit to the production branch directly.
- Credentials live only in `.env*` files. Never read them into context or put them in a prompt.
- Docs stay small: `docs/STATE.md` (now), `docs/changelog.md` (history), `docs/decisions/`
  (rare one-pagers). Delete stale docs in the same change.
