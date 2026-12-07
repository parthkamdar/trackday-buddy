#!/usr/bin/env bash
#
# wp.sh — work-package lifecycle. One command per step with compact output, so the
# orchestrator spends tokens on decisions, not git plumbing. Part of Gantry.
#
#   .gantry/wp.sh start  WP-001          branch wp/WP-001 off the trunk, tag the base
#   .gantry/wp.sh dispatch WP-001 tests  run Thread A in the executor unattended, then gate it
#   .gantry/wp.sh verify WP-001 tests    gate Thread A only (after a manual executor run)
#   .gantry/wp.sh approve-tests WP-001   record that the tests were reviewed (review stage on)
#   .gantry/wp.sh accept-tests WP-001    commit Thread A's tests, tag wp/WP-001/tests
#   .gantry/wp.sh dispatch WP-001 impl   run Thread B in the executor unattended, then gate it
#   .gantry/wp.sh verify WP-001 impl     gate Thread B only
#   .gantry/wp.sh accept WP-001 [--by-human]  commit impl, ff-merge into trunk, log changelog
#   .gantry/wp.sh reset WP-001 tests|impl discard the thread's work (back to its baseline) before a re-dispatch
#   .gantry/wp.sh status                 one line per open package
#   .gantry/wp.sh stages WP-001          who handles each testing stage (.gantry/stages.sh)
#   .gantry/wp.sh doctor                 check prerequisites, config and the executor CLI
#
# Testing stages (GANTRY_TESTING preset, GANTRY_STAGE_* keys, a package's "## Testing"
# section) decide who writes and reviews tests, who diagnoses and who accepts; wp.sh refuses
# steps that belong to someone else and ends each summary line with the next step.
#
# verify prints the review bundle plus the executor's reported deviations, gaps and
# assumptions from .verify/<WP>/<mode>/result.md: one call, everything needed.
#
# dispatch is meant to run in the background (the orchestrator is notified when it exits).
# The executor CLI (GANTRY_EXECUTOR, an adapter in .gantry/executors/) writes its entire
# output to .verify/<WP>/<mode>/executor.log and never to stdout:
# the only output is one summary line, so the executor's transcript never reaches Claude.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"

GANTRY_TRUNK="main"
GANTRY_DISPATCH_TIMEOUT=1200
# shellcheck disable=SC1091
[[ -f gantry.config ]] && source gantry.config
TRUNK="$GANTRY_TRUNK"
# shellcheck disable=SC1091
source .gantry/stages.sh

die() { echo "wp: $*" >&2; exit 1; }
need_wp() {  # also validates the package's testing stages, so later lookups can't fail silently
  [[ "${1:-}" =~ ^WP-[0-9]{3}[a-z]?$ ]] || die "expected an id like WP-001, got '${1:-}'"
  stage_line "$1" >/dev/null || exit 1
}
# Package title without the "# WP-NNN:" prefix.
title_of() { git show "$TRUNK:packages/$1.md" 2>/dev/null | head -n1 | sed -E 's/^# *(WP-[0-9]+[a-z]?: *)?//'; }
st() { stage "$1" "$2" || exit 1; }
# The next step after a gate verdict, per the package's testing stages.
next_step() {  # WP mode verdict
  case "$2:$3" in
    tests:pass) case "$(st "$1" review)" in
        none) echo "accept-tests" ;;
        subagent) echo "test-reviewer, then approve-tests (or reset + re-dispatch on revise)" ;;
        human) echo "the user reviews the tests, then approve-tests" ;; esac ;;
    impl:pass) case "$(st "$1" accept)" in
        auto) echo "accept" ;;
        human) echo "the user decides; on their yes, accept --by-human" ;; esac ;;
    *:fail) case "$(st "$1" diagnose)" in
        subagent) echo "diagnoser" ;; orchestrator) echo "the orchestrator diagnoses from the bundle" ;;
        human) echo "the user diagnoses (bundle path above)" ;; esac ;;
    *:void) echo "fix the package's scope, reset, dispatch again" ;;
    *) echo "read the bundle" ;;
  esac
}

cmd="${1:-}"; shift || true
case "$cmd" in
  start)
    WP="${1:-}"; need_wp "$WP"
    [[ "$(git branch --show-current)" == "$TRUNK" ]] || die "start from $TRUNK"
    [[ -z "$(git status --porcelain)" ]] || die "working tree not clean"
    git cat-file -e "$TRUNK:packages/$WP.md" 2>/dev/null || die "commit packages/$WP.md on $TRUNK first"
    git switch -q -c "wp/$WP"
    TESTS_BY="$(st "$WP" tests)"
    git tag "wp/$WP/base"
    case "$TESTS_BY" in
      executor) echo "started $WP on branch wp/$WP — dispatch Thread A (tests)" ;;
      human) echo "started $WP on branch wp/$WP — tests=human: the user writes the '## Test files', then verify $WP tests" ;;
      skip) git tag "wp/$WP/tests"
            echo "started $WP on branch wp/$WP — tests=skip: no Thread A, dispatch Thread B (impl)" ;;
    esac
    ;;

  verify)
    WP="${1:-}"; MODE="${2:-}"; need_wp "$WP"
    [[ "$MODE" == tests || "$MODE" == impl ]] || die "mode must be tests|impl"
    if [[ "$MODE" == tests ]]; then BASE="refs/tags/wp/$WP/base"; else BASE="refs/tags/wp/$WP/tests"; fi
    git rev-parse -q --verify "$BASE" >/dev/null || die "missing $BASE"
    DIR=".verify/$WP/$MODE"
    [[ "$MODE" == tests ]] && rm -f "$DIR/review.ok"   # new tests need a new review
    set +e
    bash <(git show "$BASE:.gantry/verify.sh") "$WP" "$MODE" "$BASE" >/dev/null 2>&1
    CODE=$?
    set -e
    [[ -f "$DIR/review-bundle.md" ]] || die "verify.sh produced no bundle (exit $CODE)"
    cat "$DIR/review-bundle.md"
    if [[ -f "$DIR/result.md" ]]; then
      echo
      echo "---- executor report (status + deviations/gaps/assumptions/not done) ----"
      awk '/^## (Status|Deviations|Gaps|Assumptions|Not done)/{f=1} /^## (What was implemented)/{f=0} f' "$DIR/result.md"
    else
      echo; echo "(no $DIR/result.md from the executor)"
    fi
    VERDICT="$(sed -n 's/^# .* — \*\*\([a-z]*\)\*\*.*/\1/p' "$DIR/review-bundle.md" | head -1 || true)"
    echo; echo "next: $(next_step "$WP" "$MODE" "$VERDICT")"
    exit $CODE
    ;;

  dispatch)
    WP="${1:-}"; MODE="${2:-}"; need_wp "$WP"
    [[ "$MODE" == tests || "$MODE" == impl ]] || die "mode must be tests|impl"
    [[ "$(git branch --show-current)" == "wp/$WP" ]] || die "not on wp/$WP (run start first)"
    if [[ "$MODE" == impl ]]; then
      git rev-parse -q --verify "refs/tags/wp/$WP/tests" >/dev/null || die "tests not accepted yet (accept-tests first)"
      THREAD="Thread B (implementation)"
    else
      case "$(st "$WP" tests)" in
        human) die "tests=human for $WP: the user writes the tests, then run verify $WP tests" ;;
        skip) die "tests=skip for $WP: there is no Thread A, dispatch impl" ;;
      esac
      THREAD="Thread A (tests only)"
    fi
    # shellcheck disable=SC1091
    source .gantry/executors/lib.sh
    executor_load .gantry/executors || die "fix GANTRY_EXECUTOR in gantry.config"
    executor_bin >/dev/null || die "$GANTRY_EXECUTOR CLI not found (install it, or set GANTRY_EXECUTOR_BIN)"

    DIR=".verify/$WP/$MODE"; mkdir -p "$DIR"
    LOG="$DIR/executor.log"; rm -f "$DIR/result.md" "$DIR/.timeout" "$DIR/review.ok"
    # The prompt names the instruction files itself, so no CLI-specific convention is needed.
    PROMPT="Read .gantry/EXECUTOR.md and AGENTS.md first and follow them. Then execute packages/$WP.md as $THREAD. This is an unattended run: no human will answer questions or approve anything. Never wait for input. If you are blocked, write $DIR/result.md with status blocked and stop."
    executor_command "$PROMPT" "$WP · $MODE"

    START=$(date +%s)
    "${EXEC_CMD[@]}" < /dev/null > "$LOG" 2>&1 &
    OPID=$!
    ( sleep "$GANTRY_DISPATCH_TIMEOUT" && touch "$DIR/.timeout" && kill -TERM "$OPID" 2>/dev/null ) >/dev/null 2>&1 &
    WPID=$!
    disown "$WPID" 2>/dev/null || true   # no "Terminated" job notices when we stop the watchdog
    # 2>/dev/null: no "Terminated" notice when the watchdog kills the executor.
    set +e; wait "$OPID" 2>/dev/null; OCODE=$?; set -e
    { pkill -P "$WPID"; kill "$WPID"; } >/dev/null 2>&1 || true
    SECS=$(( $(date +%s) - START ))
    RUN="$GANTRY_EXECUTOR exit $OCODE, ${SECS}s"
    [[ -f "$DIR/.timeout" ]] && RUN="$GANTRY_EXECUTOR TIMED OUT after ${GANTRY_DISPATCH_TIMEOUT}s"

    if [[ "$MODE" == tests ]]; then BASE="refs/tags/wp/$WP/base"; else BASE="refs/tags/wp/$WP/tests"; fi
    set +e
    bash <(git show "$BASE:.gantry/verify.sh") "$WP" "$MODE" "$BASE" >/dev/null 2>&1
    GCODE=$?
    set -e
    VERDICT="$(sed -n 's/^# .* — \*\*\([a-z]*\)\*\*.*/\1/p' "$DIR/review-bundle.md" 2>/dev/null | head -1 || true)"
    REPORTED="$(awk '/^## Status/{getline; while ($0 ~ /^[[:space:]]*$/) getline; print; exit}' "$DIR/result.md" 2>/dev/null || true)"
    echo "$WP $MODE: gate ${VERDICT:-error} (exit $GCODE) · $RUN · executor reported: ${REPORTED:-no result.md} · bundle $DIR/review-bundle.md · log $LOG · next: $(next_step "$WP" "$MODE" "${VERDICT:-error}")"
    exit $GCODE
    ;;

  approve-tests)
    WP="${1:-}"; need_wp "$WP"
    grep -q '"status": "pass"' ".verify/$WP/tests/verify-output.json" 2>/dev/null || die "tests gate has not passed"
    [[ "$(st "$WP" review)" != none ]] || die "review=none for $WP: nothing to approve, run accept-tests"
    date +%FT%T > ".verify/$WP/tests/review.ok"
    echo "tests approved for $WP — accept-tests"
    ;;

  accept-tests)
    WP="${1:-}"; need_wp "$WP"
    grep -q '"status": "pass"' ".verify/$WP/tests/verify-output.json" 2>/dev/null || die "tests gate has not passed"
    if [[ "$(st "$WP" review)" != none && ! -f ".verify/$WP/tests/review.ok" ]]; then
      die "review=$(st "$WP" review) for $WP: the tests need approve-tests first"
    fi
    git add -A
    git commit -q -m "test($WP): $(title_of "$WP")" -m "Thread A tests, gated by verify.sh (tests mode)."
    git tag "wp/$WP/tests"
    echo "tests locked for $WP — dispatch Thread B (impl)"
    ;;

  accept)
    WP="${1:-}"; need_wp "$WP"
    if [[ "$(st "$WP" accept)" == human && "${2:-}" != --by-human ]]; then
      die "accept=human for $WP: only the user can accept. On their explicit yes: accept $WP --by-human"
    fi
    [[ "$(git branch --show-current)" == "wp/$WP" ]] || die "not on wp/$WP"
    grep -q '"status": "pass"' ".verify/$WP/impl/verify-output.json" 2>/dev/null || die "impl gate has not passed"
    TITLE="$(title_of "$WP")"
    git add -A
    git commit -q -m "feat($WP): $TITLE" -m "Implementation gated by verify.sh (impl mode)."
    git switch -q "$TRUNK"
    git merge -q --ff-only "wp/$WP"
    LINE="- $(date +%F) · $WP: $TITLE · \`$(git rev-parse --short HEAD)\`"
    python3 - "$LINE" <<'PY'
import sys, pathlib
p = pathlib.Path("docs/changelog.md"); line = sys.argv[1]
s = p.read_text() if p.exists() else "# Changelog\n"
marker = "## Work packages\n"
if marker not in s:
    s = s.rstrip("\n") + "\n\n" + marker + "\n"
head, tail = s.split(marker, 1)
p.write_text(head + marker + "\n" + line + "\n" + tail.lstrip("\n"))
PY
    git add docs/changelog.md
    git commit -q -m "docs: log $WP in changelog"
    git branch -q -d "wp/$WP"
    git tag -d "wp/$WP/base" "wp/$WP/tests" >/dev/null
    echo "accepted $WP into $TRUNK ($(git rev-parse --short HEAD)) — dispatch scribe to update docs/STATE.md"
    ;;

  reset)
    WP="${1:-}"; MODE="${2:-}"; need_wp "$WP"
    [[ "$MODE" == tests || "$MODE" == impl ]] || die "mode must be tests|impl"
    [[ "$(git branch --show-current)" == "wp/$WP" ]] || die "not on wp/$WP — reset only works on a package branch"
    if [[ "$MODE" == tests ]]; then BASE="refs/tags/wp/$WP/base"; else BASE="refs/tags/wp/$WP/tests"; fi
    git rev-parse -q --verify "$BASE" >/dev/null || die "missing $BASE"
    git reset -q --hard "$BASE"
    git clean -qfd            # untracked files only; ignored files (.verify/) are kept
    rm -f ".verify/$WP/tests/review.ok"
    echo "reset wp/$WP to $(git rev-parse --short HEAD) ($MODE baseline) — ready to dispatch again"
    ;;

  status)
    git for-each-ref --format='%(refname:short)' refs/heads/wp/ | while read -r b; do
      WP="${b#wp/}"
      stage="impl pending"; git rev-parse -q --verify "refs/tags/wp/$WP/tests" >/dev/null || stage="tests pending"
      echo "$WP · $stage · $(title_of "$WP")"
    done
    echo "on: $(git branch --show-current) · gantry $(cat .gantry/VERSION 2>/dev/null || echo '?')"
    ;;

  doctor)
    FAILS=0; WARNS=0
    ok() { echo "ok    $*"; }
    warn() { echo "warn  $*"; WARNS=$((WARNS + 1)); }
    bad() { echo "FAIL  $*"; FAILS=$((FAILS + 1)); }
    ok "gantry $(cat .gantry/VERSION 2>/dev/null || echo '?') · bash $BASH_VERSION"
    for t in git python3; do
      if command -v "$t" >/dev/null; then ok "$t found"; else bad "$t not found (required)"; fi
    done
    if [[ ! -f gantry.config ]]; then bad "gantry.config missing (run install.sh)"
    elif ! git cat-file -e "$TRUNK:gantry.config" 2>/dev/null; then warn "gantry.config is not committed on $TRUNK yet (commit it before your first package: the gate reads the committed copy)"
    elif [[ -n "$(git status --porcelain -- gantry.config)" ]]; then warn "gantry.config has uncommitted changes (the gate ignores them until committed)"
    else ok "gantry.config committed"; fi
    if git rev-parse -q --verify "refs/heads/$TRUNK" >/dev/null; then ok "trunk $TRUNK exists"; else bad "trunk branch '$TRUNK' not found (GANTRY_TRUNK)"; fi
    if SL="$(stage_line WP-000 2>&1)"; then ok "testing stages: $SL"; else bad "${SL#wp: }"; fi
    # shellcheck disable=SC1091
    source .gantry/executors/lib.sh
    if executor_load .gantry/executors 2>/dev/null; then
      if B="$(executor_bin)"; then ok "executor $GANTRY_EXECUTOR: $B${GANTRY_EXECUTOR_MODEL:+ · model $GANTRY_EXECUTOR_MODEL}"
      else bad "executor $GANTRY_EXECUTOR: CLI not found (install it, or set GANTRY_EXECUTOR_BIN)"; fi
      for f in $EXECUTOR_FILES; do [[ -f "$f" ]] || warn "$f missing (re-run install.sh)"; done
    else bad "unknown GANTRY_EXECUTOR '${GANTRY_EXECUTOR:-}'"; fi
    JS_CHECK='
import json, os, re, sys
c = sys.argv[1]
scripts = {}
if os.path.exists("package.json"):
    try: scripts = json.load(open("package.json")).get("scripts") or {}
    except ValueError: pass
m = re.match(r"^(?:npm run|npm|pnpm run|pnpm|yarn run|yarn|bun run)\s+([\w:.-]+)", c)
if m and m.group(1) not in ("exec", "x", "install", "ci", "dlx"):
    if m.group(1) not in scripts:
        print("script %r is not in package.json" % m.group(1)); sys.exit(1)
m = re.match(r"^(?:npx(?:\s+-\S+)*|pnpm exec|yarn exec|bunx)\s+([\w@/.-]+)", c)
if m and not os.path.exists(os.path.join("node_modules", ".bin", m.group(1))):
    print("%r is not installed in node_modules (run your package install)" % m.group(1)); sys.exit(1)
'
    for k in GANTRY_TYPECHECK_CMD GANTRY_LINT_CMD GANTRY_TEST_CMD GANTRY_BUILD_CMD GANTRY_LINT_FILES_CMD; do
      eval "c=\"\${$k:-}\""
      [[ -z "$c" ]] && { ok "$k empty (skipped)"; continue; }
      w="${c%% *}"
      if ! command -v "$w" >/dev/null 2>&1 && [[ ! -x "$w" ]]; then warn "$k: '$w' not found on PATH"; continue; fi
      # JS package-manager commands: the script or tool must exist in this project.
      if MISSING="$(python3 -c "$JS_CHECK" "$c")"; then ok "$k: $c"; else warn "$k: $MISSING"; fi
    done
    [[ "$(git config --get core.hooksPath || true)" == .gantry/githooks ]] && ok "git hooks active" \
      || warn "core.hooksPath is not .gantry/githooks (re-run install.sh in this clone)"
    git check-ignore -q .verify/x 2>/dev/null && ok ".verify/ is gitignored" || warn ".verify/ is not gitignored"
    echo "doctor: $FAILS failed, $WARNS warnings"
    [[ $FAILS -eq 0 ]] || exit 1
    ;;

  stages)
    WP="${1:-}"; need_wp "$WP"
    echo "$WP · $(stage_line "$WP")" || exit 1
    ;;

  *)
    sed -n '3,31p' "$0"; exit 1 ;;
esac
