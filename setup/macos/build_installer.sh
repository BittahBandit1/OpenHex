#!/bin/bash
#
# Builds the macOS distribution of OpenHex (adapted from NightSightProductions' DOOM Eternal Recomp, MIT):
#
#   OpenHex-macOS.dmg
#     Install OpenHex.app        installer wizard (Installer.swift) carrying
#       source/OpenHex             this project's source - no game files
#       source/Recomp-Framework    the framework's source (branch slw-metal-backend), without its third_party trees
#       source/prebuilt/           FFmpeg (LGPL) and the shader converter's dxbc-spirv and SPIRV-Cross libraries,
#                                  built here so the user's Mac needs only Apple's Command Line Tools
#     License.txt, Third-party.txt
#
# The installer builds the game on the user's Mac from their own copy of Sonic Lost World (the Windows release from
# Steam), by running scripts/build.sh.
#
# Requirements: Xcode Command Line Tools (swiftc, git), and a finished `make app` in this checkout (its build/ holds
# the libraries carried as prebuilt/). The installer's icon is docs/logo.png if the project adds one (its own
# artwork; never the game's), else the standard app icon.
# Usage: setup/macos/build_installer.sh [output dir]   (default: build-macos-dist next to this project's build/)

set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
FW="$(cd "${ROOT}/../Recomp-Framework" && pwd)"
SETUP="${ROOT}/setup/macos"
OUT="${1:-${ROOT}/build-macos-dist}"
STAGE="${OUT}/stage"
MIN_MACOS="14.0"   # win32.mk's MACOS_MIN

APP_NAME="OpenHex"
INSTALLER="${STAGE}/dmg/Install ${APP_NAME}.app"
SRC="${INSTALLER}/Contents/Resources/source"
DMG="${OUT}/OpenHex-macOS.dmg"

die() { echo "error: $*" >&2; exit 1; }

git -C "${ROOT}" rev-parse --is-inside-work-tree >/dev/null 2>&1 || die "run this from a git checkout"
[[ -f "${FW}/win32/win32.mk" ]] || die "Recomp-Framework was not found next to OpenHex"
B="${ROOT}/build"
for f in ffmpeg/lib/libavcodec.a ffmpeg/include/libavcodec/avcodec.h dxbc-spirv/libdxbc_spv.a \
         spirv-cross/libspirv-cross-msl.a spirv-cross/libspirv-cross-glsl.a spirv-cross/libspirv-cross-core.a sm3msl_lib.o; do
    [[ -f "${B}/$f" ]] || die "build/$f is missing: run 'make app' first (the installer carries these libraries ready-built)"
done
VERSION="$(git -C "${ROOT}" describe --tags --always 2>/dev/null || echo 1.0)"
VERSION="${VERSION#v}"

rm -rf "${STAGE}"
mkdir -p "${INSTALLER}/Contents/MacOS" "${SRC}/OpenHex" "${SRC}/Recomp-Framework" "${SRC}/prebuilt"

# The projects' own files: tracked, or new and not ignored (.gitignore keeps out the game's exe, generated code and
# build output). The framework's third_party submodules (DXVK, FFmpeg, dxbc-spirv, SPIRV-Cross) are not carried:
# OpenHex runs on Metal without DXVK, and the other three come ready-built.
copy_tree() {   # $1 repo, $2 destination, $3 grep -v pattern of paths to leave out
    (cd "$1" && git ls-files --cached --others --exclude-standard | sort -u | grep -v -E "$3" | while read -r f; do
        [[ -f "$f" ]] || continue
        mkdir -p "$2/$(dirname "$f")"
        cp -p "$f" "$2/$f"
    done)
}
copy_tree "${ROOT}" "${SRC}/OpenHex" "^(claude-runs|build-macos-dist|setup/macos)/"
copy_tree "${FW}" "${SRC}/Recomp-Framework" "^third_party/|^tests/|^mac32/"

# Ready-built libraries (open source), for scripts/build.sh to put in build/
P="${SRC}/prebuilt"
mkdir -p "${P}/ffmpeg" "${P}/dxbc-spirv" "${P}/spirv-cross"
cp -R "${B}/ffmpeg/lib" "${B}/ffmpeg/include" "${P}/ffmpeg/"
rm -rf "${P}/ffmpeg/lib/pkgconfig"
cp "${B}/dxbc-spirv/libdxbc_spv.a" "${P}/dxbc-spirv/"
cp "${B}"/spirv-cross/libspirv-cross-{msl,glsl,core}.a "${P}/spirv-cross/"
touch "${P}/spirv-cross/.built"
cp "${B}/sm3msl_lib.o" "${P}/"
FFV="$(git -C "${FW}/third_party/ffmpeg" describe --tags 2>/dev/null || echo n7.1)"
cat > "${STAGE}/dmg/Third-party.txt" <<EOF
OpenHex is built on your Mac from your own copy of Sonic Lost World. The installer carries no game code or data.
Sonic Lost World (c) SEGA. OpenHex is an unofficial fan project, not affiliated with or endorsed by SEGA.

Carried in "Install OpenHex.app" (Contents/Resources/source):

- OpenHex, by BittahBandit1: https://github.com/BittahBandit1/OpenHex
- Recomp-Framework, by NightSightProductions (MIT): https://github.com/BittahBandit1/Recomp-Framework
  (branch slw-metal-backend). The installer wizard and steam_shortcut.py are adapted from NightSightProductions'
  DOOM Eternal Recomp (MIT).
- FreeType 2.13.3 (FreeType License): portions of this software are copyright (c) The FreeType Project
  (www.freetype.org). All rights reserved. Source in source/OpenHex/external/freetype.
- FFmpeg ${FFV} (LGPL 2.1 or later), built as static libraries (prebuilt/ffmpeg): only the ASF demuxer, the WMV,
  VC-1 and WMA decoders, swscale and swresample. Source: https://github.com/FFmpeg/FFmpeg/tree/${FFV}; the configure
  options are in source/Recomp-Framework/win32/ffmpeg.mk. The app links them statically; its other object files are
  produced on your Mac by the installer from the carried source, so it can be relinked with a modified FFmpeg.
- dxbc-spirv (MIT, by Philip Rebohle): https://github.com/doitsujin/dxbc-spirv (prebuilt/dxbc-spirv)
- SPIRV-Cross (Apache License 2.0, by The Khronos Group): https://github.com/KhronosGroup/SPIRV-Cross
  (prebuilt/spirv-cross)
EOF
cp "${STAGE}/dmg/Third-party.txt" "${P}/THIRD_PARTY.txt"

sed -e "s/@VERSION@/${VERSION}/g" -e "s/@MIN_MACOS@/${MIN_MACOS}/g" "${SETUP}/InstallerInfo.plist" > "${INSTALLER}/Contents/Info.plist"
xcrun swiftc -O -swift-version 5 -target "arm64-apple-macos${MIN_MACOS}" "${SETUP}/Installer.swift" -o "${INSTALLER}/Contents/MacOS/installer"
[[ -f "${SETUP}/WelcomeImage.png" ]] && cp "${SETUP}/WelcomeImage.png" "${INSTALLER}/Contents/Resources/"
# The installer's icon: docs/logo.png when there is one (OpenHex's own artwork; never the game's)
if [[ -f "${ROOT}/docs/logo.png" ]]; then
    ICONSET="${STAGE}/AppIcon.iconset"
    rm -rf "${ICONSET}" && mkdir -p "${ICONSET}"
    for size in 16 32 128 256 512; do
        sips -z "${size}" "${size}" "${ROOT}/docs/logo.png" --out "${ICONSET}/icon_${size}x${size}.png" >/dev/null
        sips -z $((size * 2)) $((size * 2)) "${ROOT}/docs/logo.png" --out "${ICONSET}/icon_${size}x${size}@2x.png" >/dev/null
    done
    iconutil -c icns "${ICONSET}" -o "${INSTALLER}/Contents/Resources/AppIcon.icns"
fi

# Ad hoc signature: Apple Silicon only runs signed code. Distribution outside this Mac needs a Developer ID
# signature and notarization; set SIGN_ID to use one.
SIGN_ID="${SIGN_ID:--}"
SIGN_OPTS=()
[[ "${SIGN_ID}" != "-" ]] && SIGN_OPTS=(--options runtime --timestamp)
codesign --force --sign "${SIGN_ID}" "${SIGN_OPTS[@]+"${SIGN_OPTS[@]}"}" "${INSTALLER}"

[[ -f "${ROOT}/LICENSE" ]] && cp "${ROOT}/LICENSE" "${STAGE}/dmg/License.txt"
rm -f "${DMG}"
hdiutil create -volname "Install ${APP_NAME}" -srcfolder "${STAGE}/dmg" -ov -format UDZO "${DMG}" >/dev/null
echo "Created ${DMG} ($(du -h "${DMG}" | cut -f1))"
