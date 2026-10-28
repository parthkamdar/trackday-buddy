#!/usr/bin/env bash
#
# Fails if a packet branch changed something the executor may not change.
#
# The whole saving from delegation is being able to trust a green gate instead of
# reading the implementation. That is only worth anything if the gate could not be
# edited by whoever was being graded — so this is enforced, not asked for.
#
# usage: scripts/guard-packet.sh [--base <ref>] [--allowlist <file>] [--branch <name>]
#
#   --base       ref to diff against (default: origin/main, then main, then HEAD~1)
#   --allowlist  file of globs the diff must stay inside; one per line, # for comments.
#                Usually .handoff/packets/NNNN-slug/allowlist.
#   --branch     branch name to judge (default: current). Non-packet branches are
#                skipped, so this can sit unconditionally in CI.
#
# Exit 0 clean, 1 violation, 2 misconfigured.

set -uo pipefail

PROTECTED_FILE=".handoff/protected-paths"
BASE=""
ALLOWLIST=""
BRANCH=""

while [ $# -gt 0 ]; do
    case "$1" in
        --base)      BASE="${2:-}"; shift 2 ;;
        --allowlist) ALLOWLIST="${2:-}"; shift 2 ;;
        --branch)    BRANCH="${2:-}"; shift 2 ;;
        -h|--help)   sed -n '2,20p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
        *)           echo "guard-packet: unknown argument '$1'" >&2; exit 2 ;;
    esac
done

git rev-parse --git-dir >/dev/null 2>&1 || {
    echo "guard-packet: not a git repository" >&2; exit 2
}

[ -n "$BRANCH" ] || BRANCH="$(git rev-parse --abbrev-ref HEAD 2>/dev/null || echo HEAD)"

# Only packet branches are judged. Anything else is Claude's own work.
case "$BRANCH" in
    packet/*) ;;
    *) echo "guard-packet: '$BRANCH' is not a packet branch — nothing to check."; exit 0 ;;
esac

# A missing protected-paths file must fail loudly. Passing silently would defeat the
# entire point of having a guard.
[ -f "$PROTECTED_FILE" ] || {
    echo "guard-packet: $PROTECTED_FILE is missing — refusing to pass." >&2
    exit 2
}

if [ -z "$BASE" ]; then
    for candidate in origin/main main origin/master master; do
        if git rev-parse --verify --quiet "$candidate" >/dev/null; then BASE="$candidate"; break; fi
    done
fi
[ -n "$BASE" ] || BASE="HEAD~1"
git rev-parse --verify --quiet "$BASE" >/dev/null || {
    echo "guard-packet: base ref '$BASE' does not exist" >&2; exit 2
}

MERGE_BASE="$(git merge-base "$BASE" HEAD 2>/dev/null || echo "$BASE")"

mapfile -t CHANGED < <(git diff --name-only "$MERGE_BASE"...HEAD)
if [ "${#CHANGED[@]}" -eq 0 ]; then
    echo "guard-packet: no changes against $BASE — nothing to check."
    exit 0
fi

read_globs() {
    # Strips comments and blanks. Keeps order for readable output.
    sed -e 's/#.*//' -e 's/[[:space:]]*$//' "$1" | grep -v '^$' || true
}

mapfile -t PROTECTED < <(read_globs "$PROTECTED_FILE")

ALLOWED=()
if [ -n "$ALLOWLIST" ]; then
    [ -f "$ALLOWLIST" ] || { echo "guard-packet: allowlist '$ALLOWLIST' not found" >&2; exit 2; }
    mapfile -t ALLOWED < <(read_globs "$ALLOWLIST")
fi

matches_any() {
    local path="$1"; shift
    local pattern
    for pattern in "$@"; do
        # `case` globbing lets * cross '/', which is what these patterns assume.
        # shellcheck disable=SC2254
        case "$path" in $pattern) return 0 ;; esac
    done
    return 1
}

violations=()
outside=()

for path in "${CHANGED[@]}"; do
    if [ "${#PROTECTED[@]}" -gt 0 ] && matches_any "$path" "${PROTECTED[@]}"; then
        # A packet's own RESULT.md is the one thing the executor writes in .handoff/.
        case "$path" in
            .handoff/packets/*/RESULT.md) continue ;;
        esac
        violations+=("$path")
        continue
    fi
    if [ "${#ALLOWED[@]}" -gt 0 ] && ! matches_any "$path" "${ALLOWED[@]}"; then
        outside+=("$path")
    fi
done

status=0

if [ "${#violations[@]}" -gt 0 ]; then
    echo "guard-packet: FAIL — protected paths changed on $BRANCH:" >&2
    printf '  %s\n' "${violations[@]}" >&2
    echo >&2
    echo "  Tests are the specification and are not the executor's to change." >&2
    echo "  If a test is wrong, say so in RESULT.md instead. See AGENTS.md rule 1." >&2
    status=1
fi

if [ "${#outside[@]}" -gt 0 ]; then
    [ "$status" -eq 0 ] || echo >&2
    echo "guard-packet: FAIL — changes outside the packet allowlist:" >&2
    printf '  %s\n' "${outside[@]}" >&2
    echo >&2
    echo "  Either the packet was underspecified, or scope was invented." >&2
    status=1
fi

if [ "$status" -eq 0 ]; then
    echo "guard-packet: clean — ${#CHANGED[@]} file(s) changed on $BRANCH, all permitted."
fi

exit "$status"
