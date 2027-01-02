#!/bin/bash
# Test runner for OpenHex. Start once in Terminal and leave it running:
#   bash ~/Documents/deepseek-harness/default-workspace/OpenHex/tools/claude_runner.sh
# It polls claude-runs/request and performs ONLY these fixed actions (one per request, the file is consumed):
#   build                      make app            -> claude-runs/build.log
#   run <secs> [keys]          launch the game for <secs> seconds with RT_AUTOKEYS=[keys], then quit it
#   buildrun <secs> [keys]     build, and run only if the build succeeded
#   stop                       quit a running game
#   restart                    quit a running game and restart this runner (picks up changes to this script)
#   ios probe|deps|ipa         make -f Makefile.ios <target> (the iPad build) -> claude-runs/ios.log
#   iossim build|run|stop|shot the iPad Simulator build: make it; install + launch; quit; screenshot + log (tools/ios_sim.sh)
#   catalyst build             the iPad app as a Mac app (make -f Makefile.ios PLATFORM=catalyst catapp) -> claude-runs/ios.log
#   runcat <secs>              run it, with claude-runs/cat-home as its home folder -> claude-runs/cat.log
#   steamplay setup|status|remove|try <secs>   Steam Play through NSR (tools/steam_play.sh) -> claude-runs/steamplay_cmd.log
#   installer                  setup/macos/build_installer.sh (the DMG)          -> claude-runs/installer.log
#   cleanbuild                 the DMG's source, copied to ../_installer-test, built from scratch by its
#                              scripts/build.sh as the installer does (game folder: RT_GAME_DIR in claude-runs/env)
#                                                                                -> claude-runs/cleanbuild.log
#   runalt <secs> [keys]       like run, with the app cleanbuild made
#   android probe|deps|apk|clean   make -f Makefile.android <target> (the Android build)  -> claude-runs/android.log
#   adb devices|install|start|stop|shot|log|keys|push-game|push-lite|clear-log|env|noenv|info|grant|sh|push|pull
#                              the phone over USB (package io.github.bittahbandit1.openhex): install the APK (the newer of
#                              build-android/ and claude-runs/OpenHex.apk), launch, quit, screenshot (claude-runs/png/adb.png),
#                              logs (claude-runs/adb.log: logcat + the app's game.log), send claude-runs/keys as its keys
#                              file, copy the game folder (RT_GAME_DIR in claude-runs/env; push-lite: without movie/) to
#                              /sdcard/OpenHex/Game, send claude-runs/android_env as its env file (noenv: remove it),
#                              allow it All files access (grant), run claude-runs/adb_sh in the phone's shell (sh),
#                              copy a file to / from the phone (push: claude-runs/adb_push, pull: claude-runs/adb_pull)
#                                                                                      -> claude-runs/adb_cmd.log
# A build reads claude-runs/buildvars: NAME=value lines (names RENDER, D3D9_BACKEND only) passed to make.
# Game output: claude-runs/game.log (copied to claude-runs/runs/<n>.log). Progress: claude-runs/runner_status.
# Ctrl-C stops the runner. Nothing in a request is executed as a command on this Mac (adb sh runs a phone command).
cd "$(dirname "$0")/.." || exit 1
R=claude-runs; mkdir -p "$R/runs"
APP=build/OpenHex.app/Contents/MacOS/OpenHex
pid=""; n=$(ls "$R/runs" 2>/dev/null | wc -l | tr -d ' ')
status() { echo "$(date '+%H:%M:%S') $*" >> "$R/runner_status"; echo "[runner] $*"; }
stop_game() {
    [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null || { pid=""; return; }
    kill -TERM "$pid"; for i in 1 2 3 4 5; do kill -0 "$pid" 2>/dev/null || break; sleep 1; done
    kill -0 "$pid" 2>/dev/null && kill -9 "$pid"
    wait "$pid" 2>/dev/null; pid=""
}
buildvars() {   # whitelisted make variables from claude-runs/buildvars
    [ -f "$R/buildvars" ] || return 0
    grep -E '^(RENDER|D3D9_BACKEND)=[a-z0-9]+$' "$R/buildvars" | tr '\n' ' '
}
do_build() {
    status "build started $(buildvars)"
    if make app $(buildvars) > "$R/build.log" 2>&1; then status "build ok"; return 0; fi
    status "build FAILED (see build.log)"; return 1
}
do_run() {   # $1 seconds, $2 keys, [$3 app executable]
    local secs="$1" keys="$2" app="${3:-$APP}"
    [[ "$secs" =~ ^[0-9]+$ ]] && [ "$secs" -le 900 ] || { status "bad seconds '$secs'"; return; }
    [[ "$keys" =~ ^[a-z0-9:./,]*$ ]] || { status "bad keys '$keys'"; return; }
    stop_game; n=$((n + 1))
    status "run $n started: ${secs}s keys='$keys'"
    RT_DEV_DIR="$PWD/$R" RT_AUTOKEYS="$keys" "$app" > /dev/null 2> "$R/cat.log" &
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
PKG=io.github.bittahbandit1.openhex
ADB="$(command -v adb || echo "$HOME/Library/Android/sdk/platform-tools/adb")"
PFILES="/sdcard/Android/data/$PKG/files"
do_adb() {   # $1 action
    case "$1" in
        devices) "$ADB" devices -l ;;
        install) local apk=build-android/OpenHex.apk; [ "$R/OpenHex.apk" -nt "$apk" ] && apk="$R/OpenHex.apk"
                 echo "installing $apk"; "$ADB" install -r -g "$apk" ;;
        start) "$ADB" shell am force-stop "$PKG"; "$ADB" shell am start -n "$PKG/$PKG.OpenHexActivity" ;;
        env) "$ADB" shell mkdir -p "$PFILES" && "$ADB" push "$R/android_env" "$PFILES/env" && "$ADB" shell chmod a+rw "$PFILES/env" ;;
        noenv) "$ADB" shell rm -f "$PFILES/env" ;;
        sh) "$ADB" shell "$(cat "$R/adb_sh")" ;;
        push) "$ADB" push "$R/$(sed -n 1p "$R/adb_push")" "$(sed -n 2p "$R/adb_push")" ;;   # claude-runs/<line 1> -> phone path <line 2>
        pull) "$ADB" pull "$(sed -n 1p "$R/adb_pull")" "$R/$(sed -n 2p "$R/adb_pull")" ;;   # phone path <line 1> -> claude-runs/<line 2>   # a shell command line on the phone, from claude-runs/adb_sh
        grant) "$ADB" shell appops set --uid "$PKG" MANAGE_EXTERNAL_STORAGE allow && "$ADB" shell appops get --uid "$PKG" MANAGE_EXTERNAL_STORAGE ;;
        info) "$ADB" shell getprop ro.product.model; "$ADB" shell getprop ro.build.version.release; "$ADB" shell getprop ro.hardware;
              "$ADB" shell getprop ro.hardware.vulkan; "$ADB" shell dumpsys SurfaceFlinger 2>/dev/null | grep -iE "GLES|Vulkan" | head -3
              "$ADB" shell df -h /sdcard | tail -1; "$ADB" shell ls -la "$PFILES" "$PFILES/Game" 2>&1 | head -30 ;;
        stop) "$ADB" shell am force-stop "$PKG" ;;
        shot) mkdir -p "$R/png"; "$ADB" exec-out screencap -p > "$R/png/adb.png" && ls -la "$R/png/adb.png" ;;
        log) { "$ADB" logcat -d -t 3000 -v time 'SDL:V' 'SDL/APP:V' 'OpenHex:V' 'AndroidRuntime:E' 'DEBUG:V' 'libc:F' '*:S'
               echo "==== game.log"; "$ADB" shell cat "$PFILES/game.log" 2>&1; } > "$R/adb.log"; wc -l "$R/adb.log" ;;
        clear-log) "$ADB" logcat -c ;;
        keys) "$ADB" push "$R/keys" "$PFILES/keys" && "$ADB" shell chmod a+rw "$PFILES/keys" && rm -f "$R/keys" ;;
        push-game) local game; game="$(sed -n 's/^RT_GAME_DIR=//p' "$R/env" | tail -1)"
                   [ -n "$game" ] || { echo "no RT_GAME_DIR in $R/env"; return 1; }
                   "$ADB" shell mkdir -p /sdcard/OpenHex/Game && "$ADB" push --sync "$game/." /sdcard/OpenHex/Game/ ;;
        push-lite) local game; game="$(sed -n 's/^RT_GAME_DIR=//p' "$R/env" | tail -1)"   # everything but movie/ (5 GB)
                   [ -n "$game" ] || { echo "no RT_GAME_DIR in $R/env"; return 1; }
                   "$ADB" shell mkdir -p /sdcard/OpenHex/Game   # (the app reads it with All files access: adb grant)
                   for f in "$game"/*; do [ "$(basename "$f")" = movie ] && continue; "$ADB" push --sync "$f" /sdcard/OpenHex/Game/ || return 1; done ;;
        *) echo "bad adb action '$1'"; return 1 ;;
    esac
}
TEST="$(cd .. && pwd)/_installer-test"
ALT="$TEST/source/OpenHex/build/OpenHex.app/Contents/MacOS/OpenHex"
do_cleanbuild() {
    local src="build-macos-dist/stage/dmg/Install OpenHex.app/Contents/Resources/source"
    [ -d "$src" ] || { status "cleanbuild: no installer source (run installer first)"; return; }
    local game; game="$(sed -n 's/^RT_GAME_DIR=//p' "$R/env" | tail -1)"
    [ -n "$game" ] || { status "cleanbuild: no RT_GAME_DIR in $R/env"; return; }
    status "cleanbuild started in $TEST"
    rm -rf "$TEST"; mkdir -p "$TEST"; cp -R "$src" "$TEST/source"
    if (cd "$TEST/source/OpenHex" && env -i HOME="$HOME" PATH=/usr/bin:/bin:/usr/sbin:/sbin bash scripts/build.sh "$game") > "$R/cleanbuild.log" 2>&1
    then status "cleanbuild ok"; else status "cleanbuild FAILED (see cleanbuild.log)"; fi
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
            restart) stop_game; status "restarting"; exec bash "$0" ;;
            ios) case "$a" in probe|deps|ipa)
                     status "ios $a started"
                     if make -f Makefile.ios -j"$(sysctl -n hw.ncpu)" "$a" > "$R/ios.log" 2>&1; then status "ios $a ok"; else status "ios $a FAILED (see ios.log)"; fi ;;
                     *) status "bad ios target '$a'" ;; esac ;;
            iossim) case "$a" in
                     build) status "iossim build started"
                            if make -f Makefile.ios PLATFORM=iossim -j"$(sysctl -n hw.ncpu)" simapp > "$R/ios.log" 2>&1; then status "iossim build ok"; else status "iossim build FAILED (see ios.log)"; fi ;;
                     run|stop|shot) bash tools/ios_sim.sh "$a" > "$R/sim_cmd.log" 2>&1; status "iossim $a done ($(tail -1 "$R/sim_cmd.log"))" ;;
                     *) status "bad iossim command '$a'" ;; esac ;;
            catalyst) status "catalyst build started"
                      if make -f Makefile.ios PLATFORM=catalyst -j"$(sysctl -n hw.ncpu)" catapp > "$R/ios.log" 2>&1; then status "catalyst build ok"; else status "catalyst build FAILED (see ios.log)"; fi ;;
            runcat) mkdir -p "$R/cat-home/Documents"
                    HOME="$PWD/$R/cat-home" RT_LOG_STDERR=1 RT_MUTE=1 RT_KEYS_FILE="$PWD/$R/keys" RT_CAPTURE_DIR="$PWD/$R/cap" do_run "$a" "" build-catalyst/OpenHex.app/Contents/MacOS/OpenHex ;;
            steamplay) case "$a" in setup|status|remove|try)
                     status "steamplay $a started"; bash tools/steam_play.sh "$a" "$b" > "$R/steamplay_cmd.log" 2>&1; status "steamplay $a done ($?)" ;;
                     *) status "bad steamplay command '$a'" ;; esac ;;
            installer) status "installer started"
                       if bash setup/macos/build_installer.sh > "$R/installer.log" 2>&1; then status "installer ok ($(tail -1 "$R/installer.log"))"; else status "installer FAILED (see installer.log)"; fi ;;
            cleanbuild) do_cleanbuild ;;
            runalt) do_run "$a" "$b" "$ALT" ;;
            android) case "$a" in probe|deps|apk|clean)
                     status "android $a started"
                     if make -f Makefile.android -j"$(sysctl -n hw.ncpu)" "$a" > "$R/android.log" 2>&1; then status "android $a ok"; else status "android $a FAILED (see android.log)"; fi ;;
                     *) status "bad android target '$a'" ;; esac ;;
            adb) status "adb $a started"
                 if do_adb "$a" > "$R/adb_cmd.log" 2>&1; then status "adb $a ok"; else status "adb $a FAILED (see adb_cmd.log)"; fi ;;
            *) status "unknown request '$cmd'" ;;
        esac
        status "idle"
    fi
    sleep 1
done
