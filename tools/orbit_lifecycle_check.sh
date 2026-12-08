#!/usr/bin/env bash
# Regression check for the Agent Orbit lifecycle on a device or emulator.
#
# Opening/closing the orbit volume and switching between live and sample agents destroys and
# recreates orbs and releases the scene's shared resources - the path where a released shared
# mesh once crashed the whole app (Workbench included). The check drives the app only through
# published accessibility actions and fails if the process restarts or a new fatal error lands
# in the crash buffer.
#
# Usage: tools/orbit_lifecycle_check.sh [device-serial] [package]
# Precondition: the app is running and its Workbench toolbar is visible.
# Texts default to the zh-CN UI; for English set ORBIT_TOGGLE_TEXT="Agent Orbit" and
# SAMPLES_TEXT="Show sample agents".
set -euo pipefail

D=${1:-emulator-5554}
PKG=${2:-com.example.orcaspatial.p56f38d9d}
ORBIT=${ORBIT_TOGGLE_TEXT:-智能体星图}
SAMPLES=${SAMPLES_TEXT:-显示示例智能体}
DEMO_ORB_TITLE="Update API docs" # sample agent demo:docs-sweep, always present in sample mode
WAIT=${WAIT:-4}

pid() { pico-cli shell --device "$D" "pidof $PKG" 2>/dev/null | tr -d '\r' | tail -1; }
fatal_lines() { pico-cli shell --device "$D" "logcat -d -b crash" 2>/dev/null | tr -d '\r' | grep -c -E 'FATAL EXCEPTION|Fatal signal' || true; }
count() {
  pico-cli interact query --package "$PKG" --device "$D" --text "$1" --compact --format json 2>/dev/null \
    | python3 -I -c 'import json,sys; d=json.load(sys.stdin).get("data") or {}; print(len((d.get("controls") or []) + (d.get("content") or [])))'
}
act() {
  pico-cli interact act --package "$PKG" --device "$D" --text "$1" --action click --refresh never --compact --format json 2>/dev/null \
    | python3 -I -c 'import json,sys; d=json.load(sys.stdin); ok=d.get("tool_status")=="SUCCESS" and (d.get("data") or {}).get("performed"); ok or print("action failed: %s" % d.get("errors")); sys.exit(0 if ok else 1)'
}

P0=$(pid)
[ -n "$P0" ] || { echo "FAIL: $PKG is not running on $D"; exit 1; }
BASE=$(fatal_lines)

check_alive() {
  local p f
  p=$(pid); f=$(fatal_lines)
  if [ "$p" != "$P0" ] || [ "$f" -gt "$BASE" ]; then
    echo "FAIL after '$1': pid $P0 -> ${p:-none}, fatal crash lines $BASE -> $f"
    exit 1
  fi
}
step() { # step <description> <text to click>
  act "$2"
  sleep "$WAIT"
  check_alive "$1"
  echo "  ok: $1"
}
expect() { # expect <text> present|absent
  local n
  n=$(count "$1")
  if { [ "$2" = present ] && [ "$n" -ge 1 ]; } || { [ "$2" = absent ] && [ "$n" -eq 0 ]; }; then
    echo "  ok: '$1' $2"
  else
    echo "FAIL: expected '$1' $2, found $n"
    exit 1
  fi
}

echo "Agent Orbit lifecycle check on $D ($PKG, pid $P0)"
# The toolbar button is a toggle: start from a closed orbit.
if [ "$(count "$SAMPLES")" -ge 1 ]; then step "close the already open orbit" "$ORBIT"; fi

step "open orbit" "$ORBIT";                              expect "$SAMPLES" present
step "samples on (orbs replaced)" "$SAMPLES";            expect "$DEMO_ORB_TITLE" present
step "samples off (orbs replaced)" "$SAMPLES";           expect "$DEMO_ORB_TITLE" absent
step "close orbit (scene destroyed)" "$ORBIT";           expect "$SAMPLES" absent
step "reopen orbit (new scene)" "$ORBIT";                expect "$SAMPLES" present
step "samples on" "$SAMPLES";                            expect "$DEMO_ORB_TITLE" present
step "close orbit while showing samples" "$ORBIT"
step "reopen orbit (samples persist)" "$ORBIT";          expect "$DEMO_ORB_TITLE" present
step "samples off" "$SAMPLES"
step "close orbit" "$ORBIT";                             expect "$SAMPLES" absent

echo "PASS: no restart (pid $P0) and no new fatal errors"
