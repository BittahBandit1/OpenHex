# OpenHex (Sonic Lost World) — Recomp Handoff

## Status: **boots and renders 3D gameplay**

The game runs on Apple Silicon (arm64) through the Recomp-Framework `win32/` target
(i386 PE32 static recompiler + D3D9-on-DXVK/KosmicKrisp-on-Metal). It boots, plays the
opening FMV, shows the title screen, and selecting **Continue / New Game** loads into a
3D level and renders (draw calls + shaders + `Present`). It has run 4+ minutes repeatedly
with no crash.

## Run it

```bash
cd OpenHex   # next to Recomp-Framework
VK_ICD_FILENAMES="$PWD/build/kosmickrisp/kosmickrisp_icd.json" ./build/OpenHex.app/Contents/MacOS/OpenHex
```

Optional:
- `MTL_HUD_ENABLED=1` — Metal performance HUD overlay.
- `RT_AUTOKEYS="40:a/200"` — synthetic input (controller `a/b/x/y/start/back/pup/pdown/pleft/pright`, keyboard `ret/esc/space/up/down/left/right`). e.g. `40:ret/150,50:ret/150`.
- `RT_D3D9_TRACE=1` — log every D3D9 call.

## What was fixed to get here

1. **All unsupported x86 instructions implemented** (`recomp_w32.py`): `cvtps2pi`, `cvttps2pi`,
   `pextrw`/`pinsrw` (MMX), `mov r/m16,sreg` (segment selectors), `out/in`, `salc`, `aad`,
   `lds/les`, `retf`, `iretd`, `enter` (level>0), `fnsave/frstor`. UNSUPPORTED list is now empty.
2. **Missed function entry points** (`starts.txt`): all of the CRT `memcpy`/`memmove` entry
   points — both the `jmp [reg*4+table]` jump-table targets and the embedded negative-index
   jump-table targets of the unrolled copy loops. ~60 addresses total.
3. **Two guest register-clobber bugs** (translator stack imbalance in indirect calls):
   - `F_9601a0` (Steam-callback loop) clobbered `edi`/`ebx`/`esi` → corrupted delegate dispatch.
   - `F_525250` (SteamFriends method) clobbered `esi` → NULL-pointer crash in the title screen.
   Fixed with host-local register preservation. `reapply_fixes.py` re-applies them after `make gen`.
4. **D3DX9 shims implemented** (were returning `E_FAIL`): DDS texture loading
   (`D3DXCreateTextureFromFileInMemory`/`...Ex`), `ID3DXSprite` (2D quads), `ID3DXFont` (non-NULL stub).
5. **Input**:
   - Keyboard: `user32_GetKeyboardState`/`GetKeyState` were all-zeros stubs — fixed.
   - XInput **1.3** ordinals were unshimmed (only 1.4 was) — added.
   - dinput8 had no joystick — added `GUID_SysJoystick` + `DIJOYSTATE` mapping.
   - DS4 confirmed: `[gamepad] DUALSHOCK 4 Wireless Controller connected as player 1`.
6. **Steam**: offline Steam ID set to the user's account (`0x1100001147b02ff`) so the save
   `76561198303871743.sdat` is loaded.

## Known remaining items (non-blocking)

- **Audio (needs a listening pass)**: the game's sound is **CRI ADX2** (`CRI NcVoice XAudio2/PCx86`
  middleware), *not* XAudio2 directly. It does **not** `LoadLibrary("xaudio2_9.dll")` (no such string
  exists in the exe), so the runtime's XAudio2-on-AudioUnit engine is never entered. Its only COM call is
  a WMA decoder MFT (`CoCreateInstance {5a508685-a254-4fba-9b82-9a24b00306af}`) which returns
  "not registered". `kernel32_GetProcAddress` now also resolves xaudio2 ordinals (1/2/3 →
  `XAudio2Create`/`CreateAudioReverb`/`CreateAudioVolumeMeter`) in case a path loads it by ordinal.
  The ADX output device is still unidentified — **listen for BGM/SFX in-game to confirm.**
- `GetDepthStencilSurface` returns `D3DERR_NOTFOUND` once per frame — the game clears the
  depth surface after each pass, so this looks benign (game renders fine).
- The D3DX sprite uses the legacy fixed-function FVF path (works for the title screen); the
  in-game 3D uses shaders (confirmed compiling via `CreateVertexShader`/`CreatePixelShader`).

## Crash-hunting status

Ran the game for 220+ seconds with repeated Enter presses (Continue + menu navigation + level play):
**no crash** (no `unknown address`, `bad_insn`, or signal). The `memcpy`/`memmove` entry points are the
main crash source and are now fully enumerated (see `starts.txt`). Deeper per-level testing needs manual
navigation through the world map.

## Rebuild after `make gen`

```bash
make gen          # wipes gen/ edits
python3 reapply_fixes.py   # re-applies F_9601a0 + F_525250 register-preservation fixes
make boot
```

## MetalFX Temporal + render scale (2026-12-05)
- Display > Anti-aliasing: Off / FXAA / MetalFX Temporal (display.cfg `aa=`, legacy `fxaa=` still read). Applies live.
- Render scale was broken (scene viewport drawn full-size into the shrunk target: zoomed top-left quarter). Now a
  "virtual resolution": scaled Metal textures keep the game-visible size (MSurface/MTexBase `sx, sy`); viewport,
  scissor, Clear, ColorFill and StretchRect rects are scaled. Depth buffers keep their size and get a scaled twin
  (`MSurface::alt`, picked in apply_targets, returned by tex_of) when bound with a scaled color target.
- MetalFX (d3d9_mtl.cpp `mfx_*`, mtl_render.m `mtlr_mfx_upscale`): scene draws (big fp16 target + depth + VS declaring
  c224) get a Halton(2,3) sub-pixel viewport jitter; VP = c224..227 * c228..231 (registers are columns). The upscale
  runs at the first draw into the game's final target (the surface it StretchRects to the backbuffer) that samples a
  big fp16 texture; that texture is replaced by the MetalFX output for the rest of the frame.
- Motion: camera from depth (compute), then moving objects re-drawn into the motion texture by a wrapper of the game's
  own VS (generated MSL: entry point -> `_body`, run with this and last frame's c28..c102 palette, c224..c235), keyed
  per draw by mesh + order (`mfx_object`). Signs measured: jitter +1, motion +1 (-1 ghosts visibly).
- Testing hooks (only with RT_CAPTURE_DIR): `cap/trace` logs one frame's pass structure; `cap/mfxctl` = "on jsign mvsign debug"
  (debug 1 shows |motion| x100). claude-runs/mfxstat.py measures temporal noise/sharpness, go.sh enters Desert Ruins.
- Cost: GPU ~2 ms -> ~6-7.5 ms/frame at 1920x1200 output (M-series, 60 Hz pacing so clocks may be low).
- Not done: render scale >100% (SSAA) disables MetalFX (no jitter, no AA); no reset on camera cuts beyond scene-less frames.

## Render-scale sharpness fix + MSAA (2026-12-05, afternoon)
- Soft reduced Render Scale was a hidden resample: the game bakes a D3D9 half-pixel shift (half a *game* pixel, for
  the size it thinks the target is) into its full-screen quads; the renderer's own half-pixel viewport offset is half a
  *Metal* pixel. For scaled targets those no longer cancelled, so every copy into a scaled target sampled between
  texels. set_viewport_scaled now offsets by 0.5*scale. Found with the trace's per-pass dumps (cap/trace ->
  cap/stage_NN_*.raw, claude-runs/stages.py): 50% MetalFX input sharpness +45%, final 50% ~= 100%.
- Window-size 8-bit render-target *textures* (the scene's DOF copy) are now render-scaled too (not RT surfaces: the
  game's final image + UI is one). Didn't change sharpness measurably, but avoids an up/down resample.
- MSAA: Display > Anti-aliasing > MSAA 2x/4x/8x (unsupported counts greyed out; M3 Pro: 8x unsupported, the renderer
  falls back to the highest supported). Scene HDR targets + window-size depth textures are marked (mtlr_tex_msaa_ok);
  a pass whose every attachment is marked draws into multisampled twins resolved at pass end (depth: sample 0).
  Applies live. Cost at 1920x1200: ~+2.3 ms GPU for 2x/4x. Doesn't smooth alpha-tested foliage (no alpha-to-coverage).
- Metal refuses some pipelines whose fragment writes depth (all multisampled ones, and single-sampled ones after MSAA
  was on); when the draw has depth writes off, a variant of the pixel shader without the depth output is built from its
  cached source (ps_without_depth: needs shader_cache_v2/ps_*.metal). ps_e63fdf0d (backdrop composite) is the case.
- mfxctl now "on jsign mvsign debug fxaa msaa".

## iPad build, 2027-01-01 (replaces parts of the section below)
- Runs as a Mac Catalyst app (runner: `catalyst build`, `runcat <secs>`; home folder claude-runs/cat-home): boots, saves,
  menus, Options > Video, cutscenes and Windy Hill 1 played with scripted touches. Not yet run on a real iPad.
- UIScene life cycle (RtSceneDelegate): the iOS 27 SDK's apps don't start without it.
- Touch controls are RtTouchPad (uikit32.m), the Android TouchPad's layout, fed to gamepad.m by gamepad_touch. The gear button
  is gone: settings are in the game's Options. Key scripts also take `t<x>-<y>[/ms]` (a finger, in points) and `shot`.
- Personal build: the game in OpenHex.app/Game, linked into Documents/Sonic Lost World at every start (game.c,
  link_bundled_game), because the game writes its saves next to its files. claude-runs/ios.mk sets IPA_GAME and IPA_OUT.

## iPad build (2026-12-05 evening) — built, NOT yet run on any iOS runtime
- `make -f Makefile.ios ipa` -> build-ios/OpenHex.ipa (unsigned, ad-hoc signed with ios/OpenHex.entitlements:
  extended-virtual-addressing + increased-memory-limit; the user signs it with Signulous). Runner: `ios probe|deps|ipa`,
  `iossim build|run|stop|shot` (tools/ios_sim.sh; needs an iOS Simulator runtime: none installed yet).
- win32.mk PLATFORM=ios|iossim (iPhoneOS / Simulator SDK, IOS_MIN 17.0); ffmpeg.mk and sm3msl.mk cross-build for it.
- Runtime: RT_GUEST_BASE_DYNAMIC (cpu32.h/rt32.c) puts the 4 GiB guest window wherever mmap can (4 GiB aligned if
  possible); mtl_render wraps at most maxBufferLength of it; RemoteIO audio; rt_fold_case on (case-sensitive FS);
  logs + display.cfg in Documents/OpenHex; game files in Documents/Sonic Lost World (Files app), an on-screen message
  if missing. uikit32.m: full-screen CAMetalLayer view, GCVirtualController touch controls while no real pad
  (gamepad.m: a freed player 1 is taken over by the next pad), gear button = Display settings, GPU work paused in the
  background (rt_app_wait_active), RT_KEYS_FILE pad scripting. MetalFX compiled out in the Simulator SDK.
- First-launch defaults: resolution native, render_scale 0.75, aa metalfx.
