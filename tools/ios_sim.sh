#!/bin/bash
# ios_sim.sh run|stop|shot : the iPad Simulator build (build-iossim) on an iPad simulator, for scripted tests.
#   run   boot an iPad simulator, install the app, put links to the Mac's game files in it (as a personal build has
#         them, so saves stay in the simulator), launch, muted
#   stop  quit the app        shot  screenshot -> claude-runs/sim.png, its log -> claude-runs/sim.log
cd "$(dirname "$0")/.." || exit 1
R=$PWD/claude-runs; APP=build-iossim/Payload/OpenHex.app; ID=com.pi.games.openhex
GAME="${RT_GAME_DIR:-$(sed -n 's/^RT_GAME_DIR=//p' "$R/env" 2>/dev/null | tail -1)}"
[ -n "$GAME" ] || { echo "set RT_GAME_DIR to your Sonic Lost World folder"; exit 1; }
dev=$(xcrun simctl list devices available | grep -E "iPad mini" | grep -oE "[0-9A-F-]{36}" | head -1)
[ -n "$dev" ] || dev=$(xcrun simctl list devices available | grep -E "iPad" | grep -oE "[0-9A-F-]{36}" | head -1)
[ -n "$dev" ] || { xcrun simctl list runtimes; xcrun simctl list devicetypes | grep -i ipad | head -5; echo "no iPad simulator"; exit 1; }
case "$1" in
run)
    xcrun simctl list devices | grep "$dev" | grep -q Booted || xcrun simctl boot "$dev"
    xcrun simctl bootstatus "$dev" -b >/dev/null 2>&1
    xcrun simctl terminate "$dev" $ID >/dev/null 2>&1
    xcrun simctl install "$dev" "$APP" || exit 1
    docs="$(xcrun simctl get_app_container "$dev" $ID data)/Documents"
    mkdir -p "$docs"
    [ -L "$docs/Sonic Lost World" ] && rm "$docs/Sonic Lost World"   # (a link from an older version of this script)
    in="$(xcrun simctl get_app_container "$dev" $ID app)/Game"; mkdir -p "$in"
    for f in disk dlc movie slw.exe; do ln -sfn "$GAME/$f" "$in/$f"; done
    echo "$docs" > "$R/sim_docs"
    SIMCTL_CHILD_RT_MUTE=1 SIMCTL_CHILD_RT_KEYS_FILE="$R/keys" xcrun simctl launch "$dev" $ID
    xcrun simctl list devices | grep "$dev" ;;
stop) xcrun simctl terminate "$dev" $ID ;;
shot)
    xcrun simctl io "$dev" screenshot "$R/sim.png" >/dev/null 2>&1
    docs=$(cat "$R/sim_docs" 2>/dev/null); [ -n "$docs" ] && cp "$docs/OpenHex/OpenHex.log" "$R/sim.log" 2>/dev/null; echo shot ;;
*) echo "usage: run|stop|shot"; exit 1 ;;
esac
