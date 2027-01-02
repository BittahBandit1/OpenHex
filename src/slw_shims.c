#include <sched.h>
#include <time.h>
#include <unistd.h>
// OpenHex (Sonic Lost World) — kernel32/CRT shims missing from the win32 runtime.
// Each SHIM defines a strong I_<dll>_<name> that overrides the weak unimpl_import
// fallback the translator emits in gen/tables.c. Keep these in the game project.
#include "rt32.h"
#include <math.h>
#include "mach_compat.h"

// D3DX texture/image loaders implemented in d3d9_bridge.cpp (they need host D3D9 objects)
extern uint32_t d3dx_get_image_info(uint32_t data, uint32_t size, uint32_t info);
extern uint32_t d3dx_create_texture(uint32_t device, uint32_t data, uint32_t size, uint32_t out);
extern uint32_t d3dx_create_cube_texture(uint32_t device, uint32_t data, uint32_t size, uint32_t out);
extern uint32_t d3dx_create_sprite(uint32_t device, uint32_t out);
extern uint32_t d3dx_create_font(uint32_t device, uint32_t out);

// ---------------- time ----------------
SHIM(kernel32_GetTickCount, 0) {
    static mach_timebase_info_data_t tb; if (!tb.denom) mach_timebase_info(&tb);
    return (uint32_t)(mach_absolute_time() * tb.numer / tb.denom / 1000000ull);
}

// ---------------- heap (the runtime's heap ignores the handle) ----------------
SHIM(kernel32_HeapCreate, 3) { return rt_process_heap; }
SHIM(kernel32_HeapDestroy, 1) { return 1; }
SHIM(kernel32_HeapReAlloc, 4) { return grealloc(ARG(2), ARG(3)); }
SHIM(kernel32_HeapSize, 3) { return gmsize(ARG(2)); }
SHIM(kernel32_HeapSetInformation, 4) { return 1; }

// ---------------- pointer encoding (no-op is fine for a recomp) ----------------
SHIM(kernel32_EncodePointer, 1) { return ARG(0); }
SHIM(kernel32_DecodePointer, 1) { return ARG(0); }

// ---------------- module / library ----------------
SHIM(kernel32_GetModuleFileNameA, 3) {
    char p[512]; snprintf(p, sizeof p, "%s\\%s", rt_game.win_dir, rt_game.exe);
    uint32_t n = ARG(2); size_t len = strlen(p);
    if (!n) return (uint32_t)len + 1;
    if (len >= n) len = n - 1;
    memcpy(G2H(ARG(1)), p, len); wr8(ARG(1) + (uint32_t)len, 0);
    return (uint32_t)len;
}
SHIM(kernel32_GetModuleFileNameW, 3) {
    char p[512]; snprintf(p, sizeof p, "%s\\%s", rt_game.win_dir, rt_game.exe);
    uint32_t n = ARG(2); size_t slen = strlen(p);
    if (!n) return (uint32_t)slen;
    uint16_t *out = (uint16_t *)G2H(ARG(1));
    size_t k = 0; for (size_t i = 0; p[i] && k + 1 < n; i++) out[k++] = (uint16_t)(unsigned char)p[i];
    out[k] = 0;
    return (uint32_t)k;
}
SHIM(kernel32_LoadLibraryA, 1) { if (rt_verbose) rt_log("[k32] LoadLibraryA(%s)", STR(0)); return 0x50000000u; }
SHIM(kernel32_LoadLibraryW, 1) {
    char n[260]; w_to_utf8(WSTR(0), n, sizeof n);
    if (rt_verbose) rt_log("[k32] LoadLibraryW(%s)", n);
    return 0x50000000u;
}
SHIM(kernel32_FreeLibrary, 1) { return 1; }
SHIM(kernel32_GetProcAddress, 2) {
    uint32_t nm = ARG(1);
    if (!nm) { LAST_ERROR = 127; return 0; }
    gfn f = NULL;
    const char *dname = "";
    if (nm < 0x10000) {   // ordinal: xaudio2_9.dll (1 XAudio2Create, 2 CreateAudioReverb, 3 CreateAudioVolumeMeter)
        extern void I_xaudio2_9_ord1(CPU *c);
        extern void I_xaudio2_9_ord2(CPU *c);
        switch (nm) {
        case 1: f = (gfn)I_xaudio2_9_ord1; dname = "xaudio2_9.dll!XAudio2Create"; break;
        case 2: f = (gfn)I_xaudio2_9_ord2; dname = "xaudio2_9.dll!CreateAudioReverb"; break;
        case 3: f = (gfn)I_xaudio2_9_ord2; dname = "xaudio2_9.dll!CreateAudioVolumeMeter"; break;
        default: break;
        }
        if (f && rt_verbose) rt_log("[k32] GetProcAddress(ordinal %u -> %s)", nm, dname);
    } else {
        const char *name = STR(1);
        if (rt_verbose) rt_log("[k32] GetProcAddress(%s)", name);
        f = rt_import_by_name(NULL, name);
        dname = name;
    }
    if (f) return rt_host_fn(f, dname);
    LAST_ERROR = 127; return 0;
}

// capture the game's OutputDebugStringA (CRI ADX2 reports audio errors through it)
SHIM(kernel32_OutputDebugStringA, 1) {
    const char *s = STR(0);
    if (s) { fprintf(stderr, "[dbg] %s\n", s); fflush(stderr); }
    return 0;
}

// ---------------- error / process ----------------
SHIM(kernel32_SetLastError, 1) { LAST_ERROR = ARG(0); return 0; }
SHIM(kernel32_GetProcessAffinityMask, 3) { if (ARG(1)) wr32(ARG(1), 0xFF); if (ARG(2)) wr32(ARG(2), 0xFF); return 1; }
SHIM(kernel32_GetCurrentThread, 0) { return rt_thread() ? rt_thread()->handle : 0x100u; }
SHIM(kernel32_SetThreadAffinityMask, 2) { return 0xFF; }
SHIM(kernel32_SuspendThread, 1) { if (rt_verbose) rt_log("[k32] SuspendThread(0x%x) -> not supported", ARG(0)); return 0xFFFFFFFFu; }
SHIM(kernel32_SwitchToThread, 0) { sched_yield(); return 1; }
SHIM(kernel32_GetThreadPriority, 1) { return 0; }
SHIM(kernel32_IsDebuggerPresent, 0) { return 0; }

// ---------------- TLS (guest TEB TLS array at teb+0x1000) ----------------
SHIM(kernel32_TlsAlloc, 0) { static int next; return next < 64 ? next++ : 0xFFFFFFFFu; }
SHIM(kernel32_TlsFree, 1) { return 1; }
SHIM(kernel32_TlsSetValue, 2) {
    RtThread *t = rt_thread(); if (!t || ARG(0) >= 64) return 0;
    wr32(t->teb + 0x1800 + 4 * ARG(0), ARG(1)); return 1;   // dynamic TLS, separate from static TLS (teb+0x1000)
}
SHIM(kernel32_TlsGetValue, 1) {
    RtThread *t = rt_thread(); if (!t || ARG(0) >= 64) return 0;
    return rd32(t->teb + 0x1800 + 4 * ARG(0));
}

// ---------------- memory ----------------
SHIM(kernel32_VirtualQuery, 3) {
    uint32_t base, size, state, prot;
    if (!gvm_query(ARG(0), &base, &size, &state, &prot)) return 0;
    uint32_t mbi = ARG(1); memset(G2H(mbi), 0, 28);
    wr32(mbi, base); wr32(mbi + 4, base); wr32(mbi + 8, size); wr32(mbi + 12, state); wr32(mbi + 16, prot); wr32(mbi + 20, 0x20000);
    return 28;
}

// ---------------- strings / locale ----------------
SHIM(kernel32_WideCharToMultiByte, 8) {
    const uint16_t *s = (const uint16_t *)gp(ARG(2)); if (!s) return 0;
    int32_t sl = (int32_t)ARG(3); uint32_t dst = ARG(4); int32_t dl = (int32_t)ARG(5);
    size_t n = sl < 0 ? w_len(s) + 1 : (size_t)sl;
    char *tmp = malloc(n * 4 + 8);
    w_to_utf8(s, tmp, n * 4 + 8);
    size_t k = strlen(tmp);
    if (!dl) { free(tmp); return (uint32_t)k; }
    if ((size_t)dl < k) { free(tmp); LAST_ERROR = 122; return 0; }
    memcpy(G2H(dst), tmp, k);
    free(tmp);
    return (uint32_t)k;
}
SHIM(kernel32_lstrcmpA, 2) {
    const char *a = STR(0), *b = STR(1); int r = strcmp(a, b);
    return r < 0 ? -1 : r > 0 ? 1 : 0;
}
SHIM(kernel32_GetACP, 0) { return 1252; }
SHIM(kernel32_GetOEMCP, 0) { return 1252; }
SHIM(kernel32_GetConsoleCP, 0) { return 1252; }
SHIM(kernel32_IsValidCodePage, 1) { return 1; }
SHIM(kernel32_GetCPInfo, 2) { if (ARG(1)) wr32(ARG(1), 1252); return 1; }

// ---------------- locale (minimal ASCII) ----------------
// C1_* flags for CT_CTYPE1
SHIM(kernel32_GetStringTypeW, 4) {
    const uint16_t *s = (const uint16_t *)gp(ARG(1));
    int32_t n = (int32_t)ARG(2); uint32_t dst = ARG(3);
    if (!s) return 0;
    if (n < 0) n = (int32_t)w_len(s) + 1;
    for (int i = 0; i < n; i++) {
        uint16_t c = s[i], t = 0;
        if (c == ' ' || c == '\t' || c == '\r' || c == '\n') t = 0x0008;        // C1_SPACE
        else if (c >= 'A' && c <= 'Z') t = 0x0001;                               // C1_UPPER
        else if (c >= 'a' && c <= 'z') t = 0x0002;                               // C1_LOWER
        else if (c >= '0' && c <= '9') t = 0x0004;                               // C1_DIGIT
        else if (c >= 0x21) t = 0x0010;                                          // C1_PUNCT
        else t = 0x0020;                                                         // C1_CNTRL
        ((uint16_t *)G2H(dst))[i] = t;
    }
    return 1;
}
SHIM(kernel32_LCMapStringW, 6) {
    uint32_t flags = ARG(1); const uint16_t *s = (const uint16_t *)gp(ARG(2));
    int32_t sn = (int32_t)ARG(3); uint32_t dst = ARG(4); int32_t dn = (int32_t)ARG(5);
    if (!s) return 0;
    if (sn < 0) sn = (int32_t)w_len(s) + 1;
    if (!dn) return (uint32_t)sn;                       // query required size
    uint16_t *d = (uint16_t *)G2H(dst);
    int n = sn < dn ? sn : dn;
    for (int i = 0; i < n; i++) {
        uint16_t c = s[i];
        if (flags & 0x100) { if (c >= 'A' && c <= 'Z') c += 0x20; }       // LCMAP_LOWERCASE
        else if (flags & 0x200) { if (c >= 'a' && c <= 'z') c -= 0x20; }  // LCMAP_UPPERCASE
        d[i] = c;
    }
    return (uint32_t)n;
}
SHIM(kernel32_CompareStringW, 6) {
    const uint16_t *a = (const uint16_t *)gp(ARG(2)), *b = (const uint16_t *)gp(ARG(4));
    int32_t al = (int32_t)ARG(3), bl = (int32_t)ARG(5);
    if (!a || !b) return 0;
    if (al < 0) al = (int32_t)w_len(a); if (bl < 0) bl = (int32_t)w_len(b);
    int n = al < bl ? al : bl, r = 0;
    for (int i = 0; i < n; i++) {
        uint16_t x = a[i], y = b[i]; if (x >= 'A' && x <= 'Z') x += 0x20; if (y >= 'A' && y <= 'Z') y += 0x20;
        if (x != y) { r = x < y ? -1 : 1; break; }
    }
    if (!r) r = al < bl ? -1 : al > bl ? 1 : 0;
    return r < 0 ? 1 : r > 0 ? 3 : 2;   // CSTR_LESS_THAN / CSTR_GREATER_THAN / CSTR_EQUAL
}

// ---------------- environment / file basics ----------------
SHIM(kernel32_GetEnvironmentVariableA, 3) { if (ARG(2)) wr8(ARG(2), 0); return 0; }
SHIM(kernel32_GetEnvironmentVariableW, 3) { if (ARG(2)) wr16(ARG(2), 0); return 0; }
SHIM(kernel32_GetFileType, 1) { return 1; }   // FILE_TYPE_DISK
SHIM(kernel32_GetStdHandle, 1) { return 0x100u; }
SHIM(kernel32_SetHandleCount, 1) { return ARG(0); }
SHIM(kernel32_GetConsoleMode, 2) { if (ARG(1)) wr32(ARG(1), 0); return 1; }
SHIM(kernel32_GetEnvironmentStringsW, 0) {
    static uint32_t env;
    if (!env) {
        static const char src[] =
            "SystemRoot=C:\\Windows\0"
            "windir=C:\\Windows\0"
            "PATH=C:\\Windows\\system32;C:\\Windows\0\0";
        size_t nb = sizeof src;                 // bytes (incl. embedded and final NULs)
        env = gcalloc(1, (uint32_t)(nb * 2));   // widen to UTF-16
        uint16_t *d = (uint16_t *)G2H(env);
        for (size_t i = 0; i < nb; i++) d[i] = (uint16_t)(unsigned char)src[i];
    }
    return env;
}
SHIM(kernel32_FreeEnvironmentStringsW, 1) { return 1; }
SHIM(kernel32_GetTimeZoneInformation, 1) { return 2; }   // TIME_ZONE_ID_UNKNOWN

// ---------------- interlocked atomics ----------------
SHIM(kernel32_InterlockedIncrement, 1) { return __atomic_add_fetch((uint32_t *)G2H(ARG(0)), 1, __ATOMIC_SEQ_CST); }
SHIM(kernel32_InterlockedDecrement, 1) { return __atomic_sub_fetch((uint32_t *)G2H(ARG(0)), 1, __ATOMIC_SEQ_CST); }
SHIM(kernel32_InterlockedExchange, 2) { return __atomic_exchange_n((uint32_t *)G2H(ARG(0)), ARG(1), __ATOMIC_SEQ_CST); }
SHIM(kernel32_InterlockedExchangeAdd, 2) { return __atomic_fetch_add((uint32_t *)G2H(ARG(0)), ARG(1), __ATOMIC_SEQ_CST); }
SHIM(kernel32_InterlockedCompareExchange, 3) {
    uint32_t expected = ARG(2);
    __atomic_compare_exchange_n((uint32_t *)G2H(ARG(0)), &expected, ARG(1), 0, __ATOMIC_SEQ_CST, __ATOMIC_SEQ_CST);
    return expected;
}
// SList: header = { Next(4), Depth(2), Sequence(2) }; entries are 16-byte aligned { Next(4) }
static pthread_mutex_t slist_mu = PTHREAD_MUTEX_INITIALIZER;
SHIM(kernel32_InterlockedPushEntrySList, 2) {
    uint32_t h = ARG(0), e = ARG(1);
    pthread_mutex_lock(&slist_mu);
    uint32_t old = rd32(h);
    wr32(e, old);                       // entry->Next = old head
    wr32(h, e);                         // header->Next = entry
    wr16(h + 4, rd16(h + 4) + 1);       // Depth++
    wr16(h + 6, rd16(h + 6) + 1);       // Sequence++
    pthread_mutex_unlock(&slist_mu);
    return old;
}
SHIM(kernel32_InterlockedPopEntrySList, 1) {
    uint32_t h = ARG(0);
    pthread_mutex_lock(&slist_mu);
    uint32_t head = rd32(h);
    if (head) {
        wr32(h, rd32(head));            // header->Next = head->Next
        wr16(h + 4, rd16(h + 4) - 1);   // Depth--
        wr16(h + 6, rd16(h + 6) + 1);   // Sequence++
    }
    pthread_mutex_unlock(&slist_mu);
    return head;
}
SHIM(kernel32_InterlockedFlushSList, 1) {
    uint32_t h = ARG(0);
    pthread_mutex_lock(&slist_mu);
    uint32_t head = rd32(h);
    wr32(h, 0); wr16(h + 4, 0); wr16(h + 6, rd16(h + 6) + 1);
    pthread_mutex_unlock(&slist_mu);
    return head;
}

// ---------------- FreeType (cdecl): the game's freetype6.dll on a host FreeType ----------------
// The game links its own freetype6.dll (FreeType ~2.4, 32-bit) and reads its public structs directly, so each
// host object gets a guest mirror in the 2.4 32-bit layout, refreshed after every call that changes it. The
// host FreeType (external/freetype, built by src/ft/*.c) does the real work, so text renders.
// 2.4 32-bit offsets: FT_FaceRec glyph=0x54, size=0x58; FT_SizeRec metrics at 12; FT_GlyphSlotRec metrics=24,
// advance=64, format=72, bitmap=76, bitmap_left=100, bitmap_top=104; FT_GlyphRec 20 bytes (format 8,
// advance 12); FT_BitmapGlyphRec left=20, top=24, bitmap=28; FT_Bitmap rows,width,pitch,buffer,num_grays(16),
// pixel_mode(18) (24 bytes). Mirrors keep the host pointer past the end of the guest struct.
#include <ft2build.h>
#include FT_FREETYPE_H
#include FT_GLYPH_H
#include FT_STROKER_H
#include <pthread.h>
static pthread_mutex_t ft_mu = PTHREAD_MUTEX_INITIALIZER;
static FT_Library ft_lib; static uint32_t ft_glib;
enum { FTG_FACE = 256, FTG_SLOT = 176, FTG_SIZE = 48, FTG_GLYPH = 64, FTG_STROKER = 16 };
static void *ft_host(uint32_t g, uint32_t sz) { void *h = 0; if (g) memcpy(&h, G2H(g + sz - 8), 8); return h; }
static void ft_set_host(uint32_t g, uint32_t sz, void *h) { memcpy(G2H(g + sz - 8), &h, 8); }
static uint32_t ft_gstr(const char *str) { if (!str) return 0; uint32_t n = (uint32_t)strlen(str) + 1, g = gmalloc(n); memcpy(G2H(g), str, n); return g; }
// an FT_Bitmap into guest memory at gb (buffer copied to a new guest block, returned for freeing)
static uint32_t ft_put_bitmap(uint32_t gb, const FT_Bitmap *bm) {
    uint32_t n = bm->rows * (uint32_t)(bm->pitch < 0 ? -bm->pitch : bm->pitch), buf = 0;
    if (n && bm->buffer) { buf = gmalloc(n); memcpy(G2H(buf), bm->buffer, n); }
    wr32(gb + 0, bm->rows); wr32(gb + 4, bm->width); wr32(gb + 8, (uint32_t)bm->pitch); wr32(gb + 12, buf);
    wr16(gb + 16, bm->num_grays); wr8(gb + 18, bm->pixel_mode); wr8(gb + 19, bm->palette_mode); wr32(gb + 20, 0);
    return buf;
}
static void ft_size_mirror(uint32_t gface, FT_Face f) {
    uint32_t gs = rd32(gface + 0x58); if (!gs || !f->size) return;
    const FT_Size_Metrics *m = &f->size->metrics;
    wr16(gs + 12, m->x_ppem); wr16(gs + 14, m->y_ppem); wr32(gs + 16, (uint32_t)m->x_scale); wr32(gs + 20, (uint32_t)m->y_scale);
    wr32(gs + 24, (uint32_t)m->ascender); wr32(gs + 28, (uint32_t)m->descender); wr32(gs + 32, (uint32_t)m->height); wr32(gs + 36, (uint32_t)m->max_advance);
}
static void ft_slot_mirror(uint32_t gslot, FT_GlyphSlot s) {
    const FT_Glyph_Metrics *m = &s->metrics;
    wr32(gslot + 24, (uint32_t)m->width); wr32(gslot + 28, (uint32_t)m->height); wr32(gslot + 32, (uint32_t)m->horiBearingX); wr32(gslot + 36, (uint32_t)m->horiBearingY);
    wr32(gslot + 40, (uint32_t)m->horiAdvance); wr32(gslot + 44, (uint32_t)m->vertBearingX); wr32(gslot + 48, (uint32_t)m->vertBearingY); wr32(gslot + 52, (uint32_t)m->vertAdvance);
    wr32(gslot + 56, (uint32_t)s->linearHoriAdvance); wr32(gslot + 60, (uint32_t)s->linearVertAdvance);
    wr32(gslot + 64, (uint32_t)s->advance.x); wr32(gslot + 68, (uint32_t)s->advance.y); wr32(gslot + 72, (uint32_t)s->format);
    uint32_t old = rd32(gslot + 88); if (old) gfree(old);
    ft_put_bitmap(gslot + 76, &s->bitmap);
    wr32(gslot + 100, (uint32_t)s->bitmap_left); wr32(gslot + 104, (uint32_t)s->bitmap_top);
    wr16(gslot + 108, (uint16_t)s->outline.n_contours); wr16(gslot + 110, (uint16_t)s->outline.n_points);
    wr32(gslot + 144, (uint32_t)s->lsb_delta); wr32(gslot + 148, (uint32_t)s->rsb_delta);
}
static uint32_t ft_glyph_mirror(FT_Glyph g) {
    uint32_t gg = gcalloc(1, FTG_GLYPH);
    wr32(gg + 0, ft_glib); wr32(gg + 8, (uint32_t)g->format); wr32(gg + 12, (uint32_t)g->advance.x); wr32(gg + 16, (uint32_t)g->advance.y);
    if (g->format == FT_GLYPH_FORMAT_BITMAP) {
        FT_BitmapGlyph b = (FT_BitmapGlyph)g;
        wr32(gg + 20, (uint32_t)b->left); wr32(gg + 24, (uint32_t)b->top); ft_put_bitmap(gg + 28, &b->bitmap);
    } else if (g->format == FT_GLYPH_FORMAT_OUTLINE) {
        FT_OutlineGlyph o = (FT_OutlineGlyph)g;
        wr16(gg + 20, (uint16_t)o->outline.n_contours); wr16(gg + 22, (uint16_t)o->outline.n_points);
    }
    ft_set_host(gg, FTG_GLYPH, g);
    return gg;
}
static void ft_glyph_free(uint32_t gg) {
    if (!gg) return;
    if (rd32(gg + 8) == FT_GLYPH_FORMAT_BITMAP && rd32(gg + 40)) gfree(rd32(gg + 40));
    gfree(gg);
}
CSHIM(freetype6_FT_Init_FreeType) {
    pthread_mutex_lock(&ft_mu);
    FT_Error e = 0;
    if (!ft_lib) e = FT_Init_FreeType(&ft_lib);
    if (!e && !ft_glib) ft_glib = gcalloc(1, 16);
    if (ARG(0)) wr32(ARG(0), e ? 0 : ft_glib);
    pthread_mutex_unlock(&ft_mu);
    if (e) rt_log("[ft] FT_Init_FreeType failed: %d", e);
    return (uint32_t)e;
}
CSHIM(freetype6_FT_New_Memory_Face) {   // (library, base, size, face_index, aface)
    pthread_mutex_lock(&ft_mu);
    FT_Face f = 0;
    FT_Error e = ft_lib ? FT_New_Memory_Face(ft_lib, (const FT_Byte *)G2H(ARG(1)), (FT_Long)ARG(2), (FT_Long)(int32_t)ARG(3), &f) : FT_Err_Invalid_Library_Handle;
    uint32_t gf = 0;
    if (!e) {
        gf = gcalloc(1, FTG_FACE); uint32_t slot = gcalloc(1, FTG_SLOT), size = gcalloc(1, FTG_SIZE);
        wr32(gf + 0, (uint32_t)f->num_faces); wr32(gf + 4, (uint32_t)f->face_index); wr32(gf + 8, (uint32_t)f->face_flags); wr32(gf + 12, (uint32_t)f->style_flags);
        wr32(gf + 16, (uint32_t)f->num_glyphs); wr32(gf + 20, ft_gstr(f->family_name)); wr32(gf + 24, ft_gstr(f->style_name));
        wr32(gf + 52, (uint32_t)f->bbox.xMin); wr32(gf + 56, (uint32_t)f->bbox.yMin); wr32(gf + 60, (uint32_t)f->bbox.xMax); wr32(gf + 64, (uint32_t)f->bbox.yMax);
        wr16(gf + 68, f->units_per_EM); wr16(gf + 70, (uint16_t)f->ascender); wr16(gf + 72, (uint16_t)f->descender); wr16(gf + 74, (uint16_t)f->height);
        wr16(gf + 76, (uint16_t)f->max_advance_width); wr16(gf + 78, (uint16_t)f->max_advance_height);
        wr16(gf + 80, (uint16_t)f->underline_position); wr16(gf + 82, (uint16_t)f->underline_thickness);
        wr32(gf + 0x54, slot); wr32(gf + 0x58, size);
        wr32(slot + 0, ft_glib); wr32(slot + 4, gf); wr32(size + 0, gf);
        ft_set_host(gf, FTG_FACE, f);
        ft_size_mirror(gf, f);
        rt_log("[ft] face %s %s: %ld glyphs, %u units/EM", f->family_name ? f->family_name : "?", f->style_name ? f->style_name : "", (long)f->num_glyphs, f->units_per_EM);
    } else rt_log("[ft] FT_New_Memory_Face(%u bytes) failed: %d", ARG(2), e);
    if (ARG(4)) wr32(ARG(4), gf);
    pthread_mutex_unlock(&ft_mu);
    return (uint32_t)e;
}
CSHIM(freetype6_FT_Set_Char_Size) {   // (face, char_width, char_height, horz_resolution, vert_resolution)
    pthread_mutex_lock(&ft_mu);
    FT_Face f = (FT_Face)ft_host(ARG(0), FTG_FACE);
    FT_Error e = f ? FT_Set_Char_Size(f, (FT_F26Dot6)(int32_t)ARG(1), (FT_F26Dot6)(int32_t)ARG(2), ARG(3), ARG(4)) : FT_Err_Invalid_Face_Handle;
    if (!e) ft_size_mirror(ARG(0), f);
    pthread_mutex_unlock(&ft_mu);
    return (uint32_t)e;
}
CSHIM(freetype6_FT_Get_Char_Index) {
    pthread_mutex_lock(&ft_mu);
    FT_Face f = (FT_Face)ft_host(ARG(0), FTG_FACE);
    uint32_t r = f ? FT_Get_Char_Index(f, ARG(1)) : 0;
    pthread_mutex_unlock(&ft_mu);
    return r;
}
CSHIM(freetype6_FT_Load_Glyph) {   // (face, glyph_index, load_flags)
    pthread_mutex_lock(&ft_mu);
    FT_Face f = (FT_Face)ft_host(ARG(0), FTG_FACE);
    FT_Error e = f ? FT_Load_Glyph(f, ARG(1), (FT_Int32)ARG(2)) : FT_Err_Invalid_Face_Handle;
    if (!e) ft_slot_mirror(rd32(ARG(0) + 0x54), f->glyph);
    pthread_mutex_unlock(&ft_mu);
    return (uint32_t)e;
}
CSHIM(freetype6_FT_Get_Glyph) {   // (slot, aglyph)
    pthread_mutex_lock(&ft_mu);
    FT_Face f = (FT_Face)ft_host(rd32(ARG(0) + 4), FTG_FACE);
    FT_Glyph g = 0; FT_Error e = f ? FT_Get_Glyph(f->glyph, &g) : FT_Err_Invalid_Slot_Handle;
    if (ARG(1)) wr32(ARG(1), e ? 0 : ft_glyph_mirror(g));
    pthread_mutex_unlock(&ft_mu);
    return (uint32_t)e;
}
CSHIM(freetype6_FT_Glyph_Stroke) {   // (pglyph, stroker, destroy)
    pthread_mutex_lock(&ft_mu);
    uint32_t pg = ARG(0), gg = pg ? rd32(pg) : 0;
    FT_Glyph g = (FT_Glyph)ft_host(gg, FTG_GLYPH); FT_Stroker st = (FT_Stroker)ft_host(ARG(1), FTG_STROKER);
    FT_Error e = FT_Err_Invalid_Argument;
    if (g && st) {
        FT_Glyph ng = g; e = FT_Glyph_Stroke(&ng, st, ARG(2) != 0);
        if (!e) { if (ARG(2)) ft_glyph_free(gg); wr32(pg, ft_glyph_mirror(ng)); }
    }
    pthread_mutex_unlock(&ft_mu);
    return (uint32_t)e;
}
CSHIM(freetype6_FT_Glyph_To_Bitmap) {   // (pglyph, render_mode, origin, destroy)
    pthread_mutex_lock(&ft_mu);
    uint32_t pg = ARG(0), gg = pg ? rd32(pg) : 0;
    FT_Glyph g = (FT_Glyph)ft_host(gg, FTG_GLYPH);
    FT_Error e = FT_Err_Invalid_Argument;
    if (g) {
        FT_Vector o, *op = 0; if (ARG(2)) { o.x = (int32_t)rd32(ARG(2)); o.y = (int32_t)rd32(ARG(2) + 4); op = &o; }
        FT_Glyph ng = g; e = FT_Glyph_To_Bitmap(&ng, (FT_Render_Mode)ARG(1), op, ARG(3) != 0);
        if (!e && ng != g) { if (ARG(3)) ft_glyph_free(gg); wr32(pg, ft_glyph_mirror(ng)); }
    }
    pthread_mutex_unlock(&ft_mu);
    return (uint32_t)e;
}
CSHIM(freetype6_FT_Done_Glyph) {
    pthread_mutex_lock(&ft_mu);
    uint32_t gg = ARG(0); FT_Glyph g = (FT_Glyph)ft_host(gg, FTG_GLYPH);
    if (g) { FT_Done_Glyph(g); ft_glyph_free(gg); }
    pthread_mutex_unlock(&ft_mu);
    return 0;
}
CSHIM(freetype6_FT_Stroker_New) {   // (library, astroker)
    pthread_mutex_lock(&ft_mu);
    FT_Stroker st = 0; FT_Error e = ft_lib ? FT_Stroker_New(ft_lib, &st) : FT_Err_Invalid_Library_Handle;
    uint32_t gs = 0; if (!e) { gs = gcalloc(1, FTG_STROKER); ft_set_host(gs, FTG_STROKER, st); }
    if (ARG(1)) wr32(ARG(1), gs);
    pthread_mutex_unlock(&ft_mu);
    return (uint32_t)e;
}
CSHIM(freetype6_FT_Stroker_Set) {   // (stroker, radius, line_cap, line_join, miter_limit)
    pthread_mutex_lock(&ft_mu);
    FT_Stroker st = (FT_Stroker)ft_host(ARG(0), FTG_STROKER);
    if (st) FT_Stroker_Set(st, (FT_Fixed)(int32_t)ARG(1), (FT_Stroker_LineCap)ARG(2), (FT_Stroker_LineJoin)ARG(3), (FT_Fixed)(int32_t)ARG(4));
    pthread_mutex_unlock(&ft_mu);
    return 0;
}
CSHIM(freetype6_FT_Stroker_Done) {
    pthread_mutex_lock(&ft_mu);
    FT_Stroker st = (FT_Stroker)ft_host(ARG(0), FTG_STROKER);
    if (st) { FT_Stroker_Done(st); gfree(ARG(0)); }
    pthread_mutex_unlock(&ft_mu);
    return 0;
}
CSHIM(freetype6_FT_Done_Face) {
    pthread_mutex_lock(&ft_mu);
    uint32_t gf = ARG(0); FT_Face f = (FT_Face)ft_host(gf, FTG_FACE);
    if (f) {
        uint32_t slot = rd32(gf + 0x54);
        if (slot && rd32(slot + 88)) gfree(rd32(slot + 88));
        if (slot) gfree(slot);
        if (rd32(gf + 0x58)) gfree(rd32(gf + 0x58));
        if (rd32(gf + 20)) gfree(rd32(gf + 20));
        if (rd32(gf + 24)) gfree(rd32(gf + 24));
        FT_Done_Face(f); gfree(gf);
    }
    pthread_mutex_unlock(&ft_mu);
    return 0;
}
CSHIM(freetype6_FT_Done_FreeType) { return 0; }   // the host library stays up for the game's lifetime

// ---------------- D3DX (d3dx9_43.dll, stdcall) ----------------
static uint16_t f32_to_f16(float f) {
    uint32_t x; memcpy(&x, &f, 4);
    uint32_t sign = (x >> 16) & 0x8000u, exp = (x >> 23) & 0xFFu, mant = x & 0x7FFFFFu;
    if (exp == 0xFF) return (uint16_t)(sign | 0x7C00u | (mant ? 0x200u : 0));
    int32_t e = (int32_t)exp - 127 + 15;
    if (e >= 31) return (uint16_t)(sign | 0x7C00u);
    if (e <= 0) { if (e < -10) return (uint16_t)sign; mant |= 0x800000u; return (uint16_t)(sign | (mant >> (14 - e))); }
    return (uint16_t)(sign | ((uint32_t)e << 10) | (mant >> 13));
}
static float f16_to_f32(uint16_t h) {
    uint32_t sign = (uint32_t)(h & 0x8000) << 16, exp = (h >> 10) & 0x1F, mant = h & 0x3FF, x;
    if (exp == 0) {
        if (mant == 0) x = sign;
        else { uint32_t e = 127 - 15 + 1; while (!(mant & 0x400)) { mant <<= 1; e--; } mant &= 0x3FF; x = sign | (e << 23) | (mant << 13); }
    } else if (exp == 31) x = sign | 0x7F800000u | (mant << 13);
    else x = sign | ((exp - 15 + 127) << 23) | (mant << 13);
    float f; memcpy(&f, &x, 4); return f;
}
// [fix] was a no-op returning S_OK, which left the game's 32x32 light-scattering table all zero -> black world.
extern uint32_t d3dx_fill_texture(CPU *c, uint32_t tex, uint32_t fn, uint32_t data);
SHIM(d3dx9_43_D3DXFillTexture, 3) { return d3dx_fill_texture(c, ARG(0), ARG(1), ARG(2)); }
SHIM(d3dx9_43_D3DXFloat32To16Array, 3) {
    uint32_t o = ARG(0), in = ARG(1), n = ARG(2);
    for (uint32_t i = 0; i < n; i++) { float f; memcpy(&f, (const char *)G2H(in) + 4 * i, 4); wr16(o + 2 * i, f32_to_f16(f)); }
    return o;
}
SHIM(d3dx9_43_D3DXFloat16To32Array, 3) {
    uint32_t o = ARG(0), in = ARG(1), n = ARG(2);
    for (uint32_t i = 0; i < n; i++) { float f = f16_to_f32(rd16(in + 2 * i)); memcpy((char *)G2H(o) + 4 * i, &f, 4); }
    return o;
}
SHIM(d3dx9_43_D3DXMatrixTransformation2D, 7) {
    uint32_t o = ARG(0);
    if (o) { float m[16] = {0}; m[0] = m[5] = m[10] = m[15] = 1.0f; memcpy(G2H(o), m, sizeof m); }
    return o;
}
SHIM(d3dx9_43_D3DXCreateFontIndirectA, 3) { return d3dx_create_font(ARG(0), ARG(2)); }
SHIM(d3dx9_43_D3DXCreateSprite, 2) { return d3dx_create_sprite(ARG(0), ARG(1)); }
SHIM(d3dx9_43_D3DXGetImageInfoFromFileInMemory, 3) { return d3dx_get_image_info(ARG(0), ARG(1), ARG(2)); }
SHIM(d3dx9_43_D3DXCreateTextureFromFileInMemory, 4) { return d3dx_create_texture(ARG(0), ARG(1), ARG(2), ARG(3)); }
SHIM(d3dx9_43_D3DXCreateCubeTextureFromFileInMemory, 4) { return d3dx_create_cube_texture(ARG(0), ARG(1), ARG(2), ARG(3)); }
SHIM(d3dx9_43_D3DXCreateVolumeTextureFromFileInMemory, 4) { if (ARG(3)) wr32(ARG(3), 0); return 0x80004005u; }
// [fix] 15 stdcall args (dev,src,size,W,H,mips,usage,fmt,pool,filter,mipfilter,colorkey,srcinfo,palette,ppTex).
// Was declared 14: stdcall popped 4 bytes short -> guest esp drift after every call.
SHIM(d3dx9_43_D3DXCreateTextureFromFileInMemoryEx, 15) { return d3dx_create_texture(ARG(0), ARG(1), ARG(2), ARG(14)); }
// [fix] 14 args (dev,src,size,edge,mips,usage,fmt,pool,filter,mipfilter,colorkey,srcinfo,palette,ppCube).
// Was 13 with the result written to pPalette (ARG 12): the game never received its cube maps.
SHIM(d3dx9_43_D3DXCreateCubeTextureFromFileInMemoryEx, 14) { return d3dx_create_cube_texture(ARG(0), ARG(1), ARG(2), ARG(13)); }
// [fix] 16 args (dev,src,size,W,H,D,mips,usage,fmt,pool,filter,mipfilter,colorkey,srcinfo,palette,ppVol).
// Was 15 and zeroed guest memory at address == Width (ARG 3). Still unimplemented (no volume loader yet).
SHIM(d3dx9_43_D3DXCreateVolumeTextureFromFileInMemoryEx, 16) { if (ARG(15)) wr32(ARG(15), 0); return 0x80004005u; }

// ---------------- exceptions ----------------
// SEH is not implemented in the win32 target. The MSVC thread-name exception (0x406D1388)
// is continuable and harmless (a debugger aid); swallow it so the stdcall args get popped
// and the guest keeps running.
SHIM(kernel32_RaiseException, 4) {
    if (rt_verbose) rt_log("[k32] RaiseException(code=0x%x flags=0x%x n=%u)", ARG(0), ARG(1), ARG(2));
    return 0;
}


// ---------------- error reporting ----------------
// The statically-linked MSVC CRT reports fatal runtime errors through user32 MessageBoxW,
// resolved via LoadLibrary+GetProcAddress. Log the message instead of showing a dialog.
#include "tables32.h"
static const char *slw_fn(uint32_t a) {
    static char b[40];
    int lo = 0, hi = ngfuncs - 1, best = -1;
    while (lo <= hi) { int m = (lo + hi) / 2; if (gfuncs[m].addr <= a) { best = m; lo = m + 1; } else hi = m - 1; }
    if (best < 0) snprintf(b, sizeof b, "0x%x", a);
    else if (gfuncs[best].addr == a) snprintf(b, sizeof b, "F_%x", a);
    else snprintf(b, sizeof b, "F_%x+0x%x", gfuncs[best].addr, a - gfuncs[best].addr);
    return b;
}
SHIM(user32_MessageBoxW, 4) {
    char text[2048], cap[512];
    w_to_utf8((const uint16_t *)gp(ARG(1)), text, sizeof text);
    w_to_utf8((const uint16_t *)gp(ARG(2)), cap, sizeof cap);
    rt_log("[msgbox] %s :: %s", cap, text);
    // guest backtrace: scan the stack for code pointers (the CRT's frame layout)
    rt_log("[msgbox] guest stack:");
    for (int k = 0; k < 40; k++) {
        uint32_t a = c->esp + 4 * k;
        if (a < c->stack_lo || a + 4 > c->stack_hi) break;
        uint32_t v = rds32(a);
        if (v >= gimage_base && v < gimage_base + gimage_size) rt_log("    [%d] 0x%x -> %s", k, v, slw_fn(v));
    }
    return 1;   // IDOK
}
void rt_register_export(const char *dll, const char *name, gfn fn);
void I_user32_MessageBoxW(CPU *c);
// FLS (Fiber Local Storage): the CRT uses it on Vista+ instead of the (buggy-in-recomp) TLS fallback.
// Backed by the same per-thread TLS array, indices 64..127.
static int fls_next = 64;
SHIM(kernel32_FlsAlloc, 1) { return fls_next < 128 ? fls_next++ : 0xFFFFFFFFu; }
SHIM(kernel32_FlsGetValue, 1) { RtThread *t = rt_thread(); if (!t || ARG(0) >= 128) return 0; return rd32(t->teb + 0x1C00 + 4 * ARG(0)); }
SHIM(kernel32_FlsSetValue, 2) { RtThread *t = rt_thread(); if (!t || ARG(0) >= 128) return 0; wr32(t->teb + 0x1C00 + 4 * ARG(0), ARG(1)); return 1; }
SHIM(kernel32_FlsFree, 1) { return 1; }

// ---------------- crash-handler stubs (dbghelp.dll Sym* + kernel32 Rtl*) ----------------
// The game loads these via LoadLibrary+GetProcAddress to build a stack-walk/minidump handler.
// Stub them so GetProcAddress returns non-NULL and calling them is a no-op.
// GetLogicalProcessorInformation(SYSTEM_LOGICAL_PROCESSOR_INFORMATION *buf, DWORD *len): 8 cores, one logical
// processor each (24-byte entries on 32-bit: ProcessorMask, Relationship = RelationProcessorCore (0), 16-byte union).
// [fix] was "return 0" with *len untouched: Havok's hkGetHardwareInfo then counted 0 cores, created no job threads,
// and its job queue grew without bound (the leak) until it crashed freeing a bogus pointer.
SHIM(kernel32_GetLogicalProcessorInformation, 2) {
    uint32_t buf = ARG(0), lenp = ARG(1), n = 8, need = n * 24;
    if (!lenp) { LAST_ERROR = 87; return 0; }                       // ERROR_INVALID_PARAMETER
    if (!buf || rd32(lenp) < need) { wr32(lenp, need); LAST_ERROR = 122; return 0; }   // ERROR_INSUFFICIENT_BUFFER
    for (uint32_t i = 0; i < n; i++) {
        uint32_t e = buf + i * 24;
        memset(G2H(e), 0, 24);
        wr32(e, 1u << i);   // ProcessorMask
        wr32(e + 4, 0);     // RelationProcessorCore
    }
    wr32(lenp, need);
    return 1;
}
SHIM(kernel32_RtlCaptureContext, 1) { return 0; }
SHIM(kernel32_RtlCaptureStackBackTrace, 4) { return 0; }
SHIM(dbghelp_SymInitialize, 3) { return 1; }
SHIM(dbghelp_SymCleanup, 1) { return 1; }
SHIM(dbghelp_SymGetOptions, 0) { return 0; }
SHIM(dbghelp_SymSetOptions, 1) { return 0; }
SHIM(dbghelp_SymFromAddr, 5) { return 0; }
SHIM(dbghelp_StackWalk64, 9) { return 0; }
SHIM(dbghelp_SymFunctionTableAccess64, 3) { return 0; }
SHIM(dbghelp_SymGetModuleBase64, 3) { return 0; }
SHIM(dbghelp_SymGetLineFromAddr64, 5) { return 0; }
SHIM(dbghelp_SymRefreshModuleList, 1) { return 1; }

__attribute__((constructor)) static void slw_register_exports(void) {
    rt_register_export("user32.dll", "MessageBoxW", I_user32_MessageBoxW);
    rt_register_export("kernel32.dll", "FlsAlloc", I_kernel32_FlsAlloc);
    rt_register_export("kernel32.dll", "FlsGetValue", I_kernel32_FlsGetValue);
    rt_register_export("kernel32.dll", "FlsSetValue", I_kernel32_FlsSetValue);
    rt_register_export("kernel32.dll", "FlsFree", I_kernel32_FlsFree);
    rt_register_export("kernel32.dll", "GetLogicalProcessorInformation", I_kernel32_GetLogicalProcessorInformation);
    rt_register_export("kernel32.dll", "RtlCaptureContext", I_kernel32_RtlCaptureContext);
    rt_register_export("kernel32.dll", "RtlCaptureStackBackTrace", I_kernel32_RtlCaptureStackBackTrace);
    rt_register_export("dbghelp.dll", "SymInitialize", I_dbghelp_SymInitialize);
    rt_register_export("dbghelp.dll", "SymCleanup", I_dbghelp_SymCleanup);
    rt_register_export("dbghelp.dll", "SymGetOptions", I_dbghelp_SymGetOptions);
    rt_register_export("dbghelp.dll", "SymSetOptions", I_dbghelp_SymSetOptions);
    rt_register_export("dbghelp.dll", "SymFromAddr", I_dbghelp_SymFromAddr);
    rt_register_export("dbghelp.dll", "StackWalk64", I_dbghelp_StackWalk64);
    rt_register_export("dbghelp.dll", "SymFunctionTableAccess64", I_dbghelp_SymFunctionTableAccess64);
    rt_register_export("dbghelp.dll", "SymGetModuleBase64", I_dbghelp_SymGetModuleBase64);
    rt_register_export("dbghelp.dll", "SymGetLineFromAddr64", I_dbghelp_SymGetLineFromAddr64);
    rt_register_export("dbghelp.dll", "SymRefreshModuleList", I_dbghelp_SymRefreshModuleList);
}



/* RT_TARGET_FPS=<n>: frame-rate target instead of the game's 60 (reapply_fixes.py hooks the frame limiter, F_4ace10).
   Systems tuned for 60 may misbehave above it. */
float slw_target_fps(void) {
    static float t = -1;
    if (t < 0) { const char *v = getenv("RT_TARGET_FPS"); t = v ? (float)atof(v) : 0; if (t > 0) rt_log("[slw] frame-rate target %.0f fps (RT_TARGET_FPS)", t); }
    return t;
}

/* Variable aspect ratio: the engine's cameras use a 16:9 constant (1.7777778f at 0xd56d30, read at run time in 18
   places); the D3D9 bridge reports the back-buffer size here and the constant follows it, so wider or narrower
   screens get a correct (Hor+) projection instead of a stretched 16:9 one. RT_ASPECT_STRETCH=1 keeps 16:9. */
static float slw_aspect = 16.0f / 9.0f;
void rt_game_backbuffer_size(int w, int h) {
    { extern void slw_options_screen(int w, int h); slw_options_screen(getenv("RT_ASPECT_STRETCH") ? 16 : w, getenv("RT_ASPECT_STRETCH") ? 9 : h); }
    if (getenv("RT_ASPECT_STRETCH")) return;
    float a = (float)w / (float)h;
    slw_aspect = a;
    wrf(0xd56d30u, a);
    wrf(0xd56d2cu, 1.0f / a);   /* its pair, 9/16 (0.5625f) */
    rt_log("[slw] aspect %dx%d = %.4f (16:9 constant replaced)", w, h, a);
}

/* The SurfRide HUD (vertex shader vs_1f78d371) draws quads in a centered 1280x720 pixel space (x -640..640,
   y -360..360) that its shader maps to the whole screen: at other aspect ratios that stretches it. Each of its
   draws (indexed UP, 4 vertices per quad, x and y first, texture coordinates at floats 5-6) is fitted into a
   centered 16:9 area: wider screens squeeze x, narrower ones squeeze y. Quads covering the whole 1280x720 area
   (fades, title and menu backdrops) still cover the screen: enlarged evenly, so they lose a little at two edges and are
   never stretched. */
static void slw_hud_fit(uint8_t *verts, unsigned n, unsigned stride) {
    float a = slw_aspect, w169 = 16.0f / 9.0f;
    float sx = a > w169 ? w169 / a : 1.0f, sy = a < w169 ? a / w169 : 1.0f;
    extern unsigned rt_draw_tex0_w __attribute__((weak)), rt_draw_tex0_h __attribute__((weak));   /* the draw's texture 0 (d3d9_mtl) */
    int tex64 = &rt_draw_tex0_w && &rt_draw_tex0_h && rt_draw_tex0_w == 64 && rt_draw_tex0_h == 64;
    int title = &rt_draw_tex0_w && &rt_draw_tex0_h && rt_draw_tex0_w == 1600 && rt_draw_tex0_h == 2576;
    for (unsigned q = 0; q + 4 <= n; q += 4) {
        float *v[4]; for (int i = 0; i < 4; i++) v[i] = (float *)(verts + (size_t)(q + i) * stride);
        float x0 = 1e9f, x1 = -1e9f, y0 = 1e9f, y1 = -1e9f, u0 = 1e9f, u1 = -1e9f, t0 = 1e9f, t1 = -1e9f;
        for (int i = 0; i < 4; i++) {
            x0 = fminf(x0, v[i][0]); x1 = fmaxf(x1, v[i][0]); y0 = fminf(y0, v[i][1]); y1 = fmaxf(y1, v[i][1]);
            if (stride >= 28) { u0 = fminf(u0, v[i][5]); u1 = fmaxf(u1, v[i][5]); t0 = fminf(t0, v[i][6]); t1 = fmaxf(t1, v[i][6]); }
        }
        /* (the title screen's picture is such a backdrop in several quads: sky and clouds that scroll by, the planet) */
        if (title || (x0 <= -639.0f && x1 >= 639.0f && y0 <= -359.0f && y1 >= 359.0f)) {
            for (int i = 0; i < 4; i++) { v[i][0] *= sx / (sx * sy); v[i][1] *= sy / (sx * sy); }
            continue;
        }
        /* The homing reticle and lock-on cursor (64x64 texture) sit on world positions the game projects into the
           1280x720 HUD space as if it covered the whole screen, so they are already in the right place: keep each
           quad's center and only fit its shape, so it stays round */
        if (tex64 && x1 - x0 <= 400.0f && fabsf((x1 - x0) - (y1 - y0)) <= 0.1f * (x1 - x0)) {   /* square: the missions' label plates share the size, in strips */
            float cx = (x0 + x1) / 2, cy = (y0 + y1) / 2;
            for (int i = 0; i < 4; i++) { v[i][0] = cx + (v[i][0] - cx) * sx; v[i][1] = cy + (v[i][1] - cy) * sy; }
            continue;
        }
        for (int i = 0; i < 4; i++) { v[i][0] *= sx; v[i][1] *= sy; }
    }
}

/* Pre-rendered movies (CRI .usm: MovieYuv ps_2e1eaa5b, MovieYuvAlpha ps_e4502558) are drawn as a full-screen
   clip-space quad (x, y first in each vertex): keep them 16:9, pillarboxed on wider screens and letterboxed on
   narrower ones. */
int rt_game_draw_up(uint32_t vs, uint32_t ps, void *verts, unsigned n, unsigned stride) {
    /* Movie subtitles (vs_f830518e) are laid out in pixels of a 720-pixel-high screen of the current aspect ratio
       (1152x720 at 16:10, 1280x720 at 16:9) but drawn with the back buffer's size: scale them up to it */
    if (vs == 0xf830518eu && stride >= 12) {
        extern const float *rt_draw_vconst __attribute__((weak));
        float W = 0, H = 0; if (&rt_draw_vconst && rt_draw_vconst) { W = rt_draw_vconst[246 * 4]; H = rt_draw_vconst[246 * 4 + 1]; }
        if (W > 0 && H > 0) {
            float sc = H / 720.0f;
            for (unsigned i = 0; i < n; i++) { float *p = (float *)((uint8_t *)verts + (size_t)i * stride); p[0] = (p[0] + 0.5f) * sc - 0.5f; p[1] = (p[1] + 0.5f) * sc - 0.5f; }
            return 1;
        }
        return 0;
    }
    float a = slw_aspect, w169 = 16.0f / 9.0f;
    if (fabsf(a - w169) < 0.01f) return 0;
    if (vs == 0x1f78d371u && stride >= 8) {   /* SurfRide HUD */
        slw_hud_fit((uint8_t *)verts, n, stride); return 1;
    }
    float sx = a > w169 ? w169 / a : 1.0f, sy = a < w169 ? a / w169 : 1.0f;
    if (vs == 0x2dd1a161u && stride >= 8) {
        /* Text in the SurfRide HUD (missions, hints, the title's version): the same centered 1280x720 space, but in
           local coordinates that c250-c253 (scale and position) place: fit where they end up */
        extern const float *rt_draw_vconst __attribute__((weak));
        const float *c = &rt_draw_vconst ? rt_draw_vconst : NULL; if (!c) return 0;
        float dx = c[250 * 4], dy = c[251 * 4 + 1], tx = c[253 * 4], ty = c[253 * 4 + 1];
        if (dx == 0.0f || dy == 0.0f || c[250 * 4 + 1] != 0.0f || c[251 * 4] != 0.0f) return 0;
        for (unsigned i = 0; i < n; i++) { float *p = (float *)((uint8_t *)verts + (size_t)i * stride); p[0] = p[0] * sx + tx * (sx - 1.0f) / dx; p[1] = p[1] * sy + ty * (sy - 1.0f) / dy; }
        return 1;
    }
    if (ps != 0x2e1eaa5bu && ps != 0xe4502558u) return 0;
    for (unsigned i = 0; i < n; i++) { float *p = (float *)((uint8_t *)verts + (size_t)i * stride); p[0] *= sx; p[1] *= sy; }
    return 1;
}

/* Live resolution changes: F_401660 is the engine's "apply screen settings" (computes the aspect, resets the D3D9
   device). Its arguments are remembered when the game calls it, and the D3D9 layer asks for it to run again (from
   Present, between frames) when the Display menu picks a new resolution. */
static uint32_t scr_a0, scr_a1, scr_ecx; static int scr_seen, scr_busy;
void slw_screen_apply_seen(CPU *c) {
    if (scr_busy) return;
    scr_a0 = rd32(C.esp + 4); scr_a1 = rd32(C.esp + 8); scr_ecx = C.ecx; scr_seen = 1;
    rt_log("[slw] screen settings applied (args %08x %08x, ecx %08x)", scr_a0, scr_a1, scr_ecx);
}
int rt_game_apply_resolution(void) {
    if (!scr_seen) return 0;
    CPU *c = rt_cpu();
    uint32_t args[2] = {scr_a0, scr_a1}, ecx0 = c->ecx;
    scr_busy = 1; c->ecx = scr_ecx;
    rt_log("[slw] re-applying screen settings for the new resolution");
    guest_call(c, 0x401660u, 2, args);
    c->ecx = ecx0; scr_busy = 0;
    return 1;
}

/* Steam: the game uses the flat SteamUserStats() accessor from an SDK whose ISteamUserStats starts with
   RequestCurrentStats() (version 011); the newest layout shifted every slot by one, so StoreStats() (no arguments)
   ran as GetAchievementIcon (one), unbalancing the stack after an achievement and crashing the stage ("001" read as
   a pointer). */
const char *rt_game_steam_version(const char *accessor) {
    if (!strcmp(accessor, "SteamUserStats")) return "STEAMUSERSTATS_INTERFACE_VERSION011";
    return NULL;
}
