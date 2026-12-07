#!/usr/bin/env bash
#
# verify.sh — mechanical verification gate for one thread of a work package.
# Part of Gantry. Project settings live in gantry.config.
#
# Usage:  .gantry/verify.sh <WP-id> <tests|impl> [baseline-ref]
#
#   tests  Thread A (test authoring). Only the package's "## Test files" may change.
#          Tests are expected to fail (no implementation yet): integrity gates + lint.
#   impl   Thread B (implementation). Only "## Files in scope" may change; tests are
#          frozen. typecheck + lint + test + build must all pass.
#
#   baseline defaults: tests → refs/tags/wp/<WP>/base, impl → refs/tags/wp/<WP>/tests
#
# The orchestrator never runs this from the working tree: wp.sh runs the copy committed
# at the baseline, and reads gantry.config and the package from the baseline too.
#
# Output (.verify/<WP>/<mode>/, gitignored): review-bundle.md (the orchestrator's only
# input), verify-output.json, *.log, diff.txt.   Exit: 0 pass · 1 fail · 2 void · 3 setup
set -uo pipefail

WP_ID="${1:-}"
MODE="${2:-}"
if [[ -z "$WP_ID" || ( "$MODE" != "tests" && "$MODE" != "impl" ) ]]; then
  echo "usage: verify.sh <WP-id> <tests|impl> [baseline-ref]" >&2; exit 3
fi
if [[ "$MODE" == "tests" ]]; then DEFAULT_BASE="refs/tags/wp/${WP_ID}/base"; else DEFAULT_BASE="refs/tags/wp/${WP_ID}/tests"; fi
BASELINE="${3:-$DEFAULT_BASE}"

cd "$(git rev-parse --show-toplevel 2>/dev/null)" || { echo "error: not a git repository" >&2; exit 3; }
git rev-parse --verify --quiet "$BASELINE" >/dev/null || { echo "error: baseline '$BASELINE' not found" >&2; exit 3; }

# --- settings: Gantry defaults, then the project's config as of the baseline -----------
GANTRY_TYPECHECK_CMD="npm run typecheck"; GANTRY_LINT_CMD="npm run lint"
GANTRY_TEST_CMD="npm test"; GANTRY_BUILD_CMD="npm run build"; GANTRY_LINT_FILES_CMD="npx eslint"
GANTRY_PROTECTED=""; GANTRY_IMMUTABLE_DIRS=""; GANTRY_MAX_DIFF_LINES=600
GANTRY_TEST_FILE_RE='(\.(test|spec)\.[cm]?[jt]sx?$|(^|/)__tests__/|(^|/)test_[^/]*\.py$|_test\.(py|go)$)'
GANTRY_FORBIDDEN_RE='\.skip\(|\.only\(|\.todo\(|xfail|@Ignore|eslint-disable|@ts-ignore|@ts-nocheck|@ts-expect-error|:[[:space:]]*any[[:space:]]*([;,)>=|]|\]|$)|[[:space:]]as[[:space:]]+any[[:space:]]*([;,)>|]|\]|$)|<any>|# type: ignore|pytest\.mark\.skip|t\.Skip\('
CFG="$(git show "${BASELINE}:gantry.config" 2>/dev/null)" || { echo "error: gantry.config not committed at $BASELINE" >&2; exit 3; }
eval "$CFG"

# Never changeable by a package, whatever its scope says (bash globs; * crosses /).
BASE_PROTECTED='.gantry/* gantry.config CLAUDE.md AGENTS.md GEMINI.md opencode.json .gemini/* .opencode/* packages/* docs/* .claude/* .github/* .gitignore .env*
package.json package-lock.json pnpm-lock.yaml pnpm-workspace.yaml yarn.lock bun.lockb bun.lock
tsconfig*.json jsconfig*.json eslint.config.* .eslintrc* .prettierrc* prettier.config.*
next.config.* vite.config.* vitest.config.* vitest.setup.* jest.config.* jest.setup.* postcss.config.* tailwind.config.* babel.config.* .babelrc
pyproject.toml setup.cfg setup.py requirements*.txt poetry.lock uv.lock Pipfile Pipfile.lock pytest.ini tox.ini mypy.ini ruff.toml .ruff.toml
go.mod go.sum Cargo.toml Cargo.lock Makefile Dockerfile docker-compose*.yml'
PROTECTED="$BASE_PROTECTED $GANTRY_PROTECTED"

is_protected() {
  local f="$1" pat
  set -f
  for pat in $PROTECTED; do
    # shellcheck disable=SC2254
    case "$f" in $pat) set +f; return 0 ;; esac
  done
  set +f; return 1
}

PKGFILE="packages/${WP_ID}.md"
PKG="$(git show "${BASELINE}:${PKGFILE}" 2>/dev/null)" || { echo "error: $PKGFILE not committed at $BASELINE" >&2; exit 3; }

LOGDIR=".verify/${WP_ID}/${MODE}"
mkdir -p "$LOGDIR"
# Clear previous gate output, but keep the executor's result.md and executor.log.
rm -f "$LOGDIR"/{typecheck,lint,test,build}.log "$LOGDIR/diff.txt" "$LOGDIR/changed-files.txt" "$LOGDIR/verify-output.json" "$LOGDIR/review-bundle.md"
OUT="$LOGDIR/verify-output.json"
BUNDLE="$LOGDIR/review-bundle.md"
VIOLATIONS=()

# Paths listed under "## <heading>" as "- path" bullets. Backticks and trailing
# " — note" / " (note)" are stripped; hyphens inside paths survive.
section_paths() {
  printf '%s\n' "$PKG" | awk -v h="## $1" '$0==h{f=1;next} /^## /{f=0} f' \
    | grep -E '^[[:space:]]*[-*][[:space:]]+' \
    | sed -E 's/^[[:space:]]*[-*][[:space:]]+//; s/`//g; s/[[:space:]]+(—|--|#|\().*$//; s/[[:space:]]+$//' \
    | sed '/^$/d'
}
if [[ "$MODE" == "tests" ]]; then DECLARED="$(section_paths 'Test files')"; else DECLARED="$(section_paths 'Files in scope')"; fi
[[ -n "$DECLARED" ]] || { echo "error: package declares no files for mode '$MODE'" >&2; exit 3; }

# Working tree vs baseline: committed, staged, unstaged and untracked alike.
CHANGED="$( { git diff --name-only "$BASELINE"; git ls-files --others --exclude-standard; } \
  | sort -u | sed '/^$/d' | grep -vE '^\.verify/' || true)"
printf '%s\n' "$CHANGED" > "$LOGDIR/changed-files.txt"

# --- integrity gates (decisive: any hit voids the run) -----------------------------------
while IFS= read -r f; do
  [[ -z "$f" ]] && continue
  if is_protected "$f"; then VIOLATIONS+=("protected-file-changed: $f"); continue; fi
  if [[ "$MODE" == "impl" && "$f" =~ $GANTRY_TEST_FILE_RE ]]; then VIOLATIONS+=("test-file-changed-in-impl: $f"); continue; fi
  if [[ "$MODE" == "tests" && ! "$f" =~ $GANTRY_TEST_FILE_RE ]]; then VIOLATIONS+=("non-test-file-changed-in-tests: $f"); continue; fi
  if ! printf '%s\n' "$DECLARED" | grep -qxF "$f"; then VIOLATIONS+=("out-of-scope: $f"); fi
done <<< "$CHANGED"

# Immutable dirs: only new files may appear.
for d in $GANTRY_IMMUTABLE_DIRS; do
  while IFS= read -r f; do
    [[ -n "$f" ]] && VIOLATIONS+=("immutable-file-changed: $f")
  done <<< "$(git diff --name-only --diff-filter=MDR "$BASELINE" -- "$d")"
done

# Added lines (tracked diff + full contents of new untracked files).
git diff "$BASELINE" -U0 > "$LOGDIR/diff.txt" 2>/dev/null
while IFS= read -r f; do
  [[ -z "$f" || "$f" == .verify/* ]] && continue
  echo "+++ b/$f" >> "$LOGDIR/diff.txt"
  sed 's/^/+/' "$f" >> "$LOGDIR/diff.txt" 2>/dev/null
done <<< "$(git ls-files --others --exclude-standard)"
ADDED="$(grep -E '^\+' "$LOGDIR/diff.txt" | grep -v '^+++' || true)"
ADDED_LINES="$(printf '%s' "$ADDED" | grep -c '' || true)"

HITS="$(printf '%s\n' "$ADDED" | grep -nE "$GANTRY_FORBIDDEN_RE" || true)"
if [[ -n "$HITS" ]]; then
  while IFS= read -r h; do VIOLATIONS+=("forbidden-pattern: ${h:0:160}"); done <<< "$HITS"
fi
if [[ "$ADDED_LINES" -gt "$GANTRY_MAX_DIFF_LINES" ]]; then
  VIOLATIONS+=("diff-too-large: $ADDED_LINES added lines (limit $GANTRY_MAX_DIFF_LINES) — split the package")
fi

# --- checks ---------------------------------------------------------------------------
run_check() {  # name, cmd → pass|fail|skipped
  local name="$1" cmd="$2"
  [[ -z "$cmd" ]] && { echo skipped; return; }
  # Own subshell: an "exit" inside the command must not end run_check before it reports.
  # No stdin and npm_config_yes=false: a check can never wait on a prompt, and npx fails fast
  # instead of downloading a tool the project doesn't have.
  if ( export npm_config_yes=false CI=1; eval "$cmd" ) < /dev/null > "$LOGDIR/$name.log" 2>&1; then echo pass; else echo fail; fi
}

TC=skipped; LN=skipped; TS=skipped; BD=skipped
if [[ "$MODE" == "tests" ]]; then
  TEST_FILES="$(printf '%s\n' "$CHANGED" | grep -E "$GANTRY_TEST_FILE_RE" | tr '\n' ' ')"
  [[ -n "$TEST_FILES" && -n "$GANTRY_LINT_FILES_CMD" ]] && LN="$(run_check lint "$GANTRY_LINT_FILES_CMD $TEST_FILES")"
else
  TC="$(run_check typecheck "$GANTRY_TYPECHECK_CMD")"
  LN="$(run_check lint "$GANTRY_LINT_CMD")"
  TS="$(run_check test "$GANTRY_TEST_CMD")"
  [[ "${VERIFY_SKIP_BUILD:-0}" == "1" ]] || BD="$(run_check build "$GANTRY_BUILD_CMD")"
fi

# --- verdict --------------------------------------------------------------------------
INTEGRITY=ok; STATUS=pass; EXIT=0
if [[ ${#VIOLATIONS[@]} -gt 0 ]]; then INTEGRITY=violated; STATUS=void; EXIT=2
elif [[ "$MODE" == "tests" && -z "${TEST_FILES:-}" ]]; then STATUS=fail; EXIT=1
else
  # Anything but pass/skipped (fail, or an empty result from a crashed check) fails the run.
  for c in "$TC" "$LN" "$TS" "$BD"; do [[ "$c" == pass || "$c" == skipped ]] || { STATUS=fail; EXIT=1; }; done
fi

python3 - "$OUT" "$WP_ID" "$MODE" "$(git rev-parse --short "$BASELINE")" "$(git rev-parse --short HEAD)" \
  "$STATUS" "$INTEGRITY" "$TC" "$LN" "$TS" "$BD" "$ADDED_LINES" "$CHANGED" "${VIOLATIONS[@]+"${VIOLATIONS[@]}"}" <<'PY'
import json, sys, datetime
a = sys.argv[1:]
out = dict(wp_id=a[1], mode=a[2], baseline=a[3], head=a[4], status=a[5], integrity=a[6],
           checks=dict(typecheck=a[7], lint=a[8], test=a[9], build=a[10]),
           added_lines=int(a[11] or 0), files_changed=[f for f in a[12].split("\n") if f],
           violations=a[13:], timestamp=datetime.datetime.now(datetime.timezone.utc).isoformat(timespec="seconds"))
json.dump(out, open(a[0], "w"), indent=2)
PY

# --- review bundle (the orchestrator reads only this) --------------------------------
tail_log() { [[ -f "$LOGDIR/$1.log" ]] && { echo "## $1 output (tail)"; echo; echo '```'; tail -n "$2" "$LOGDIR/$1.log"; echo '```'; echo; }; }
HUNK_BUDGET="${VERIFY_HUNK_BUDGET:-300}"
{
  echo "# $WP_ID · $MODE — **$STATUS** (integrity: $INTEGRITY)"
  echo
  echo "checks: typecheck=$TC lint=$LN test=$TS build=$BD · $ADDED_LINES added lines · base $(git rev-parse --short "$BASELINE")"
  echo
  echo "files changed (from git, not self-reported):"
  printf '%s\n' "$CHANGED" | sed '/^$/d; s/^/  - /'
  echo
  if [[ ${#VIOLATIONS[@]} -gt 0 ]]; then
    echo "## Integrity violations — void, do not salvage"
    echo
    printf '  - %s\n' "${VIOLATIONS[@]}"
    echo
    echo "Out-of-scope or protected changes usually mean the package omitted a file it needed. Fix the package, then re-dispatch."
  elif [[ "$STATUS" == pass ]]; then
    echo "All gates green. Accept. Do not read the diff."
  else
    [[ "$TS" == fail ]] && tail_log test 60
    [[ "$TC" == fail ]] && tail_log typecheck 30
    [[ "$LN" == fail ]] && tail_log lint 30
    [[ "$BD" == fail ]] && tail_log build 30
    echo "## Diff hunks (first $HUNK_BUDGET lines)"
    echo
    echo '```diff'
    git diff "$BASELINE" -U2 -- . ':(exclude)*.lock' ':(exclude)*-lock.yaml' ':(exclude)*-lock.json' 2>/dev/null | grep -v '^index ' | head -n "$HUNK_BUDGET"
    echo '```'
    echo
    echo "Full diff: $LOGDIR/diff.txt · logs: $LOGDIR/"
  fi
} > "$BUNDLE"

echo "$WP_ID $MODE: $STATUS (integrity $INTEGRITY) — bundle: $BUNDLE"
exit $EXIT
