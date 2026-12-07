# stages.sh — who handles each testing stage. Part of Gantry. Sourced by wp.sh.
#
# Resolution, most specific first:
#   1. the package's "## Testing" section, e.g. "- review: human"
#   2. GANTRY_STAGE_<NAME> in gantry.config
#   3. the preset GANTRY_TESTING (autopilot | balanced | hands-on; unset = autopilot)
#
#   stage     options                            autopilot  balanced  hands-on
#   cases     subagent human                     subagent   subagent  human     test-case table
#   tests     executor human skip                executor   executor  human     write tests (Thread A)
#   review    none subagent human                none       subagent  human     review tests before impl
#   diagnose  subagent orchestrator human        subagent   subagent  human     diagnose failures
#   accept    auto human                         auto       auto      human     merge into the trunk

STAGES="cases tests review diagnose accept"

stage_options() {
  case "$1" in
    cases) echo "subagent human" ;;      tests) echo "executor human skip" ;;
    review) echo "none subagent human" ;; diagnose) echo "subagent orchestrator human" ;;
    accept) echo "auto human" ;;
  esac
}

stage_preset() {  # preset stage
  case "$1:$2" in
    autopilot:review) echo none ;;
    hands-on:*) echo human ;;
    *:cases|*:diagnose) echo subagent ;; *:tests) echo executor ;;
    *:review) echo subagent ;; *:accept) echo auto ;;
  esac
}

# stage WP NAME → the resolved value. Fails on an unknown preset or value.
stage() {
  local wp="$1" name="$2" preset="${GANTRY_TESTING:-autopilot}" v="" upper
  case "$preset" in autopilot|balanced|hands-on) ;; *) echo "wp: unknown GANTRY_TESTING '$preset'" >&2; return 1 ;; esac
  v="$(git show "$TRUNK:packages/$wp.md" 2>/dev/null \
      | awk '/^## Testing[[:space:]]*$/{f=1;next} /^## /{f=0} f' \
      | sed -nE "s/^[[:space:]]*[-*][[:space:]]+\`?$name\`?[[:space:]]*:[[:space:]]*\`?([a-z-]+)\`?.*/\\1/p" | head -n1)"
  if [[ -z "$v" ]]; then
    upper="$(echo "$name" | tr '[:lower:]' '[:upper:]')"
    eval "v=\"\${GANTRY_STAGE_$upper:-}\""
  fi
  [[ -n "$v" ]] || v="$(stage_preset "$preset" "$name")"
  case " $(stage_options "$name") " in
    *" $v "*) echo "$v" ;;
    *) echo "wp: stage '$name' cannot be '$v' (options: $(stage_options "$name"))" >&2; return 1 ;;
  esac
}

# One line: every stage for a package.
stage_line() {
  local wp="$1" s out=""
  for s in $STAGES; do out="$out $s=$(stage "$wp" "$s")" || return 1; done
  echo "${out# } (preset ${GANTRY_TESTING:-autopilot})"
}
