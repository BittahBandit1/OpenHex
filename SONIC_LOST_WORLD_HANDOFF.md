# Sonic Lost World — Recomp Handoff

## Status: **boots and renders 3D gameplay**

The game runs on Apple Silicon (arm64) through the Recomp-Framework `win32/` target
(i386 PE32 static recompiler + D3D9-on-DXVK/KosmicKrisp-on-Metal). It boots, plays the
opening FMV, shows the title screen, and selecting **Continue / New Game** loads into a
3D level and renders (draw calls + shaders + `Present`). It has run 4+ minutes repeatedly
with no crash.

## Run it

```bash
cd /Users/piestudios/Documents/deepseek-harness/default-workspace/slw-recomp
VK_ICD_FILENAMES="$PWD/build/kosmickrisp/kosmickrisp_icd.json" ./build/SonicLostWorld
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
