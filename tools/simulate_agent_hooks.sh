#!/usr/bin/env bash
# Simulates Claude Code lifecycle hooks against a *test* Orca runtime so the headset's live agent
# status can be exercised end to end without running (or paying for) a real agent.
#
# Usage: tools/simulate_agent_hooks.sh <hook-endpoint.env> <pane-key> <tab-id> <worktree-id> <event> [text]
#   event: prompt | permission | stop
# The endpoint file is the one Orca writes under <userdata>/agent-hooks/endpoint.env; the token is
# read from it and never printed.
set -euo pipefail

endpoint_file=$1 pane_key=$2 tab_id=$3 worktree_id=$4 event=$5 text=${6:-"Fix the checkout rounding bug"}
# shellcheck disable=SC1090
source "$endpoint_file"
session="sim-${pane_key##*:}"

json_escape() { python3 -I -c 'import json,sys; print(json.dumps(sys.argv[1]))' "$1"; }

case "$event" in
  prompt)
    body="{\"session_id\":\"$session\",\"hook_event_name\":\"UserPromptSubmit\",\"cwd\":\"/tmp\",\"prompt\":$(json_escape "$text")}" ;;
  permission)
    body="{\"session_id\":\"$session\",\"hook_event_name\":\"PermissionRequest\",\"cwd\":\"/tmp\",\"tool_name\":\"Bash\",\"tool_input\":{\"command\":\"npm test\"}}" ;;
  stop)
    body="{\"session_id\":\"$session\",\"hook_event_name\":\"Stop\",\"cwd\":\"/tmp\",\"stop_hook_active\":false}" ;;
  *) echo "unknown event: $event" >&2; exit 2 ;;
esac

curl -sS -o /dev/null -w "%{http_code}\n" -X POST "http://127.0.0.1:${ORCA_AGENT_HOOK_PORT}/hook/claude" \
  -H "Content-Type: application/json" \
  -H "X-Orca-Agent-Hook-Token: ${ORCA_AGENT_HOOK_TOKEN}" \
  -H "x-orca-pane-key: ${pane_key}" \
  -H "x-orca-tab-id: ${tab_id}" \
  -H "x-orca-worktree-id: ${worktree_id}" \
  -H "x-orca-agent-hook-env: ${ORCA_AGENT_HOOK_ENV}" \
  -H "x-orca-agent-hook-version: ${ORCA_AGENT_HOOK_VERSION}" \
  --data-binary "$body"
