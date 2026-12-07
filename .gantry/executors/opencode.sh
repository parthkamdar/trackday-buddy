# opencode adapter. Protection: per-command bash allow/deny rules in a generated
# opencode.json (base deny list + GANTRY_EXECUTOR_ALLOW/DENY), plus the verify.sh gate.
EXECUTOR_FILES="opencode.json"

executor_bin() { executor_find opencode "$HOME/.opencode/bin/opencode"; }

executor_command() {  # prompt title
  EXEC_CMD=("$(executor_bin)" run --auto --title "$2")
  [[ -n "$GANTRY_EXECUTOR_MODEL" ]] && EXEC_CMD+=(--model "$GANTRY_EXECUTOR_MODEL")
  EXEC_CMD+=("$1")
}

executor_install() {
  GANTRY_EXECUTOR_ALLOW="$GANTRY_EXECUTOR_ALLOW" GANTRY_EXECUTOR_DENY="$GANTRY_EXECUTOR_DENY" \
  GANTRY_EXECUTOR_MODEL="$GANTRY_EXECUTOR_MODEL" \
  GATE_CMDS="$(printf '%s\n' "${GANTRY_TYPECHECK_CMD:-}" "${GANTRY_LINT_CMD:-}" "${GANTRY_TEST_CMD:-}" \
                              "${GANTRY_BUILD_CMD:-}" "${GANTRY_LINT_FILES_CMD:-}")" \
  python3 - <<'PY'
import json, os, shlex
cfg = json.load(open(".gantry/templates/opencode.base.json"))
bash = cfg["permission"]["bash"]
# The gate's own commands are always allowed (prefix match).
for v in os.environ["GATE_CMDS"].split("\n"):
    if v.strip():
        bash[v.strip() + "*"] = "allow"
for p in shlex.split(os.environ.get("GANTRY_EXECUTOR_ALLOW", "")):
    bash[p] = "allow"
for p in shlex.split(os.environ.get("GANTRY_EXECUTOR_DENY", "")):
    bash[p] = "deny"
# "*" first, denials last, so the most specific rule is easy to read.
ordered = {"*": bash.pop("*")}
ordered.update({k: v for k, v in bash.items() if v != "deny"})
ordered.update({k: v for k, v in bash.items() if v == "deny"})
cfg["permission"]["bash"] = ordered
model = os.environ.get("GANTRY_EXECUTOR_MODEL", "").strip()
if model:
    cfg["model"] = model
with open("opencode.json", "w") as f:
    json.dump(cfg, f, indent=2)
    f.write("\n")
PY
}
