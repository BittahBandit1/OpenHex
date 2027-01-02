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
- Anti-aliasing: MetalFX Temporal, FXAA, or MSAA 2x/4x/8x; on Android, Snapdragon GSR 2 or AMD FSR 3. MetalFX, GSR 2 and
  FSR 3 also upscale when the render scale is below 100%.
- Render scale for the 3D scene, a frame cap, full screen and a frame rate counter. All of these are in the game's own menu,
  under **Options › Video**, from the title screen or the pause menu, and apply live.
- The game's own settings (depth of field, grass, shadows, volume) are remembered between launches.
- Controllers through Game Controller (Xbox, DualShock 4, DualSense, MFi) plus keyboard. Shift works as sprint on Mac
  keyboards, which have no Right Ctrl.
- Steam Play launching on macOS through NightSight Recomp (NSR) and NotProton. Steam playtime, presence and the
  overlay all work.
- Saves use the same `.sdat` files as the Windows release, so a save from a PC works. Steam Cloud keeps them in sync with
  your other devices: through Steam Play on the Mac, and built into the app on Android.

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
**Files › On My iPad › OpenHex › Sonic Lost World**. Saves are in the same folder. Touch controls, in the same layout as the
Android app's, appear when no controller is connected, and the picture's settings are in the game under **Options › Video**.

For yourself only, a build can carry your own copy of the game inside, so there is nothing to copy on the iPad. **Never share
it**: it is SEGA's game.

```sh
make -f Makefile.ios deps personal IPA_GAME="/path/to/Sonic Lost World" IPA_OUT="/path/for/the/ipa"
```

`make -f Makefile.ios PLATFORM=catalyst catapp IPA_GAME=…` builds the same app for the Mac, for testing.

### Android

The app contains no game files. On the phone, it signs in to Steam with a QR code, downloads your own copy of the game,
then translates and compiles it there. No PC is needed, and your Steam password never enters the app.

You need:

- Android 13 or later on a 64-bit ARM phone with Vulkan 1.1. It is tuned for Snapdragon (845 or newer) and has been
  tested on a Motorola Edge 2024 (Snapdragon 7s Gen 2), a Retroid Pocket Duo Lite Plus and a Retroid Pocket Nova.
- About 8 GB for the game, plus room for the build. The app checks before it starts.
- A controller, or the touch controls: an on-screen Xbox-style controller shows while no controller is connected.
  Tap LT or RT twice quickly to keep it held, and once more to let go.

On the Edge 2024 the build takes about 14 minutes. After that, the icon starts the game. Hold the icon for **Setup**.
The 3D scene renders at 65% scale by default; change it in the game under **Options › Video**. Tropical Coast Zone 1 runs
at about 56 fps that way on the Edge 2024. On devices with Adreno graphics, **Graphics Driver** in the same place switches
to Mesa's Turnip driver from the next start (experimental).

With a render scale below 100%, set **Anti-Aliasing** to **GSR 2** or **FSR 3** for a much sharper picture. On a Snapdragon 8
Gen 2, upscaling to 1280×960, GSR 2 takes about 0.6 ms of GPU time per frame and FSR 3 about 5: start with GSR 2 on slower
phones.

#### Steam Cloud saves

When you are signed in to Steam, the app checks Steam Cloud each time you start the game and fetches a newer save. It
uploads yours when you go to the home screen and when you quit. Without a connection the game starts as usual, and the save
is uploaded the next time. If this device and Steam Cloud both have new progress, the app asks which one to keep.

If you copied the game files yourself, hold the icon, open **Setup** and choose **Sign in to Steam to sync your save**. The
same page turns Steam Cloud off. Before a save is replaced, a copy goes to `Documents/OpenHex/Save backups`.

The save is the `.sdat` file next to the game files.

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

(For a build from source, `tools/steam_play.sh setup` does both commands.)

### Settings

| Where | What |
|---|---|
| Options › Video, in the game | Aspect ratio, resolution, render scale, anti-aliasing, frame cap, full screen, depth of field, grass, shadows, FPS counter |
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
- The iPad build has not had a full playthrough yet.
- Audio is the game's own CRI middleware. Report anything that sounds wrong.

## Credits and licences

- **OpenHex** by BittahBandit1.
- **Recomp-Framework** by NightSightProductions (MIT).
- **FreeType**: portions of this software are copyright © The FreeType Project (www.freetype.org). All rights
  reserved. Used under the FreeType License (`external/freetype/LICENSE.TXT`).
- **FFmpeg** (LGPL), and **SPIRV-Cross** and **dxbc-spirv** for the shader converter, through Recomp-Framework.
- **SDL3** (zlib), **JavaSteam** (MIT) and its dependencies (`android/libs.txt`), and the LZMA decoder from **7-Zip**
  (public domain), **Mesa**'s Turnip driver (MIT) and **libadrenotools** (BSD 2-Clause), in the Android app.
- **Snapdragon Game Super Resolution 2** (BSD 3-Clause) and **AMD FidelityFX Super Resolution 3** (MIT), through
  Recomp-Framework (`third_party/upscalers`).
- Sonic Lost World © SEGA. OpenHex is an unofficial fan project, not affiliated with or endorsed by SEGA. It contains
  no SEGA code or assets.
