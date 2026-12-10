#!/bin/bash
# ios_sim.sh run|stop|shot : the iPad Simulator build (build-iossim) on an iPad simulator, for scripted tests.
#   run   boot an iPad simulator, install the app, point its Documents/Sonic Lost World at the Mac's game folder, launch
#   stop  quit the app        shot  screenshot -> claude-runs/sim.png, its log -> claude-runs/sim.log
cd "$(dirname "$0")/.." || exit 1
R=$PWD/claude-runs; APP=build-iossim/Payload/OpenHex.app; ID=com.pi.games.openhex
GAME="${RT_GAME_DIR:?set RT_GAME_DIR to your Sonic Lost World folder}"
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
    [ -e "$docs/Sonic Lost World/disk" ] || { rmdir "$docs/Sonic Lost World" 2>/dev/null; ln -sfn "$GAME" "$docs/Sonic Lost World"; }
    echo "$docs" > "$R/sim_docs"
    SIMCTL_CHILD_RT_KEYS_FILE="$R/keys" xcrun simctl launch "$dev" $ID
    xcrun simctl list devices | grep "$dev" ;;
stop) xcrun simctl terminate "$dev" $ID ;;
shot)
    xcrun simctl io "$dev" screenshot "$R/sim.png" >/dev/null 2>&1
    docs=$(cat "$R/sim_docs" 2>/dev/null); [ -n "$docs" ] && cp "$docs/OpenHex/OpenHex.log" "$R/sim.log" 2>/dev/null; echo shot ;;
*) echo "usage: run|stop|shot"; exit 1 ;;
esac
