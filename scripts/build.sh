#!/bin/bash
#
# Builds "OpenHex.app" from YOUR copy of Sonic Lost World (the Windows release from Steam). Nothing from the game is
# stored in this repository: the game's code is translated on this Mac from your slw.exe, and the app reads the game's
# data from your install at run time.
#
# Usage: scripts/build.sh [path/to/Sonic Lost World]   (the folder with slw.exe and disk/)
#
# Expects Recomp-Framework (branch slw-metal-backend) next to this folder, as the installer lays it out:
#   <dir>/OpenHex   <dir>/Recomp-Framework   [<dir>/prebuilt: FFmpeg and the shader converter's libraries, built]
#
# Progress lines start with "==> [n/6]" so an installer can follow along.

set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
die() { echo "error: $*" >&2; exit 1; }
step() { echo "==> [$1/6] $2"; }

# The game folder: the argument, else Mac Steam's library and the libraries it lists, then CrossOver and Whisky
# bottles' Steam folders.
FOLDER="Sonic Lost World"
find_game() {
    local c b lib vdf
    c="$HOME/Library/Application Support/Steam/steamapps/common/$FOLDER"
    [[ -f "$c/slw.exe" ]] && { echo "$c"; return; }
    vdf="$HOME/Library/Application Support/Steam/steamapps/libraryfolders.vdf"
    if [[ -f "$vdf" ]]; then
        while IFS= read -r lib; do
            c="$lib/steamapps/common/$FOLDER"
            [[ -f "$c/slw.exe" ]] && { echo "$c"; return; }
        done < <(sed -n 's/^[[:space:]]*"path"[[:space:]]*"\(.*\)"[[:space:]]*$/\1/p' "$vdf")
    fi
    for b in "$HOME/Library/Application Support/CrossOver/Bottles/"*/drive_c \
             "$HOME/Library/Containers/com.isaacmarovitz.Whisky/Bottles/"*/drive_c; do
        c="$b/Program Files (x86)/Steam/steamapps/common/$FOLDER"
        [[ -f "$c/slw.exe" ]] && { echo "$c"; return; }
    done
}
GAME="${1:-$(find_game)}"
[[ -n "$GAME" ]] || die "Sonic Lost World was not found. Pass the folder that contains slw.exe"
GAME="$(cd "$GAME" && pwd)"

# The release this project is written against: the Steam build of slw.exe (version 2.0.0, no DRM wrapper). The
# translator's fixes (reapply_fixes.py, starts.txt) are addresses in exactly this file.
SHA_SLW=ffc358474f10a6c15df6b17fe5de4eaf91c3c7dd379122cf610b023754020670

step 1 "Checking requirements"
for t in clang clang++ make python3 codesign ar; do
    command -v "$t" >/dev/null 2>&1 || die "'$t' was not found. Install Apple's Command Line Tools: xcode-select --install"
done
[[ "$(uname -m)" == "arm64" ]] || die "this build targets Apple Silicon Macs"
FW="$(cd "$ROOT/.." && pwd)/Recomp-Framework"
[[ -f "$FW/win32/win32.mk" ]] || die "Recomp-Framework was not found next to OpenHex ($FW)"

step 2 "Verifying your copy of the game"
[[ -f "$GAME/slw.exe" ]] || die "slw.exe was not found in: $GAME"
[[ -f "$GAME/disk/sonic2013_0.cpk" ]] || die "the game's data (disk/sonic2013_0.cpk) was not found in: $GAME. Make sure the game is fully downloaded"
sha="$(shasum -a 256 "$GAME/slw.exe" | awk '{print $1}')"
[[ "$sha" == "$SHA_SLW" ]] || die "slw.exe is not from the supported Steam release (SHA-256 $sha). Make sure the game is fully updated and not modified"
echo "    the Steam release (slw.exe 2.0.0)"

step 3 "Preparing the translator"
[[ -x "$ROOT/.venv/bin/python" ]] || python3 -m venv "$ROOT/.venv"
"$ROOT/.venv/bin/python" -m pip install --quiet --disable-pip-version-check "capstone==5.0.7"
PY="$ROOT/.venv/bin/python"

cd "$ROOT"
mkdir -p build
cp -f "$GAME/slw.exe" orig.exe   # a copy: the app bundles it (rt_game.image), and a link would follow it there
# Libraries the installer brings ready-built (FFmpeg for the game's WMV videos, the shader converter's dxbc-spirv
# and SPIRV-Cross): put where the framework's rules expect them, newer than their sources so make keeps them
PRE="$(cd "$ROOT/.." && pwd)/prebuilt"
if [[ -d "$PRE" ]]; then
    for d in ffmpeg dxbc-spirv spirv-cross; do
        [[ -d "$PRE/$d" ]] && { rm -rf "build/$d"; cp -R "$PRE/$d" "build/$d"; }
    done
    [[ -f "$PRE/sm3msl_lib.o" ]] && cp -f "$PRE/sm3msl_lib.o" build/
    find build/ffmpeg build/dxbc-spirv build/spirv-cross build/sm3msl_lib.o -exec touch {} + 2>/dev/null || true
fi

step 4 "Translating the game's code to C"
make -s gen PYTHON="$PY"
"$PY" reapply_fixes.py

step 5 "Compiling (this takes a while)"
make -s -j"$(sysctl -n hw.ncpu)" boot PYTHON="$PY"

step 6 "Packaging the app"
make -s app PYTHON="$PY"
DATA="$HOME/Library/Application Support/OpenHex"
mkdir -p "$DATA"
printf '%s\n' "$GAME" > "$DATA/gamedir.cfg"   # where the app finds the game (src/mac_paths.c)
echo "Built: $ROOT/build/OpenHex.app"
