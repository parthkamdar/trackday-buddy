# Result — 0001-testing-ui-tabs

Branch: packet/0001-testing-ui-tabs
Acceptance: `./gradlew :core:test --tests "*SessionCatalogTest*" :app:testDebugUnitTest` — PASS

## Could not do

Nothing.

## Guessed

- **Timer tick rate**: the brief specifies `HH:MM:SS` but not how often the label updates.
  Chose 500 ms — fast enough to feel live, slow enough to be inconsequential on battery.

- **Sessions tab refresh timing**: `onResume` refreshes the list. This means opening
  the app while a capture is stopped will pick up new sessions. It does not auto-refresh
  while the Sessions tab is open mid-capture; the brief says nothing about live refresh
  of the list, only that sessions are listed when you look.

- **Session open interaction**: tapping a non-empty session row runs summarise + timeLaps
  on a background thread, then switches to the Logs tab to show the output. The brief
  says the row should show it is working — it does (a "Opening…" label on the row) —
  and the brief does not specify where the result lands. Logs was the obvious choice
  because that is where everything else diagnostic goes.

- **`buildStepLayout` number parameter**: the method receives the step number string
  but it is only used for the heading label inside; the caller owns the step ordering.
  The parameter is kept for clarity even though it does not drive behaviour independently.

## Questions

None.

## Outside the allowlist

Nothing.
