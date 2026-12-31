# OpenHex

**OpenHex** is a native port of **Sonic Lost World** (PC, 2015) to Apple Silicon Macs and Android, with experimental iPad and
Linux (ARM64) builds. It is a static recompilation: the game's 32-bit Windows executable is translated ahead of time
into C, compiled for arm64, and linked with a native runtime ([Recomp-Framework](https://github.com/NightSightProductions/Recomp-Framework)).
Direct3D 9 runs on Metal directly (Vulkan on Android). There is no emulator, Wine or Rosetta at run time.

OpenHex contains no game code or assets. You need your own copy of Sonic Lost World from Steam. This project will not support pirated copies of the game.

## Features

- Native Metal renderer (D3D9 → Metal, shader model 3 → Metal Shading Language)
- Any resolution and aspect ratio. The HUD, movies and subtitles keep their 16:9 layout, and the 3D view widens or
  narrows to fit the screen.
- Anti-aliasing: MetalFX Temporal (with render scale, for upscaling), FXAA, or MSAA 2x/4x/8x.
- Render scale for the 3D scene, a frame cap, and full screen. All are in the **Display** menu and apply live.
- Controllers through Game Controller (Xbox, DualShock 4, DualSense, MFi) plus keyboard. Shift works as sprint on Mac
  keyboards, which have no Right Ctrl.
- Steam Play launching on macOS through NightSight Recomp (NSR) and NotProton. Steam playtime, presence and the
  overlay all work.
- Saves use the same `.sdat` files as the Windows release, so a save from a PC works.

## Requirements

- An Apple Silicon Mac on macOS 13 or later. MetalFX needs macOS 13.
- Sonic Lost World from Steam. Use the Windows release: install it through Steam with NSR or NotProton, or copy the
  folder from a PC.
- To build: Xcode Command Line Tools, Python 3, and `meson`, `cmake` and `ninja` (Homebrew).

## Building

OpenHex builds against the `slw-metal-backend` branch of Recomp-Framework, which holds the Metal backend, iPad and
Linux targets this port needs. That branch lives on [BittahBandit1/Recomp-Framework](https://github.com/BittahBandit1/Recomp-Framework/tree/slw-metal-backend)
until it is merged upstream. Clone both side by side, including the framework's submodules:

```sh
git clone https://github.com/BittahBandit1/OpenHex.git
git clone --recurse-submodules -b slw-metal-backend https://github.com/BittahBandit1/Recomp-Framework.git
```

The folders end up like this:

```
some-folder/
├── Recomp-Framework/   (branch slw-metal-backend)
└── OpenHex/
```

1. Copy `slw.exe` from your Sonic Lost World folder to `OpenHex/orig.exe`.
2. Translate the executable and re-apply OpenHex's fixes to the generated code:
   ```sh
   cd OpenHex
   make gen
   python3 reapply_fixes.py
   ```
3. Build the app:
   ```sh
   make app          # build/OpenHex.app
   ```

The first build also builds the framework's dependencies (FFmpeg for the game's WMV videos, and the shader
converter's libraries). FreeType ships as source in `external/freetype` and is compiled into the app.

`make app` puts `orig.exe` inside the app bundle. **Do not share a built app**: it contains SEGA's executable. Share
the source and let people build it with their own copy.

### iOS (experimental)

```sh
make -f Makefile.ios deps ipa    # build-ios/OpenHex.ipa (unsigned)
```

Sign the `.ipa` with your own certificate or signing service. It asks for the extended-virtual-addressing and
increased-memory-limit entitlements. Copy everything in your PC's `Sonic Lost World` folder to
**Files › On My iPad › OpenHex › Sonic Lost World**. Touch controls appear when no controller is connected.

### Android

The app contains no game files. On the phone, it signs in to Steam with a QR code, downloads your own copy of the game,
then translates and compiles it there. No PC is needed, and your Steam password never enters the app.

You need:

- Android 13 or later on a 64-bit ARM phone with Vulkan 1.1. It is tuned for Snapdragon (845 or newer) and has been
  tested on one phone, a Motorola Edge 2024 (Snapdragon 7s Gen 2).
- About 8 GB for the game, plus room for the build. The app checks before it starts.
- A controller.

On the Edge 2024 the build takes about 14 minutes. After that, the icon starts the game. Hold the icon for **Setup**,
where the **Picture** button sets the resolution of the 3D scene: Fast (65%, the default), Balanced (80%) or Sharp
(100%). Tropical Coast Zone 1 runs at about 56 fps on Fast.

Saves are inside the app's own storage, so uninstalling the app deletes them.

To build the APK, install the Android SDK, an NDK, a JDK, `cmake`, `ninja` and `meson`, unpack the SDL3 source release
in `build-android/SDL3-src`, then run:

```sh
make -f Makefile.android probe    # shows which tools were found
make -f Makefile.android apk      # build-android/OpenHex.apk
```

This APK is safe to share. A game library built by `devapk` is not: it contains SEGA's translated code.

### Linux ARM64 (experimental)

`Makefile.linux` builds an SDL3 + DXVK version, and `flatpak/` packages it. See the notes in those files.

## Running

When it starts, OpenHex looks for the game's files in this order:

1. the folder Steam passes it, when it is started through NSR (below)
2. `RT_GAME_DIR`
3. the folder it found or was given last time
4. `Sonic Lost World` in any of Steam's libraries on this Mac
5. a folder you pick (it asks)

Saves, settings (`display.cfg`), the shader cache and the log are kept in `~/Library/Application Support/OpenHex`.
Set `RT_DATA_DIR` to use another folder.

### Steam Play (NSR + NotProton)

With [NotProton](https://github.com/NotProtonNot/NotProton) installed, Recomp-Framework's `tools/nsr.py` makes Steam's
own **Play** button start OpenHex:

```sh
python3 ../Recomp-Framework/tools/nsr.py install
python3 ../Recomp-Framework/tools/nsr.py add --appid 329440 --app /Applications/OpenHex.app \
        --pass-paths --exe 'slw.exe' --name "Sonic Lost World"
```

Then, in Steam, open Sonic Lost World › Properties › Compatibility › *Force the use of a specific Steam Play
compatibility tool* and choose **NightSight Recomp (NSR)**. Leave the game's launch options empty; settings go in
with `nsr.py set-env` instead.

### Settings

| Where | What |
|---|---|
| Display menu | Resolution, aspect ratio, render scale, anti-aliasing, frame cap, full screen |
| `RT_TARGET_FPS=120` | Frame-rate target above 60. Some of the game's systems are tuned for 60 and may misbehave |
| `RT_SHIFT_AS_RCTRL=0` | Turn off Shift-as-sprint |
| `RT_ASPECT_STRETCH=1` | Keep the original stretched 16:9 projection |
| `RT_MFX_OBJ=1` / `0` | Always / never draw moving objects' motion for MetalFX (by default it is skipped when the GPU is over budget) |
| `MTL_HUD_ENABLED=1` | Apple's Metal performance HUD |

## Status

Playable on Mac. Development and testing have been on an M3 Pro at 2560×1600 (16:10), through the first worlds
(Windy Hill, Desert Ruins, Tropical Coast). Later stages are less tested, so please report problems.

Known issues:
- Tropical Coast Zone 3 is the heaviest stage. With MetalFX at 75% render scale it can still drop the odd frame on
  M3 Pro. A lower render scale avoids it.
- On Android with Fast or Balanced, a thin strip at the right edge of the screen shows wrong pixels.
- The iPad build has not had a full playthrough yet.
- Audio is the game's own CRI middleware. Report anything that sounds wrong.

## Credits and licences

- **OpenHex** by BittahBandit1.
- **Recomp-Framework** by NightSightProductions (MIT).
- **FreeType**: portions of this software are copyright © The FreeType Project (www.freetype.org). All rights
  reserved. Used under the FreeType License (`external/freetype/LICENSE.TXT`).
- **FFmpeg** (LGPL), and **SPIRV-Cross** and **dxbc-spirv** for the shader converter, through Recomp-Framework.
- **SDL3** (zlib), **JavaSteam** (MIT) and its dependencies (`android/libs.txt`), and the LZMA decoder from **7-Zip**
  (public domain), in the Android app.
- Sonic Lost World © SEGA. OpenHex is an unofficial fan project, not affiliated with or endorsed by SEGA. It contains
  no SEGA code or assets.
