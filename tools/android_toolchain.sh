#!/bin/bash
# The on-phone builder's toolchain (Makefile.android: toolchain): what the OpenHex app needs to translate the player's
# own slw.exe and compile it on the phone, as the macOS installer does on a Mac. Nothing from the game is in it.
#   Python 3.14 + capstone      run the framework's translator (win32/tools/recomp_w32.py)
#   clang 21 + lld              compile the translated C and link the game library (libmain.so)
#   Android's C headers, the framework's runtime headers, and the prebuilt rest of the game library (the runtime, the
#   Vulkan renderer, SDL glue, FFmpeg, dxbc-spirv: open source, built by Makefile.android)
# Python, clang and lld come from Termux's package repository (Android builds of them, Apache-2.0 / PSF licenses).
#
# Usage: tools/android_toolchain.sh BUILD_DIR FW NDK
#   writes BUILD_DIR/toolchain/ (assets/toolchain.zip's contents) and BUILD_DIR/exe/ (the three programs, which go into the
#   APK's lib/arm64-v8a/ as libpython_exe.so, libclang_exe.so, liblld_exe.so: Android runs programs only from there)
set -euo pipefail
B="$(cd "$1" && pwd)"; FW="$(cd "$2" && pwd)"; NDK="$3"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
REPO=https://packages.termux.dev/apt/termux-main
PKGS="clang libllvm lld libc++ libandroid-support libandroid-posix-semaphore libffi libxml2 zlib zstd liblzma libbz2
      libexpat libiconv python ndk-sysroot capstone"
T="$B/termux"; mkdir -p "$T/debs" "$T/root"
if [ ! -f "$T/.done" ]; then
    curl -fsSL -o "$T/Packages" "$REPO/dists/stable/main/binary-aarch64/Packages"
    for p in $PKGS; do
        f="$(awk -v p="$p" '$1=="Package:"{cur=$2} $1=="Filename:" && cur==p {print $2; exit}' "$T/Packages")"
        [ -n "$f" ] || { echo "termux package $p not found" >&2; exit 1; }
        echo "  $p: $(basename "$f")"
        curl -fsSL -o "$T/debs/$p.deb" "$REPO/$f"
        (d="$T/x.$p"; rm -rf "$d"; mkdir -p "$d"; cd "$d" && ar x "$T/debs/$p.deb" && tar xf data.tar.* -C "$T/root"; rm -rf "$d")
    done
    touch "$T/.done"
fi
U="$T/root/data/data/com.termux/files/usr"
TC="$B/toolchain"; rm -rf "$TC"; mkdir -p "$TC/usr/lib" "$TC/work/tools" "$TC/work/runtime" "$TC/link" "$B/exe"

# the programs
cp "$U/bin/python3.14" "$B/exe/libpython_exe.so"
cp "$U/bin/clang-21" "$B/exe/libclang_exe.so"
cp "$U/bin/lld" "$B/exe/liblld_exe.so"
# their libraries, under the names their NEEDED entries use (real files: a zip keeps no links)
for l in libLLVM.so libclang-cpp.so libc++_shared.so libandroid-support.so libandroid-posix-semaphore.so libffi.so \
         libpython3.14.so libcapstone.so libiconv.so libcharset.so \
         libxml2.so.16 libz.so.1 libzstd.so.1 liblzma.so.5 libbz2.so.1.0 libexpat.so.1; do
    cp -L "$U/lib/$l" "$TC/usr/lib/$l"
done
cp -LR "$U/lib/clang/21" "$TC/usr/lib/clang-include"; rm -rf "$TC/usr/lib/clang-include/"{lib,share,bin}
mkdir -p "$TC/usr/lib/clang/21"; mv "$TC/usr/lib/clang-include/include" "$TC/usr/lib/clang/21/include"; rm -rf "$TC/usr/lib/clang-include"
cp -LR "$U/include" "$TC/usr/include"
# Python's standard library, without what a translator never uses
cp -LR "$U/lib/python3.14" "$TC/usr/lib/python3.14"
for d in test idlelib tkinter turtledemo ensurepip site-packages; do rm -rf "$TC/usr/lib/python3.14/$d"; done
find "$TC/usr/lib/python3.14" -name __pycache__ -prune -exec rm -rf {} +
mkdir -p "$TC/usr/lib/python3.14/site-packages"
python3 -m pip download --quiet --no-deps --only-binary=:all: --platform manylinux2014_x86_64 -d "$T/cs" capstone==5.0.7
(cd "$T" && rm -rf csw && mkdir csw && cd csw && python3 -m zipfile -e "$T"/cs/capstone-5.0.7-*.whl .)
cp -R "$T/csw/capstone" "$TC/usr/lib/python3.14/site-packages/"
cp "$U/lib/libcapstone.so" "$TC/usr/lib/python3.14/site-packages/capstone/lib/libcapstone.so"   # (the Android build)

# the translator and what it needs
cp "$FW/win32/tools/recomp_w32.py" "$FW/win32/tools/regflow.py" "$FW/win32/tools/pe32.py" "$ROOT/tools/translate_android.py" "$TC/work/tools/"
cp "$ROOT/starts.txt" "$ROOT/reapply_fixes.py" "$TC/work/"
cp "$FW/win32/runtime/"*.h "$TC/work/runtime/"

# linking libmain.so: the NDK's start/end objects, C++ runtime and system library stubs, and the prebuilt game library
SR="$NDK/toolchains/llvm/prebuilt/$(ls "$NDK/toolchains/llvm/prebuilt" | head -1)"
API=29
cp "$SR/sysroot/usr/lib/aarch64-linux-android/$API/"{crtbegin_so.o,crtend_so.o,libc.so,libm.so,libdl.so,liblog.so,libandroid.so} "$TC/link/"
cp "$SR/sysroot/usr/lib/aarch64-linux-android/"{libc++_static.a,libc++abi.a} "$TC/link/"
cp "$SR"/lib/clang/*/lib/linux/aarch64/libunwind.a "$TC/link/"
cp "$SR"/lib/clang/*/lib/linux/libclang_rt.builtins-aarch64-android.a "$TC/link/"
# (meson makes dxbc-spirv a thin archive, which only points at its object files: a real one)
AR="$SR/bin/llvm-ar"
rm -f "$TC/link/libdxbc_spv.a"
(cd "$B/dxbc-spirv" && "$AR" rcs "$TC/link/libdxbc_spv.a" $("$AR" t libdxbc_spv.a))
cp "$B/libopenhex_rt.a" "$B/ffmpeg/lib/"{libavformat.a,libavcodec.a,libswscale.a,libswresample.a,libavutil.a} "$TC/link/"
# what a build on the phone depends on: when any of it changes, the app builds the game again (Files.java: kitVersion)
mkdir -p "$B/assets"
(cd "$TC" && find work link -type f | LC_ALL=C sort | xargs cat; cat "$ROOT/android/java/io/github/bittahbandit1/openhex/Builder.java") | python3 -c "import hashlib,sys; print(hashlib.sha256(sys.stdin.buffer.read()).hexdigest()[:16])" > "$B/assets/kit-version"
du -sh "$TC" "$B/exe"; cat "$B/assets/kit-version"
