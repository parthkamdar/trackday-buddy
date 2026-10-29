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
#   --base       ref to diff against. Default: the packet's own BASE file, else
#                origin/main, then main, then HEAD~1.
#   --allowlist  file of globs the diff must stay inside; one per line, # for comments.
#                Default: the packet's own allowlist file, if it has one.
#   --branch     branch name to judge (default: current). Non-packet branches are
#                skipped, so this can sit unconditionally in CI.
#
# Both defaults come from .handoff/packets/<slug>/, named by the branch. BASE holds the
# contract commit the packet was cut from - the commit carrying the types and the
# failing tests. Diffing against that, rather than against the main branch, is what lets
# the contract live on the packet branch instead of being committed to a main branch
# that then sits red until the packet lands.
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

# The packet's own directory, named by the branch: packet/0004-vbo-export lives in
# .handoff/packets/0004-vbo-export/. Both defaults below come from it, so the command in
# a brief stays `./scripts/guard-packet.sh` with no arguments to get wrong.
PACKET_DIR=".handoff/packets/${BRANCH#packet/}"

first_line() {
    # First meaningful line of a one-value file. Comments and blanks ignored.
    sed -e 's/#.*//' -e 's/[[:space:]]*$//' "$1" | grep -v '^$' | head -n 1
}

if [ -z "$BASE" ] && [ -f "$PACKET_DIR/BASE" ]; then
    BASE="$(first_line "$PACKET_DIR/BASE")"
    [ -n "$BASE" ] || {
        echo "guard-packet: $PACKET_DIR/BASE is empty - refusing to guess." >&2
        exit 2
    }
    git rev-parse --verify --quiet "$BASE^{commit}" >/dev/null || {
        echo "guard-packet: $PACKET_DIR/BASE names '$BASE', which this repository does not have." >&2
        echo "  The contract commit is the packet's base. Fetch it, or fix the file." >&2
        exit 2
    }
fi

if [ -z "$BASE" ]; then
    for candidate in origin/main main origin/master master; do
        if git rev-parse --verify --quiet "$candidate" >/dev/null; then BASE="$candidate"; break; fi
    done
fi

if [ -z "$ALLOWLIST" ] && [ -f "$PACKET_DIR/allowlist" ]; then
    ALLOWLIST="$PACKET_DIR/allowlist"
fi
[ -n "$BASE" ] || BASE="HEAD~1"
# `^{commit}` rather than a bare verify: the null SHA, and anything else merely shaped
# like one, satisfies a bare `--verify` and then fails inside `git diff` — which used to
# produce an empty change list and read as clean. A guard that passes when it cannot see
# the diff is worse than no guard.
git rev-parse --verify --quiet "$BASE^{commit}" >/dev/null || {
    echo "guard-packet: base ref '$BASE' is not a commit in this repository" >&2; exit 2
}

MERGE_BASE="$(git merge-base "$BASE" HEAD 2>/dev/null || echo "$BASE")"

DIFF="$(git diff --name-only "$MERGE_BASE"...HEAD)" || {
    echo "guard-packet: could not diff $MERGE_BASE...HEAD" >&2; exit 2
}
mapfile -t CHANGED < <(printf '%s' "$DIFF" | grep -v '^$' || true)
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
    # A packet's own RESULT.md is the one thing the executor writes in .handoff/, and
    # it is exempt from both checks. Hanging this off the protected branch below made
    # it depend on .handoff/packets/* being protected, which is true now and was not
    # before — so a real packet failed for writing the file it is required to write.
    case "$path" in
        .handoff/packets/*/RESULT.md) continue ;;
    esac
    if [ "${#PROTECTED[@]}" -gt 0 ] && matches_any "$path" "${PROTECTED[@]}"; then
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
