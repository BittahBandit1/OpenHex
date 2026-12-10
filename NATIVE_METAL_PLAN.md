# OpenHex (Sonic Lost World) — native Metal renderer plan

Goal: replace the D3D9 → DXVK → Vulkan → KosmicKrisp → Metal chain with a direct
D3D9 → Metal renderer, built on the framework's `mtl_render.m` (low-level Metal API)
and `sm3msl` (SM3 bytecode → Metal Shading Language). This removes two translation
layers, cuts GPU/CPU overhead, and gives us direct control of the shadow/lighting
math (the current black-terrain bug lives in the DXVK INTZ shadow path).

Reference: NightSightProductions/RE1-Remake-Recomp (`src/render/rn_sites.c`,
`rn_draw.c`) — same framework, same approach: D3D9 call sites reimplemented natively,
engine draw packets decoded straight into `mtl_render`.

## Architecture

- `src/render/d3d9_metal.cpp` — replaces `d3d9_bridge.cpp` as the D3D9 backend.
  Implements the same COM vtable slots (`d3d9_*_m` tables) but calls `mtlr_*`.
- The D3D9 objects map to native handles:
  - texture/surface → `MtlTex` (via `mtlr_tex_create` / `mtlr_tex_upload`)
  - vertex/index buffer → a guest memory range (`mtlr_set_stream` / `mtlr_set_indices`
    bind by guest address — no copies, no staging)
  - vertex/pixel shader → a bytecode hash from `mtlr_shader_add` (sm3msl)
  - vertex declaration → `mtlr_vertex_layout`
- Guest memory: `mtl_render` maps the whole guest window as one MTLBuffer, so
  buffers and constants are bound by guest address (zero-copy).

## Phases

### Phase 1 — scaffold (this file)
- Makefile: `D3D9_BACKEND=metal` → `W32_RT_CPP = d3d9_metal.cpp`, no DXVK, no Vulkan.
- `mtlr_init()` before `rt_init`; window via `mtlr_set_window`.
- D3D9 creation path: `Direct3DCreate9Ex` → adapter, `CreateDeviceEx` → device.
- Present path: `BeginScene`/`EndScene`/`Present` → `mtlr_present`.

### Phase 2 — resources
- `CreateTexture`/`CreateCubeTexture`/`CreateVolumeTexture` → `MtlTexDesc` + `mtlr_tex_create`.
  D3DFORMAT → MTLPixelFormat table (A8R8G8B8, X8R8G8B8, DXT1/3/5, A16B16G16R16F, INTZ→D32F_S8, ...).
- `LockRect`/`UnlockRect` → staging + `mtlr_tex_upload`.
- `CreateVertexBuffer`/`CreateIndexBuffer` + Lock/Unlock → guest ranges (zero-copy).
- `CreateRenderTarget`/`CreateDepthStencilSurface` → renderable `MtlTex`.
- `CreateVertexDeclaration` → `mtlr_vertex_layout`; `SetFVF` → a generated layout.

### Phase 3 — state
- `SetRenderState` → `mtlr_set_blend` / `mtlr_set_depth_stencil` / `mtlr_set_raster` /
  `mtlr_set_alpha_test` (D3D enum → Metal enum tables; `D3DCMP_*` − 1, `D3DBLEND` table, ...).
- `SetSamplerState` → `MtlSampler` per stage → `mtlr_set_texture`.
- `SetViewport`/`SetScissorRect` → `mtlr_set_viewport` / `mtlr_set_scissor`.
- `SetVertexShaderConstantF/I/B`, `SetPixelShaderConstantF/I/B` → `mtlr_set_consts` and
  the sm3msl constant buffers (`SM3_CBV_INT`, `SM3_CBV_BOOL`, `SM3_CBV_SAMPLER_STATE`).
- `SetTexture` → `mtlr_set_texture(stage, slot, tex, sampler)`.

### Phase 4 — shaders + draws
- `CreateVertexShader`/`CreatePixelShader` → `mtlr_shader_add(tokens, n)` → hash.
- `SetVertexShader`/`SetPixelShader`/`SetVertexDeclaration` → `mtlr_set_shaders`.
- `DrawPrimitive`/`DrawIndexedPrimitive` (and UP variants) → `mtlr_draw` / `mtlr_draw_indexed`
  (triangle fans converted, base vertex, instancing).
- `Clear` → `mtlr_clear`.

### Phase 5 — correctness + perf
- Compare against the DXVK output with `RT_METAL_SHADOW=1` (the framework's shadow mode
  renders both and lets us diff).
- Fix the shadow/lighting math now that we own it (the INTZ shadow map becomes a real
  depth-compare sampler via `Sm3SamplerState.use_dref`).
- Remove the old bridge logging; enable `mtlr_lookahead_*` / `mtlr_speculate` for
  pipeline pre-compilation (the perf win).

## Build switch
`SLW-DXVK` stays the working default until the Metal backend renders the level.
`make D3D9_BACKEND=metal` (or a per-game flag) builds the native path.
