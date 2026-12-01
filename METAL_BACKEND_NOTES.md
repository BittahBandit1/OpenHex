# Native Metal backend — working notes (Claude, 2026-11-30)

## Why
DXVK + KosmicKrisp: ~65 ms GPU per Windy Hill frame (1033 draws, 30 Vulkan render passes, 0 CPU/GPU syncs after the
dynamic-buffer DISCARD promotion). Suspected: per-draw Metal encoder splits inside KosmicKrisp (unconfirmed — an Xcode
GPU capture would settle it). Title screen: 62 draws, 7 ms.

## Design (differs from NATIVE_METAL_PLAN.md on purpose)
Keep `d3d9_bridge.cpp` unchanged (COM wrappers, staging locks, D3DX loaders incl. the FillTexture fix, frame capture,
buffer DISCARD promotion). Add `d3d9_mtl.cpp`: a host implementation of the standard d3d9.h interfaces on mtl_render.
`D3D9_BACKEND=metal` links bridge + d3d9_mtl; `load_backend()` returns its Direct3DCreate9 instead of dlopen'ing DXVK.
- Stub bases for all 494 methods: `win32/tools/gen_d3d9_stubs.py` -> `runtime/d3d9_mtl_stubs.h` (logs once, E_NOTIMPL).
- Buffers: storage gmalloc'd in the guest window (mtl_render binds by guest address). DISCARD renames to fresh storage,
  old storage freed once `mtlr_wait_seq`/seq of last use passed. Lock returns G2H(storage + off).
- *UP draws: copy vertex/index data into a per-frame guest ring (data is on the guest stack).
- Textures: mtlr_tex_create; LockRect -> host staging; UnlockRect -> mtlr_tex_upload(_rect). RT readback: mtlr_tex_download.
- Surfaces = (texture, face, level); backbuffer surface wraps mtlr_backbuffer().
- Queries: EVENT -> mtlr_fence / mtlr_fence_done; OCCLUSION -> report visible (TBD).
- Present -> mtlr_present. StretchRect -> mtlr_copy. Clear -> mtlr_clear.

## Methods the game uses (RT_D3D9_TRACE, boot+title, 45 s)
Per frame: SetSamplerState, SetRenderState, SetTexture, Set{Pixel,Vertex}ShaderConstant{F,B}, SetRenderTarget,
SetDepthStencilSurface, SetViewport, SetScissorRect, Set{Pixel,Vertex}Shader, SetVertexDeclaration, SetStreamSource(+Freq),
SetIndices, DrawPrimitiveUP, DrawIndexedPrimitiveUP, DrawIndexedPrimitive (gameplay), GetBackBuffer, GetDepthStencilSurface
(returns NOTFOUND by design), StretchRect, Begin/EndScene, Present, Query Issue/GetData, buffer Lock (flags 0 on dynamic).
Setup: Create{Texture,VertexShader,PixelShader,Query,VertexDeclaration,VertexBuffer,IndexBuffer,AdditionalSwapChain},
GetSurfaceLevel, GetDesc, GetDeviceCaps, adapter mode queries, CreateDeviceEx, ResetEx.
Formats seen: A8R8G8B8, X8R8G8B8, A16B16G16R16F (HDR targets 1280x720, 640x360, 320x180, 160x90, 64/16/4/1 luminance chain),
DXT1/3/5, INTZ (depth read back as texture, via the game's RAWZ->INTZ wrapper at 0xc55030), D24S8 1024x1024 shadow map
sampled on stages 7 and 13 (needs hardware depth compare = Sm3SamplerState.use_dref).

## mtl_render.m gaps to fill
- No int/bool constant buffers (SM3_CBV_INT / SM3_CBV_BOOL): add mtlr_set_consts_i / mtlr_set_consts_b and bind them.
- use_dref never set: set for depth-format textures that are not INTZ/DF16/DF24 (D3D9 "hardware shadow map" semantics).
- FVF draws (D3DX sprite path) need an FVF -> vertex layout conversion in d3d9_mtl.

## Frame structure (capture, Windy Hill 1)
Single forward pass into RGBA16F 1280x720, no MRT; ~30 RT switches; post chain 640x360/320x180/160x90 bloom,
64->16->4->1 log-luminance, 1x1 exposure; final to X8R8G8B8 backbuffer. Light-scattering LUT 32x32 (D3DXFillTexture) on s9.
