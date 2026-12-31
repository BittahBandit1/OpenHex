#!/bin/bash
# Mesa's Turnip (the open Vulkan driver for Adreno graphics, MIT) for Android, from source: android_turnip.sh OUT_DIR NDK
# Needs git, meson 1.7+, ninja, bison, flex, glslangValidator, and Python's mako, pyyaml and packaging.
set -e
OUT="$1"; NDK="$2"; COMMIT=995ba814553dbc124d9f841f550d9ce210f865f5   # 27.0.0-devel, 28 December 2026: has the Adreno 710 and 722
mkdir -p "$OUT"; cd "$OUT"
[ -d mesa ] || { mkdir mesa; git -C mesa init -q; git -C mesa remote add origin https://gitlab.freedesktop.org/mesa/mesa.git; }
git -C mesa fetch -q --depth 1 origin $COMMIT; git -C mesa checkout -q FETCH_HEAD
BIN="$NDK/toolchains/llvm/prebuilt/$(ls "$NDK/toolchains/llvm/prebuilt" | head -1)/bin"
cat > cross.ini <<I
[binaries]
ar = '$BIN/llvm-ar'
c = ['$BIN/aarch64-linux-android33-clang']
cpp = ['$BIN/aarch64-linux-android33-clang++', '-fno-exceptions', '-fno-unwind-tables', '-fno-asynchronous-unwind-tables', '--start-no-unused-arguments', '-static-libstdc++', '--end-no-unused-arguments']
c_ld = 'lld'
cpp_ld = 'lld'
strip = '$BIN/llvm-strip'
pkg-config = 'false'
[host_machine]
system = 'android'
cpu_family = 'aarch64'
cpu = 'armv8'
endian = 'little'
I
rm -rf build
meson setup build mesa --cross-file cross.ini -Dbuildtype=release -Dplatforms=android -Dplatform-sdk-version=33 -Dandroid-stub=true \
    -Dandroid-libbacktrace=disabled -Degl=disabled -Dgallium-drivers= -Dvulkan-drivers=freedreno -Dfreedreno-kmds=kgsl -Dstrip=true
ninja -C build src/freedreno/vulkan/libvulkan_freedreno.so
"$BIN/llvm-strip" -o libvulkan_freedreno.so build/src/freedreno/vulkan/libvulkan_freedreno.so
