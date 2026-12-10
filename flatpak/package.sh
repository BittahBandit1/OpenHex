#!/bin/sh
# Builds the OpenHex (Sonic Lost World) Flatpak bundle for aarch64 from the cross-built tree.
set -e
ID=io.github.bittahbandit1.OpenHex
P=$(cd "$(dirname "$0")/.." && pwd); LW=${1:-$P/../linux-work}; W=$P/build-flatpak
GL=$HOME/.local/share/flatpak/runtime/org.freedesktop.Platform.GL.default/aarch64/25.08/active/files; [ -d "$GL" ] || GL=/var/lib/flatpak/runtime/org.freedesktop.Platform.GL.default/aarch64/25.08/active/files
rm -rf $W/fp && mkdir -p $W/fp && cd $W/fp
flatpak build-init --arch=aarch64 app $ID org.freedesktop.Sdk org.freedesktop.Platform 25.08
F=app/files
mkdir -p $F/bin $F/lib/turnip $F/share/game $F/share/openhex $F/share/applications $F/share/metainfo $F/share/icons/hicolor/128x128/apps $F/share/icons/hicolor/64x64/apps
llvm-strip -o $F/bin/OpenHex $P/build-linux/OpenHex
cp $P/flatpak/openhex-launch $F/bin/
cp $P/orig.exe $F/share/game/orig.exe
llvm-strip -o $F/lib/libdxvk_d3d9.so.0 $LW/dxvk-build/src/d3d9/libdxvk_d3d9.so.0.30101
ln -s libdxvk_d3d9.so.0 $F/lib/libdxvk_d3d9.so
cp $GL/lib/libvulkan_freedreno.so $F/lib/turnip/
cp -L $GL/lib/libdrm.so.2 $F/lib/turnip/
printf '{\n  "ICD": { "api_version": "1.4.0", "library_arch": "64", "library_path": "/app/lib/turnip/libvulkan_freedreno.so" },\n  "file_format_version": "1.0.1"\n}\n' > $F/lib/turnip/freedreno_icd.json
cp $P/flatpak/dxvk.conf $F/share/openhex/
cp $P/flatpak/$ID.desktop $F/share/applications/
cp $P/flatpak/$ID.metainfo.xml $F/share/metainfo/
cp $P/flatpak/icon128.png $F/share/icons/hicolor/128x128/apps/$ID.png
cp $P/flatpak/icon64.png $F/share/icons/hicolor/64x64/apps/$ID.png
flatpak build-finish app --command=openhex-launch --share=ipc --socket=wayland --socket=fallback-x11 --socket=pulseaudio \
    --device=all --filesystem=/run/media --filesystem=/media --filesystem=/mnt --filesystem=home:ro
flatpak build-export --arch=aarch64 repo app stable
flatpak build-bundle --arch=aarch64 --runtime-repo=https://dl.flathub.org/repo/flathub.flatpakrepo repo $P/build-flatpak/OpenHex-aarch64.flatpak $ID stable
