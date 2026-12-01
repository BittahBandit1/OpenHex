#!/bin/bash
# Test runner for slw-recomp. Start once in Terminal and leave it running:
#   bash ~/Documents/deepseek-harness/default-workspace/slw-recomp/tools/claude_runner.sh
# It polls claude-runs/request and performs ONLY these fixed actions (one per request, the file is consumed):
#   build                      make app            -> claude-runs/build.log
#   run <secs> [keys]          launch the game for <secs> seconds with RT_AUTOKEYS=[keys], then quit it
#   buildrun <secs> [keys]     build, and run only if the build succeeded
#   stop                       quit a running game
# Game output: claude-runs/game.log (copied to claude-runs/runs/<n>.log). Progress: claude-runs/runner_status.
# Ctrl-C stops the runner. Nothing in a request is executed as a command.
cd "$(dirname "$0")/.." || exit 1
R=claude-runs; mkdir -p "$R/runs"
APP=build/SonicLostWorld.app/Contents/MacOS/SonicLostWorld
pid=""; n=$(ls "$R/runs" 2>/dev/null | wc -l | tr -d ' ')
status() { echo "$(date '+%H:%M:%S') $*" >> "$R/runner_status"; echo "[runner] $*"; }
stop_game() {
    [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null || { pid=""; return; }
    kill -TERM "$pid"; for i in 1 2 3 4 5; do kill -0 "$pid" 2>/dev/null || break; sleep 1; done
    kill -0 "$pid" 2>/dev/null && kill -9 "$pid"
    wait "$pid" 2>/dev/null; pid=""
}
do_build() {
    status "build started"
    if make app > "$R/build.log" 2>&1; then status "build ok"; return 0; fi
    status "build FAILED (see build.log)"; return 1
}
do_run() {   # $1 seconds, $2 keys
    local secs="$1" keys="$2"
    [[ "$secs" =~ ^[0-9]+$ ]] && [ "$secs" -le 900 ] || { status "bad seconds '$secs'"; return; }
    [[ "$keys" =~ ^[a-z0-9:./,]*$ ]] || { status "bad keys '$keys'"; return; }
    stop_game; n=$((n + 1))
    status "run $n started: ${secs}s keys='$keys'"
    RT_AUTOKEYS="$keys" "$APP" > /dev/null 2>&1 &
    pid=$!
    local t=0
    while [ $t -lt "$secs" ]; do
        kill -0 "$pid" 2>/dev/null || break
        [ -f "$R/request" ] && grep -qx stop "$R/request" && { rm -f "$R/request"; break; }
        sleep 1; t=$((t + 1))
    done
    if kill -0 "$pid" 2>/dev/null; then stop_game; status "run $n finished after ${t}s (stopped)";
    else wait "$pid" 2>/dev/null; status "run $n EXITED by itself after ${t}s (code $?)"; pid=""; fi
    cp "$R/game.log" "$R/runs/$n.log" 2>/dev/null
}
trap 'stop_game; status "runner stopped"; exit 0' INT TERM
status "runner ready (pid $$)"
while true; do
    if [ -f "$R/request" ]; then
        read -r cmd a b < "$R/request"; rm -f "$R/request"
        case "$cmd" in
            build) do_build ;;
            run) do_run "$a" "$b" ;;
            buildrun) do_build && do_run "$a" "$b" ;;
            stop) stop_game; status "stopped" ;;
            *) status "unknown request '$cmd'" ;;
        esac
        status "idle"
    fi
    sleep 1
done
