#!/bin/sh
# A stand-in agent for a *test* Orca runtime: it reports the lifecycle of a Claude Code session
# (working, needs you, done) without running or paying for a real agent, so the headset's live
# agent status can be exercised end to end.
#
# Run it in the foreground of a terminal that belongs to the test runtime, the way a real agent
# would run there (start it with `orca terminal send`), then type events into it:
#
#   simulate_agent_hooks.sh <test-userdata-dir> <session-name>
#     prompt       the user sent a prompt: the agent is working
#     permission   the agent asks for permission: it needs you
#     stop         the agent finished its turn: done
#     <seconds>    wait, e.g. "permission 2 prompt 2 permission" sends three events 2 s apart
#     quit         the agent exits (so does Ctrl-C, or closing the terminal)
#
# Why not a plain HTTP post to the hook endpoint: Orca attributes a hook event to the pane whose
# environment it comes from, and lists an agent only while a live process of that pane stands
# behind it (the terminal's own shell does not count). A bare post is accepted (204) but shows no
# agent. So this script is that process, and it hands every event to Orca's own hook script
# (~/.orca/agent-hooks/claude-hook.sh), which reads the pane's ORCA_* variables and posts to the
# runtime's hook endpoint.
#
# <test-userdata-dir> is the ORCA_USER_DATA_PATH of the test runtime. The script refuses to run in
# a terminal of any other Orca, so it cannot put a made-up agent into your real one. The hook
# token stays in the runtime's endpoint file; this script neither reads nor prints it.
set -eu

if [ $# -ne 2 ]; then
  echo "usage: $0 <test-userdata-dir> <session-name>   (then type: prompt | permission | stop | <seconds> | quit)" >&2
  exit 2
fi
userdata=$1 session=$2
hook="$HOME/.orca/agent-hooks/claude-hook.sh"

if [ -z "${ORCA_PANE_KEY:-}" ] || [ -z "${ORCA_AGENT_HOOK_ENDPOINT:-}" ]; then
  echo "Not inside an Orca terminal. Start this in a terminal of the test runtime with 'orca terminal send'." >&2
  exit 2
fi
# Only the test runtime: its hook endpoint file lives under the user-data directory named above.
physical() { (cd "$1" 2>/dev/null && pwd -P); }
want=$(physical "$userdata") || { echo "No such directory: $userdata" >&2; exit 2; }
have=$(physical "$(dirname "$ORCA_AGENT_HOOK_ENDPOINT")") || have=
case "$have/" in
  "$want"/*) ;;
  *) echo "This terminal belongs to another Orca, not the test runtime in $userdata. Nothing sent." >&2; exit 3 ;;
esac
if [ ! -r "$hook" ]; then
  echo "Orca's hook script is missing: $hook" >&2
  exit 2
fi

json() { python3 -I -c 'import json,sys; print(json.dumps(sys.argv[1]))' "$1"; }
sid=$(json "$session") cwd=$(json "$PWD")

# Keep "hook_event_name":"..." free of spaces: Orca's hook script matches it as text.
send() {
  case "$1" in
    start) body="{\"session_id\":$sid,\"hook_event_name\":\"SessionStart\",\"source\":\"startup\",\"cwd\":$cwd}" ;;
    prompt) body="{\"session_id\":$sid,\"hook_event_name\":\"UserPromptSubmit\",\"cwd\":$cwd,\"prompt\":\"Fix the checkout rounding bug\"}" ;;
    permission) body="{\"session_id\":$sid,\"hook_event_name\":\"PermissionRequest\",\"cwd\":$cwd,\"tool_name\":\"Bash\",\"tool_input\":{\"command\":\"npm test\"}}" ;;
    stop) body="{\"session_id\":$sid,\"hook_event_name\":\"Stop\",\"cwd\":$cwd,\"stop_hook_active\":false}" ;;
  esac
  # ORCA_HOOK_ASYNC: do not wait for a permission decision; the state holds until the next event.
  # ORCA_HOOK_AGENT_PID: this script is the agent process the events belong to.
  printf '%s' "$body" | ORCA_HOOK_ASYNC=1 ORCA_HOOK_AGENT_PID=$$ sh "$hook" >/dev/null 2>&1 || :
}

send start
echo "Stand-in agent '$session' started. Type: prompt | permission | stop | <seconds> | quit"
set -f
while IFS= read -r line; do
  for word in $line; do
    case "$word" in
      prompt|permission|stop) send "$word"; echo "sent $word" ;;
      quit|exit) exit 0 ;;
      *[!0-9]*) echo "unknown: $word   (prompt | permission | stop | <seconds> | quit)" ;;
      *) sleep "$word" ;;
    esac
  done
done
