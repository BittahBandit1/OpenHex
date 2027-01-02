#!/bin/bash
# Steam Play (NSR, the Steam Play tool of Recomp-Framework) for the built OpenHex, for the test runner:
#   tools/steam_play.sh setup       register NSR and OpenHex with Steam for Mac
#   tools/steam_play.sh status      what is registered, whether NotProton is in Steam, and the last launches
#   tools/steam_play.sh try <secs>  start the game as Steam does (NSR's launcher, the game's exe, SteamAppId), muted, then quit it
#   tools/steam_play.sh remove      take OpenHex out of NSR
cd "$(dirname "$0")/.." || exit 1
NSR="$PWD/../Recomp-Framework/tools/nsr.py"; ID=329440; R=claude-runs
STEAM="$HOME/Library/Application Support/Steam"; TOOL="$STEAM/compatibilitytools.d/nsr_proton"
GAME="${RT_GAME_DIR:-$(sed -n 's/^RT_GAME_DIR=//p' "$R/env" 2>/dev/null | tail -1)}"
case "$1" in
    setup)  python3 "$NSR" install && python3 "$NSR" add --appid $ID --app "$PWD/build/OpenHex.app" --pass-paths --exe slw.exe --force-exe slw.exe --name "Sonic Lost World" && python3 "$NSR" list ;;
    remove) python3 "$NSR" remove --appid $ID ;;
    status) python3 "$NSR" list; echo "-- tools:"; ls -la "$STEAM/compatibilitytools.d" "$TOOL" 2>&1
            echo "-- Steam:"; for a in "$STEAM/Steam.AppBundle/Steam" /Applications/Steam.app; do [ -d "$a" ] && { echo "$a"; ls "$a/Contents/MacOS" | grep -i notproton; codesign -dv "$a" 2>&1 | grep -E 'Authority|Signature|TeamIdentifier'; /usr/libexec/PlistBuddy -c "Print :LSEnvironment" "$a/Contents/Info.plist" 2>/dev/null; }; done
            pgrep -lf 'steam_osx|NotProton' | cut -c1-200; sw_vers | tail -2
            echo "-- NotProton:"; ls -d /Applications/NotProton.app "$HOME/Library/Application Support/notproton" 2>&1
            echo "-- last launches:"; tail -25 "$HOME/Library/Logs/nsr_proton.log" 2>/dev/null
            echo "-- last game log:"; grep -aE '\[game\]|\[steam\]' "$HOME/Library/Application Support/OpenHex/"*.log 2>/dev/null | tail -12 ;;
    try)    [[ "$2" =~ ^[0-9]+$ ]] || exit 2
            SteamAppId=$ID RT_MUTE=1 RT_LOG_STDERR=1 "$TOOL/run" waitforexitandrun "$GAME/slw.exe" > "$R/steamplay.log" 2>&1 & p=$!
            sleep "$2"; ps -o pid,args -p $p | cut -c1-300; kill -TERM $p 2>/dev/null; sleep 3; kill -9 $p 2>/dev/null
            tail -20 "$HOME/Library/Logs/nsr_proton.log" ;;
    *) sed -n 2,7p "$0"; exit 2 ;;
esac
