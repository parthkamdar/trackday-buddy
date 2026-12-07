# lib.sh — loads the executor adapter named by GANTRY_EXECUTOR. Part of Gantry.
#
# Sourced by wp.sh and install.sh after gantry.config. An adapter is core/executors/<name>.sh
# and defines:
#   executor_bin                  print the CLI's path, or return 1 if it isn't installed
#   executor_command PROMPT TITLE fill the EXEC_CMD array with one unattended run
#   executor_install              (in the project dir) write the CLI's permission/config files
#   EXECUTOR_FILES                files executor_install generates (protected from executors)

executor_load() {  # adapter dir
  # Default: antigravity. A pre-1.0 config (any GANTRY_OPENCODE_* key, no GANTRY_EXECUTOR)
  # keeps opencode, so existing installs don't silently switch executors.
  if [[ -z "${GANTRY_EXECUTOR:-}" ]]; then
    if [[ -n "${GANTRY_OPENCODE_MODEL+x}${GANTRY_OPENCODE_BIN+x}${GANTRY_OPENCODE_ALLOW+x}${GANTRY_OPENCODE_DENY+x}" ]]
    then GANTRY_EXECUTOR=opencode; else GANTRY_EXECUTOR=antigravity; fi
  fi
  # Pre-1.0 configs used GANTRY_OPENCODE_*; they still work as aliases for opencode.
  if [[ "$GANTRY_EXECUTOR" == opencode ]]; then
    GANTRY_EXECUTOR_MODEL="${GANTRY_EXECUTOR_MODEL:-${GANTRY_OPENCODE_MODEL:-}}"
    GANTRY_EXECUTOR_BIN="${GANTRY_EXECUTOR_BIN:-${GANTRY_OPENCODE_BIN:-}}"
    GANTRY_EXECUTOR_ALLOW="${GANTRY_EXECUTOR_ALLOW:-${GANTRY_OPENCODE_ALLOW:-}}"
    GANTRY_EXECUTOR_DENY="${GANTRY_EXECUTOR_DENY:-${GANTRY_OPENCODE_DENY:-}}"
  fi
  GANTRY_EXECUTOR_MODEL="${GANTRY_EXECUTOR_MODEL:-}"
  GANTRY_EXECUTOR_BIN="${GANTRY_EXECUTOR_BIN:-}"
  GANTRY_EXECUTOR_ALLOW="${GANTRY_EXECUTOR_ALLOW:-}"
  GANTRY_EXECUTOR_DENY="${GANTRY_EXECUTOR_DENY:-}"
  GANTRY_EXECUTOR_SANDBOX="${GANTRY_EXECUTOR_SANDBOX:-0}"
  [[ "$GANTRY_EXECUTOR" =~ ^[a-z0-9_-]+$ && -f "$1/$GANTRY_EXECUTOR.sh" ]] || {
    echo "unknown executor '$GANTRY_EXECUTOR' (available: $(cd "$1" && ls ./*.sh | sed 's|^\./||; s/\.sh$//' | grep -v '^lib$' | paste -sd' ' -))" >&2
    return 1
  }
  # shellcheck disable=SC1090
  source "$1/$GANTRY_EXECUTOR.sh"
}

# First existing candidate: the configured bin, then PATH, then the given fallbacks.
executor_find() {  # name fallback...
  local name="$1" c; shift
  for c in "$GANTRY_EXECUTOR_BIN" "$(command -v "$name" 2>/dev/null || true)" "$@"; do
    [[ -n "$c" && -x "$c" ]] && { echo "$c"; return 0; }
  done
  return 1
}
