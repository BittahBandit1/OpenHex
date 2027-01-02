/* OpenHex's settings in the game's own Options menu: the Video page.
   The page (CHudOptions, page 2 of 4: ..\..\src\HUD\HudOptions.cpp) has a resolution selector that lists Windows display modes and
   four switches. Here it gets more of both, drawn with the page's own pictures: when the game draws its one selector (box, text,
   arrows) and its switches, those draws are replaced by one for every row below, so everything stays the game's own artwork and
   font, read from the player's copy at run time. The panel, the title, Back, Apply, Cancel, the sounds and the questions ("keep these
   settings?") are the game's, and Apply / Cancel cover these settings like the game's own.
   Hooks (reapply_fixes.py): F_409f80 the open page's update, F_404bd0 "anything changed?", F_4078a0 opens a page, F_5255c0 sets a text.
   The draws come from rt_game_draw_quads (d3d9_mtl.cpp).

   CHudOptions: +0xd0 mouse areas, +0xd8 page, +0xdc cursor (0 Back, 9 Apply, 10 Cancel), +0xe4 redraw, +0xe8 open question,
   +0xec settings being edited { width, height, fullscreen, DoF, grass, shadows (bytes), mode index }, +0x12c input events.
   The settings in use are at 0xf6072c, same layout. */
#include "rt32.h"
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#ifdef __APPLE__
#include <TargetConditionals.h>
#endif
#ifdef __ANDROID__
#include <SDL3/SDL_system.h>
#include <unistd.h>
#endif

/* the framework's side of the settings */
void rt_cfg_set(const char *key, const char *val); char *rt_cfg_get(const char *key, char *out, size_t n);
void rt_resolution_set(int w, int h); int rt_resolution_override(int *w, int *h); int rt_resolution_parse(const char *v, int *w, int *h);
void rt_cocoa_screen_area(int *w, int *h, int whole, int points);
float rt_render_scale(void); void rt_render_scale_set(float s);
void mtlr_set_fxaa(int on); void mtlr_set_mfx(int kind); int mtlr_upscaler_supported(int kind); void mtlr_set_msaa(int n); int mtlr_msaa_supported(int n);
void mtlr_set_pace(double hz);
int rt_cocoa_set_fullscreen(uint32_t hwnd, int on); int rt_cocoa_is_fullscreen(uint32_t hwnd);
extern uint64_t rt_last_surface_hwnd; extern int rt_mouse_x, rt_mouse_y; extern uint8_t rt_keys[256];

#if defined(__APPLE__) && !TARGET_OS_IPHONE
#define HAS_FULLSCREEN 1
#define HAS_COUNTER 1
void rt_fps_counter(int on);                      /* cocoa32.m */
#elif defined(__APPLE__)
#define HAS_FULLSCREEN 0
#define HAS_COUNTER 1
void rt_fps_counter(int on);                      /* uikit32.m */
#elif defined(__ANDROID__)
#define HAS_FULLSCREEN 0
#define HAS_COUNTER 1
#else
#define HAS_FULLSCREEN 0
#define HAS_COUNTER 0
#endif
#ifdef __APPLE__
#define HAS_FILTERS 1
#else
#define HAS_FILTERS 0                             /* FXAA, MSAA and the frame cap: not in the Vulkan renderer yet */
#endif
/* temporal anti-aliasing that also upscales when the render scale is below 100% (mtl_render.h, UPSCALE_*) */
static const struct { const char *name, *val; } upscalers[] = {{"MetalFX", "metalfx"}, {"GSR 2", "gsr2"}, {"FSR 3", "fsr3"}};
static int upscaler(const char *val) { for (int i = 0; i < 3; i++) if (!strcmp(upscalers[i].val, val)) return i + 1; return 0; }

/* ---------------- the rows ---------------- */
enum { R_ASPECT, R_RES, R_SCALE, R_AA, R_CAP, R_DRIVER, R_SELECTS, R_FULL = R_SELECTS, R_DOF, R_GRASS, R_SHADOWS, R_FPS, R_COUNT };
#define MAXV 12
typedef struct { char name[24], val[24]; } Choice;
static struct { Choice v[MAXV]; int n; } list[R_SELECTS];
typedef struct { int v[R_COUNT]; } Values;         /* a choice's index, or a switch's state */
static Values now, want;                           /* in use / on the page */
static int row_of[R_COUNT], shown;                 /* line on the page, -1: not on this device */
static int cur;                                    /* the cursor: a row, or one of these */
enum { C_BACK = 100, C_APPLY, C_CANCEL };
static uint32_t self;                              /* the CHudOptions whose Video page is open */
static int alive;                                  /* frames until its draws stop being replaced */
static int inside;                                 /* the game's own function is running for us */

/* resolutions by the shape of the picture; the first shape is the screen's own, as lines ("1080p") or all of it ("native") */
static const struct { const char *name; int r[6][2]; } shapes[] = {
    {"Screen", {{0}}},
    {"16:9",   {{1280, 720}, {1600, 900}, {1920, 1080}, {2560, 1440}, {3840, 2160}}},
    {"16:10",  {{1280, 800}, {1440, 900}, {1680, 1050}, {1920, 1200}, {2560, 1600}}},
    {"3:2",    {{1440, 960}, {1920, 1280}, {2160, 1440}, {3000, 2000}}},
    {"4:3",    {{1024, 768}, {1440, 1080}, {1600, 1200}, {2048, 1536}}},
    {"18:9",   {{1440, 720}, {2160, 1080}, {2880, 1440}}},
    {"19.5:9", {{1560, 720}, {2340, 1080}, {3120, 1440}}},
    {"21:9",   {{2560, 1080}, {3440, 1440}, {5120, 2160}}},
    {"32:9",   {{3840, 1080}, {5120, 1440}}},
};
enum { SHAPES = sizeof shapes / sizeof *shapes };
static void choice(int r, const char *name, const char *val) {
    if (list[r].n >= MAXV) return;
    Choice *c = &list[r].v[list[r].n++]; snprintf(c->name, sizeof c->name, "%s", name); snprintf(c->val, sizeof c->val, "%s", val);
}
static int find(int r, const char *val) { for (int i = 0; i < list[r].n; i++) if (!strcmp(list[r].v[i].val, val)) return i; return -1; }
/* the resolutions of shape a; picks the one nearest to `lines`, or the exact value `val` (kept as a choice of its own if it is none of them) */
static int resolutions(int a, int lines, const char *val) {
    char n[24], v[24]; int sw = 0, sh = 0, w, h, best = 0, d = 1 << 30; list[R_RES].n = 0;
    rt_cocoa_screen_area(&sw, &sh, 0, 0); if (sw < sh) { int t = sw; sw = sh; sh = t; }
    if (a == 0) {
        static const int ls[] = {540, 720, 900, 1080, 1440, 2160};
        /* a Mac's desktop sizes as well, and on a MacBook the sizes that include the strip beside the camera */
        int own[3][2] = {{0}}, k = 0; rt_cocoa_screen_area(&own[0][0], &own[0][1], 0, 1); rt_cocoa_screen_area(&own[1][0], &own[1][1], 1, 1); rt_cocoa_screen_area(&own[2][0], &own[2][1], 1, 0);
        if (own[0][0] >= sw) own[0][1] = 0;
        if (own[1][0] >= sw || own[1][1] == own[0][1]) own[1][1] = 0;
        for (int i = 0; i < 6; i++) if (ls[i] < sh) {
            for (; k < 2 && own[k][1] <= ls[i]; k++) if (own[k][1]) { snprintf(n, sizeof n, "%d x %d", own[k][0], own[k][1]); snprintf(v, sizeof v, "%dx%d", own[k][0], own[k][1]); choice(R_RES, n, v); }
            snprintf(v, sizeof v, "%dp", ls[i]); if (!rt_resolution_parse(v, &w, &h)) continue;
            snprintf(n, sizeof n, "%d x %d", w, h); choice(R_RES, n, v);
        }
        snprintf(n, sizeof n, "%d x %d", sw, sh); choice(R_RES, n, "native");
        if (own[2][0] == sw && own[2][1] > sh) { snprintf(n, sizeof n, "%d x %d", own[2][0], own[2][1]); snprintf(v, sizeof v, "%dx%d", own[2][0], own[2][1]); choice(R_RES, n, v); }
    } else for (int i = 0; i < 6 && shapes[a].r[i][0]; i++) {
        snprintf(n, sizeof n, "%d x %d", shapes[a].r[i][0], shapes[a].r[i][1]); snprintf(v, sizeof v, "%dx%d", shapes[a].r[i][0], shapes[a].r[i][1]); choice(R_RES, n, v);
    }
    if (val) {
        int i = find(R_RES, val); if (i >= 0) return i;
        if (rt_resolution_parse(val, &w, &h)) { snprintf(n, sizeof n, "%d x %d", w, h); choice(R_RES, n, val); return list[R_RES].n - 1; }
    }
    for (int i = 0; i < list[R_RES].n; i++) if (rt_resolution_parse(list[R_RES].v[i].val, &w, &h) && abs(h - lines) < d) { d = abs(h - lines); best = i; }
    return best;
}
static int res_lines(void) { int w = 0, h = 720; rt_resolution_parse(list[R_RES].v[want.v[R_RES]].val, &w, &h); return h; }

#ifdef __ANDROID__
/* the app reads these two when it starts the game (Files.java) */
static void app_file(const char *what, char *p, size_t n) { const char *in = SDL_GetAndroidInternalStoragePath(); snprintf(p, n, "%s/%s.cfg", in ? in : "", what); }
static int app_get(const char *what) { char p[600]; app_file(what, p, sizeof p); FILE *f = fopen(p, "r"); int c = f ? fgetc(f) : 0; if (f) fclose(f); return c == '1'; }
static void app_set(const char *what, int on) { char p[600]; app_file(what, p, sizeof p); FILE *f = fopen(p, "w"); if (f) { fputc(on ? '1' : '0', f); fclose(f); } }
#endif

static void load(void) {   /* the settings in use, and which rows this device has */
    char s[64]; memset(list, 0, sizeof list); shown = 0;
    for (int a = 0; a < SHAPES; a++) choice(R_ASPECT, shapes[a].name, shapes[a].name);
    rt_cfg_get("resolution", s, sizeof s); if (!s[0]) snprintf(s, sizeof s, "1280x720");
    int a = 0; resolutions(0, 720, NULL);
    if (strchr(s, 'x') && find(R_RES, s) < 0) {
        int w = 16, h = 9; sscanf(s, "%dx%d", &w, &h); float d = 9;
        for (int i = 1; i < SHAPES; i++) for (int k = 0; k < 6 && shapes[i].r[k][0]; k++) {
            float e = fabsf((float)shapes[i].r[k][0] / (float)shapes[i].r[k][1] - (float)w / (float)h) + (shapes[i].r[k][0] == w && shapes[i].r[k][1] == h ? 0 : 0.001f);
            if (e < d) { d = e; a = i; }
        }
    }
    now.v[R_ASPECT] = a; now.v[R_RES] = resolutions(a, 720, s);
    static const char *sc[][2] = {{"50%", "0.5"}, {"65%", "0.65"}, {"75%", "0.75"}, {"80%", "0.8"}, {"100%", "1"}, {"150%", "1.5"}, {"200%", "2"}};
    float rs = rt_render_scale(); int k = -1;
    for (int i = 0; i < 7; i++) { choice(R_SCALE, sc[i][0], sc[i][1]); if (fabs(atof(sc[i][1]) - rs) < 0.004) k = i; }
    if (k < 0) { char n[24], v[24]; snprintf(n, sizeof n, "%.0f%%", rs * 100); snprintf(v, sizeof v, "%.3g", rs); choice(R_SCALE, n, v); k = list[R_SCALE].n - 1; }
    now.v[R_SCALE] = k;
    choice(R_AA, "Off", "off");
    if (HAS_FILTERS) {
        choice(R_AA, "FXAA", "fxaa");
        for (int n = 2; n <= 8; n *= 2) if (mtlr_msaa_supported(n)) { char x[24], v[24]; snprintf(x, sizeof x, "MSAA %dx", n); snprintf(v, sizeof v, "msaa%d", n); choice(R_AA, x, v); }
    }
    for (int i = 0; i < 3; i++) if (mtlr_upscaler_supported(i + 1)) choice(R_AA, upscalers[i].name, upscalers[i].val);
    {
        rt_cfg_get("aa", s, sizeof s); if (!s[0]) { rt_cfg_get("fxaa", s, sizeof s); snprintf(s, sizeof s, "%s", s[0] == '1' ? "fxaa" : "off"); }
        k = find(R_AA, s); now.v[R_AA] = k < 0 ? 0 : k;
    }
    if (HAS_FILTERS) {
        choice(R_CAP, "30 FPS", "30"); choice(R_CAP, "60 FPS", "60"); choice(R_CAP, "120 FPS", "120"); choice(R_CAP, "Off", "0");
        rt_cfg_get("fps", s, sizeof s); k = find(R_CAP, s[0] ? s : "60"); now.v[R_CAP] = k < 0 ? 1 : k;
    }
#ifdef __ANDROID__
    if (access("/dev/kgsl-3d0", F_OK) == 0) { choice(R_DRIVER, "Built-in", "0"); choice(R_DRIVER, "Turnip", "1"); now.v[R_DRIVER] = app_get("turnip"); }
    now.v[R_FPS] = app_get("fps");
#else
    rt_cfg_get("fps_counter", s, sizeof s); now.v[R_FPS] = s[0] == '1';
#endif
    now.v[R_FULL] = HAS_FULLSCREEN ? rt_cocoa_is_fullscreen((uint32_t)rt_last_surface_hwnd) != 0 : 0;
    now.v[R_DOF] = rd8(0xf60735u) != 0; now.v[R_GRASS] = rd8(0xf60736u) != 0; now.v[R_SHADOWS] = rd8(0xf60737u) != 0;
    int line = 0;
    for (int r = 0; r < R_SELECTS; r++) row_of[r] = list[r].n > 1 ? line++ : -1;
    int sw = 0;   /* the switches, two to a line */
    for (int r = R_FULL; r < R_COUNT; r++) row_of[r] = (r == R_FULL && !HAS_FULLSCREEN) || (r == R_FPS && !HAS_COUNTER) ? -1 : line + sw++ / 2;
    shown = line + (sw + 1) / 2;
    want = now;
}
static int column(int r) { int n = 0; for (int i = R_FULL; i < r; i++) if (row_of[i] >= 0) n++; return n & 1; }
static int at(int line, int col) {   /* the row on a line (and column, for switches; the last line may have only one) */
    for (int r = 0; r < R_COUNT; r++) if (row_of[r] == line && (r < R_SELECTS || column(r) == col)) return r;
    for (int r = 0; r < R_COUNT; r++) if (row_of[r] == line) return r;
    return R_RES;
}
static int same(const Values *a, const Values *b, int r) {
    return r == R_RES || r == R_ASPECT ? a->v[R_ASPECT] == b->v[R_ASPECT] && a->v[R_RES] == b->v[R_RES] : a->v[r] == b->v[r];
}
static int changed(void) { for (int r = 0; r < R_COUNT; r++) if (row_of[r] >= 0 && !same(&now, &want, r)) return 1; return 0; }

/* ---------------- using them ---------------- */
static char used_res[24], old_res[24];             /* the lists follow the shape on the page: the values themselves are kept here */
static void use(const Values *from, const Values *to, const char *res) {
    int scale = !same(from, to, R_SCALE), w, h;
    if (scale) rt_render_scale_set((float)atof(list[R_SCALE].v[to->v[R_SCALE]].val));
    if ((scale || strcmp(used_res, res)) && rt_resolution_parse(res, &w, &h)) rt_resolution_set(w, h);   /* (a device reset: the 3D scene's textures are made anew) */
    snprintf(used_res, sizeof used_res, "%s", res);
    if (!same(from, to, R_AA)) {
        const char *v = list[R_AA].v[to->v[R_AA]].val;
        mtlr_set_mfx(upscaler(v));
        if (HAS_FILTERS) { mtlr_set_fxaa(!strcmp(v, "fxaa")); mtlr_set_msaa(!strncmp(v, "msaa", 4) ? atoi(v + 4) : 1); }
    }
    if (HAS_FILTERS && !same(from, to, R_CAP)) mtlr_set_pace(atof(list[R_CAP].v[to->v[R_CAP]].val));
    if (HAS_FULLSCREEN && !same(from, to, R_FULL)) rt_cocoa_set_fullscreen((uint32_t)rt_last_surface_hwnd, to->v[R_FULL]);
#ifdef __ANDROID__
    if (!same(from, to, R_FPS)) SDL_SendAndroidMessage(0x8001, to->v[R_FPS]);   /* OpenHexActivity */
#elif HAS_COUNTER
    if (!same(from, to, R_FPS)) rt_fps_counter(to->v[R_FPS]);
#endif
}
static void keep(void) {   /* for the next start (the game keeps its own three, F_4049b0) */
    rt_cfg_set("resolution", used_res); rt_cfg_set("render_scale", list[R_SCALE].v[want.v[R_SCALE]].val);
    { const char *v = list[R_AA].v[want.v[R_AA]].val; rt_cfg_set("aa", v); if (HAS_FILTERS) rt_cfg_set("fxaa", !strcmp(v, "fxaa") ? "1" : "0"); }
    if (HAS_FILTERS) rt_cfg_set("fps", list[R_CAP].v[want.v[R_CAP]].val);
    if (HAS_FULLSCREEN) rt_cfg_set("fullscreen", want.v[R_FULL] ? "1" : "0");
#ifdef __ANDROID__
    if (row_of[R_DRIVER] >= 0) app_set("turnip", want.v[R_DRIVER]);
    app_set("fps", want.v[R_FPS]);
#elif HAS_COUNTER
    rt_cfg_set("fps_counter", want.v[R_FPS] ? "1" : "0");
#endif
    rt_log("[options] kept: %s, scale %s", used_res, list[R_SCALE].v[want.v[R_SCALE]].val);
}

/* ---------------- the page's update ---------------- */
static uint32_t call(CPU *c, uint32_t fn, uint32_t ecx, int n, uint32_t a0, uint32_t a1, uint32_t a2, uint32_t a3) {
    uint32_t a[4] = {a0, a1, a2, a3}; c->ecx = ecx; inside++; uint32_t r = guest_call(c, fn, n, a); inside--; return r;
}
static void sound(CPU *c, uint32_t name, uint32_t kind) { static uint32_t buf; if (!buf) buf = gcalloc(1, 64); call(c, 0x516270u, self, 4, buf, name, kind, 0); }
enum { SND_CURSOR = 0xd58044, SND_DECIDE = 0xd585c0 };
static void settings_to_game(void) {
    wr8(self + 0xf5, (uint8_t)want.v[R_DOF]); wr8(self + 0xf6, (uint8_t)want.v[R_GRASS]); wr8(self + 0xf7, (uint8_t)want.v[R_SHADOWS]); wr8(self + 0xe4, 1);
}
static void step(CPU *c, int r, int by) {   /* the next or previous choice */
    int n = list[r].n, lines = r == R_ASPECT ? res_lines() : 0; want.v[r] = (want.v[r] + by + n) % n;
    if (r == R_ASPECT) { want.v[R_RES] = resolutions(want.v[r], lines, want.v[r] == now.v[R_ASPECT] ? old_res : NULL); }
    settings_to_game(); sound(c, SND_CURSOR, 0x20);
}
static void toggle(CPU *c, int r) { want.v[r] = !want.v[r]; settings_to_game(); sound(c, SND_CURSOR, 0x20); }

/* geometry, in the interface's 1280x720 units around the middle of the screen, y up */
#define PITCH 41.0f
#define SMALL 0.86f                                /* rows are a little smaller than the game's one */
static float line_y(int line) { float gap = 0; for (int r = 0; r < R_SELECTS; r++) if (row_of[r] >= 0) gap = 1; float top = 172.0f - (8 - (shown > 8 ? 8 : shown)) * PITCH * 0.42f; int sel = 0; for (int r = 0; r < R_SELECTS; r++) sel += row_of[r] >= 0; return top - (float)line * PITCH - (gap && line >= sel ? 9.0f : 0); }
static float dot_x(int r) { return column(r) ? 268.0f : -118.0f; }
static float fit_x = 1, fit_y = 1; static int bb_w = 1280, bb_h = 720;
void slw_options_screen(int w, int h) { float a = (float)w / (float)h, n = 16.0f / 9.0f; bb_w = w; bb_h = h; fit_x = a > n ? n / a : 1; fit_y = a < n ? a / n : 1; }
static int under_mouse(float x, float y, int *side) {
    *side = 1;
    if (y > 270 && y < 346 && x > -608 && x < -360) return C_BACK;
    if (y > -248 && y < -188) { if (x > -258 && x < -56) return C_APPLY; if (x > 45 && x < 247) return C_CANCEL; }
    for (int r = 0; r < R_COUNT; r++) if (row_of[r] >= 0 && fabsf(y - line_y(row_of[r])) < PITCH / 2) {
        if (r < R_SELECTS) { if (x > -460 && x < 352) { *side = x < 126.5f ? -1 : 1; return r; } }
        else if (x < dot_x(r) + 30 && x > dot_x(r) - 330) return r;
    }
    return -1;
}
static void act(CPU *c, uint32_t arg, int what) {   /* Back, Apply, Cancel: the game's own handling, as if its cursor were there */
    if ((what == C_APPLY || what == C_CANCEL) && !changed()) return;
    if (what == C_APPLY) { snprintf(old_res, sizeof old_res, "%s", used_res); use(&now, &want, list[R_RES].v[want.v[R_RES]].val); }
    wr32(self + 0xdc, what == C_BACK ? 0 : what == C_APPLY ? 9 : 10); wr32(self + 0x12c, (rd32(self + 0x12c) & ~0x3cu) | 4u);
    call(c, 0x409f80u, self + 8, 1, arg, 0, 0, 0);
}
static void update(CPU *c, uint32_t arg) {
    uint32_t q = rd32(self + 0xe8);
    if (q) {   /* one of the game's questions is open: 1 lose the changes? 2 keep these settings? 3 cancel the changes? */
        uint32_t t = self; call(c, 0x409f80u, self + 8, 1, arg, 0, 0, 0);
        int left = self != t; self = t;                /* (losing the changes closes the page right there, slw_options_open) */
        if (rd32(self + 0xe8)) { if (left) self = 0; return; }
        int yes = rd32(self + 0xdc) == 0;
        if (q == 2 && yes) { keep(); now = want; snprintf(old_res, sizeof old_res, "%s", used_res); cur = C_BACK; }
        else if (q == 2) use(&want, &now, old_res);
        if ((q == 1 && yes) || (q == 3 && yes)) { resolutions(now.v[R_ASPECT], 0, old_res); want = now; settings_to_game(); cur = C_BACK; }
        if (left) { self = 0; alive = 0; }
        return;
    }
    uint32_t k = rd32(0xfd3edcu), ev = rd32(self + 0x12c) >> 2 & 15; wr32(self + 0x12c, rd32(self + 0x12c) & ~0x3cu);
    int pad = k && !rd8(k + 0x4d);
#define KEY(o) (k && rd8(k + (o)))
#define PAD(m) (pad && (call(c, 0x406be0u, 0, 2, 0, m, 0, 0) & 0xff))
#define PADB(m) (pad && (call(c, 0x406bb0u, 0, 2, 0, m, 0, 0) & 0xff))
    int ok = (ev & 1) || PADB(1) || KEY(0x15b), back = (ev & 2) || PADB(2) || KEY(0x169), up = PAD(0x10000) || KEY(0x174), down = PAD(0x20000) || KEY(0x176),
        left = (ev & 4) || PAD(0x40000) || KEY(0x173), right = (ev & 8) || PAD(0x80000) || KEY(0x175), before = cur, side = 1;
    {   /* the mouse */
        static int mx = -1, my = -1, was; int down_now = rt_keys[1] != 0, click = down_now && !was; was = down_now;
        if (mx != rt_mouse_x || my != rt_mouse_y || click) {
            int first = mx < 0; mx = rt_mouse_x; my = rt_mouse_y;
            int r = under_mouse(((float)mx / (float)bb_w - 0.5f) * 1280.0f / fit_x, (0.5f - (float)my / (float)bb_h) * 720.0f / fit_y, &side);
            if (r >= 0 && !first && !((r == C_APPLY || r == C_CANCEL) && !changed())) { cur = r; if (click) { if (r < R_SELECTS) { if (side < 0) left = 1; else right = 1; } else ok = 1; } }
        }
    }
    int any = changed();
    if (back) { act(c, arg, C_BACK); return; }
    if (ok) {
        if (cur >= C_BACK) { act(c, arg, cur); return; }
        if (cur >= R_SELECTS) toggle(c, cur); else step(c, cur, 1);
    } else if (up || down) {
        int line = cur == C_BACK ? -1 : cur > C_BACK ? shown : row_of[cur], col = cur == C_CANCEL ? 1 : cur >= R_SELECTS && cur < R_COUNT ? column(cur) : 0;
        line += down ? 1 : -1; if (line > shown || (line == shown && !any)) line = -1; if (line < -1) line = any ? shown : shown - 1;
        cur = line < 0 ? C_BACK : line == shown ? (col ? C_CANCEL : C_APPLY) : at(line, col);
    } else if (left || right) {
        if (cur < R_SELECTS) step(c, cur, right ? 1 : -1);
        else if (cur < R_COUNT) { int r = at(row_of[cur], !column(cur)); cur = r; }
        else if (cur > C_BACK) cur = cur == C_APPLY ? C_CANCEL : C_APPLY;
    }
    if (cur != before) { if (cur < R_COUNT && before < R_COUNT) sound(c, SND_CURSOR, 0x20); }
    wr32(self + 0xdc, cur == C_BACK ? 0 : cur == C_APPLY ? 9 : cur == C_CANCEL ? 10 : 1);
    call(c, 0x4060a0u, self, 0, 0, 0, 0, 0);       /* highlights Back / Apply / Cancel */
    wr8(self + 0xe4, 1); call(c, 0x404d00u, self, 0, 0, 0, 0, 0);
}

/* hooks: nonzero when the game's function is not to run */
static CPU saved;
int slw_options_update(CPU *c) {
    if (inside) return 0;
    uint32_t t = c->ecx - 8, arg = rd32(c->esp + 4);   /* (it is given the object's second base) */
    if (rd32(t + 0xd8) != 2) return 0;
    if (t != self) return 0;                        /* (its page was opened before the hooks: never) */
    alive = 4; saved = *c; update(c, arg);
    void *th = c->thread; *c = saved; c->thread = th;
    if (rd32(t + 0xd8) != 2) { self = 0; alive = 0; }
    return 1;
}
int slw_options_changed(CPU *c) { return self && c->ecx == self && changed(); }
int slw_options_open(CPU *c) {   /* F_4078a0(page): the Video page without the game's mouse areas, which are where its rows were */
    uint32_t t = c->ecx, page = rd32(c->esp + 4);
    static int again; if (again) return 0;
    if (page != 2) { if (t == self) { self = 0; alive = 0; } return 0; }
    self = t; load(); snprintf(used_res, sizeof used_res, "%s", list[R_RES].v[now.v[R_RES]].val); snprintf(old_res, sizeof old_res, "%s", used_res); cur = at(0, 0); alive = 4;
    CPU s = *c; uint32_t mouse = rd32(t + 0xd0), none = 99;
    again = 1; guest_call(c, 0x4078a0u, 1, &none); c->ecx = t;   /* (closes the page before, with its mouse areas) */
    wr32(t + 0xd0, 0); guest_call(c, 0x4078a0u, 1, &page); again = 0;
    wr32(t + 0xd0, mouse); void *th = c->thread; *c = s; c->thread = th;
    return 1;
}
void slw_ui_text(CPU *c) {   /* the selector's text: any, so that the font is drawn with (the texts below take its place) */
    static uint32_t any; uint32_t n = rd32(c->esp + 8);
    if (!self || !n || strcmp((const char *)G2H(n), "res_text")) return;
    if (!any) { any = gmalloc(8); strcpy((char *)G2H(any), "OpenHex"); }
    wr32(c->esp + 12, any);
}

/* ---------------- the page's drawing ---------------- */
typedef struct { float x, y, z; uint32_t c, c2; float u, v, w0, w1; } Vtx;   /* corners in order: 0 and 3 are opposite */
#define MAXQ 9000
static Vtx out_v[MAXQ * 4]; static int out_n;
static float ox, oy, oscale = 1, oalpha = 1;       /* the page's opening animation, from the game's box: position, size, opacity */
static uint32_t tint(uint32_t c) { return (c & ~0xffu) | (uint32_t)((float)(c & 0xff) * oalpha + 0.5f); }
static void quad(float x0, float y0, float x1, float y1, float u0, float v0, float u1, float v1, uint32_t c) {
    if (out_n >= MAXQ) return;
    Vtx *q = &out_v[4 * out_n++]; c = tint(c);
    x0 = ox + x0 * oscale; x1 = ox + x1 * oscale; y0 = oy + y0 * oscale; y1 = oy + y1 * oscale;
    q[0] = (Vtx){x0, y0, 0, c, 0xff, u0, v0, 0, 0}; q[1] = (Vtx){x0, y1, 0, c, 0xff, u0, v1, 0, 0};
    q[2] = (Vtx){x1, y0, 0, c, 0xff, u1, v0, 0, 0}; q[3] = (Vtx){x1, y1, 0, c, 0xff, u1, v1, 0, 0};
}
#define YELLOW 0xffe231ffu
#define WHITE 0xffffffffu
#define BLACK 0x000000ffu
/* where the menu font's letters are in its 512x330 picture: left, top, right (each is 32 high), from ' ' to 'z' */
static const short glyph[][3] = {
    {0, 0, 12}, {12, 0, 24}, {0, 0, 0}, {0, 0, 0}, {0, 0, 0}, {90, 0, 118}, {118, 0, 144}, {144, 0, 152}, {154, 0, 165}, {165, 0, 175}, {176, 0, 190}, {190, 0, 211},
    {211, 0, 221}, {222, 0, 235}, {235, 0, 245}, {245, 0, 261}, {261, 0, 283}, {283, 0, 303}, {303, 0, 326}, {326, 0, 348}, {348, 0, 370}, {370, 0, 393}, {393, 0, 415},
    {415, 0, 436}, {436, 0, 459}, {0, 42, 23}, {23, 42, 34}, {0, 0, 0}, {0, 0, 0}, {0, 0, 0}, {0, 0, 0}, {104, 42, 123}, {0, 0, 0},
    {148, 42, 176}, {176, 42, 198}, {199, 42, 218}, {219, 42, 244}, {244, 42, 264}, {265, 42, 286}, {288, 42, 311}, {311, 42, 335}, {335, 42, 346}, {347, 42, 363},
    {363, 42, 388}, {388, 42, 409}, {409, 42, 443}, {443, 42, 467}, {467, 42, 494}, {0, 83, 23}, {23, 83, 48}, {48, 83, 71}, {71, 83, 90}, {90, 83, 113}, {113, 83, 137},
    {137, 83, 160}, {160, 83, 192}, {192, 83, 217}, {217, 83, 241}, {241, 83, 262}, {0, 0, 0}, {0, 0, 0}, {0, 0, 0}, {0, 0, 0}, {0, 0, 0}, {0, 0, 0},
    {345, 83, 367}, {367, 83, 389}, {389, 83, 405}, {405, 83, 427}, {427, 83, 448}, {448, 83, 462}, {462, 83, 483}, {0, 122, 23}, {23, 122, 32}, {32, 122, 44},
    {46, 122, 67}, {67, 122, 78}, {78, 122, 109}, {109, 122, 131}, {131, 122, 153}, {153, 122, 175}, {175, 122, 197}, {197, 122, 213}, {213, 122, 229}, {229, 122, 245},
    {245, 122, 266}, {266, 122, 286}, {286, 122, 318}, {318, 122, 340}, {340, 122, 360}, {360, 122, 379},
};
static const short *letter(char ch) { int i = (unsigned char)ch - ' '; return i >= 0 && i < (int)(sizeof glyph / sizeof *glyph) && glyph[i][2] ? glyph[i] : glyph[0]; }
static float width(const char *s, float sx) { float w = 0; for (; *s; s++) { const short *g = letter(*s); w += (float)(g[2] - g[0]) * sx; } return w; }
static void text(const char *s, float x, float y, float sx, float sy, uint32_t c) {   /* from x, around y */
    for (; *s; s++) { const short *g = letter(*s); float w = (float)(g[2] - g[0]) * sx; if (*s != ' ') quad(x, y + 16 * sy, x + w, y - 16 * sy, g[0] / 512.0f, g[1] / 330.0f, g[2] / 512.0f, (g[1] + 32) / 330.0f, c); x += w; }
}
/* a label in the manner of the page's own: a coloured rim, black, and the letters */
static void label(const char *s, float right, float y, float sx, float sy, int on) {
    float x = right - width(s, sx); static const float d[8][2] = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {0.7f, 0.7f}, {-0.7f, 0.7f}, {0.7f, -0.7f}, {-0.7f, -0.7f}};
    for (int i = 0; i < 8; i++) text(s, x + d[i][0] * 4.2f, y + d[i][1] * 4.2f - 0.6f, sx, sy, on ? YELLOW : WHITE);
    for (int i = 0; i < 8; i++) text(s, x + d[i][0] * 2.6f, y + d[i][1] * 2.6f - 0.6f, sx, sy, BLACK);
    text(s, x, y, sx, sy, on ? WHITE : YELLOW);
}
static const char *const names[R_COUNT] = {"Aspect Ratio", "Resolution", "Render Scale", "Anti-Aliasing", "Frame Cap", "Graphics Driver", "Fullscreen", "DoF", "Grass", "Shadows", "FPS Counter"};
static void dot(float x, float y, int on) {        /* a switch: a rim, black, and a yellow middle when it is on */
    static const float g[3][3] = {{18.1f, 16.9f, 2.8f}, {16.3f, 15.2f, 2.5f}, {12.6f, 11.8f, 2.0f}};
    for (int i = 0; i < (on ? 3 : 2); i++) for (int m = -1; m <= 1; m += 2) {
        float a = g[i][0] * SMALL, h = g[i][1] * SMALL, in = g[i][2] * SMALL; uint32_t c = i == 0 ? WHITE : i == 1 ? BLACK : 0xffe600ffu;
        quad(x + (float)m * a, y + h, x - (float)m * in, y - h, 0.2227f, 0.5156f, 0.28125f, 0.9219f, c);
    }
}
static int near_(float a, float b) { return fabsf(a - b) < 0.004f; }
/* the page's draws, as they come; 1 when they are replaced by *out */
static int page_draw(const Vtx *v, unsigned n, unsigned tw, unsigned th, const void **out, unsigned *on) {
    out_n = 0;
    if (tw == 1024 && th == 512) {                 /* the labels, as pictures: Apply and Cancel stay */
        if (v[0].y < oy - 150 * oscale) return 0;
        *out = out_v; *on = 0; return 1;
    }
    if (tw == 512 && th == 256 && n == 8 && near_(v[0].u, 0.4375f) && near_(v[0].v, 0.1016f)) {   /* the box's round ends, drawn before it */
        float cy = (v[0].y + v[3].y) / 2; if (fabsf(v[0].y - v[3].y) > 80) return 0;
        for (int r = 0; r < R_SELECTS; r++) if (row_of[r] >= 0) for (unsigned q = 0; q < 8; q += 4) {
            Vtx *o = &out_v[4 * out_n++]; for (int i = 0; i < 4; i++) { o[i] = v[q + (unsigned)i]; o[i].y = oy + line_y(row_of[r]) * oscale + (o[i].y - cy) * SMALL; }
        }
        *out = out_v; *on = (unsigned)out_n * 4; return 1;
    }
    if (tw == 512 && th == 128) {
        if (n == 72) {                             /* the selector's box: 18 quads */
            float x0 = 1e9f, x1 = -1e9f, y0 = 1e9f, y1 = -1e9f;
            for (unsigned i = 0; i < n; i++) { x0 = fminf(x0, v[i].x); x1 = fmaxf(x1, v[i].x); y0 = fminf(y0, v[i].y); y1 = fmaxf(y1, v[i].y); }
            if (y1 - y0 > 80) return 0;
            oscale = (x1 - x0) / 319.73f; ox = (x0 + x1) / 2 - 126.48f * oscale; oy = (y0 + y1) / 2 - 153.39f * oscale; oalpha = (float)(v[0].c & 0xff) / 255.0f;
            for (int r = 0; r < R_SELECTS; r++) if (row_of[r] >= 0) for (unsigned q = 0; q + 4 <= n && out_n < MAXQ; q += 4) {
                Vtx *o = &out_v[4 * out_n++]; float cx = (x0 + x1) / 2, cy = (y0 + y1) / 2, y = oy + line_y(row_of[r]) * oscale;
                for (int i = 0; i < 4; i++) { o[i] = v[q + (unsigned)i]; o[i].x = cx + (o[i].x - cx); o[i].y = y + (o[i].y - cy) * SMALL; }
            }
            for (int r = R_FULL; r < R_COUNT; r++) if (row_of[r] >= 0) dot(dot_x(r), line_y(row_of[r]), want.v[r]);
            *out = out_v; *on = (unsigned)out_n * 4; return 1;
        }
        if (near_(v[0].u, 0.2227f) && near_(v[0].v, 0.5156f)) { *out = out_v; *on = 0; return 1; }   /* the game's four switches */
        return 0;
    }
    if (tw == 512 && th == 330) {                  /* the font: every text of the page */
        if (v[0].y < -400) return 0;
        for (int r = 0; r < R_COUNT; r++) if (row_of[r] >= 0) {
            float y = line_y(row_of[r]);
            if (r < R_SELECTS) {
                const char *s = list[r].v[want.v[r]].name; text(s, 126.5f - width(s, 0.75f) / 2, y, 0.75f, 0.70f, cur == r ? WHITE : YELLOW);
                label(names[r], -112, y, 0.86f, 0.92f, cur == r);
            } else label(names[r], dot_x(r) - 32, y, 0.86f, 0.92f, cur == r);
        }
#ifdef __ANDROID__
        if (row_of[R_DRIVER] >= 0 && want.v[R_DRIVER] != now.v[R_DRIVER]) { const char *s = "The driver changes the next time OpenHex starts"; text(s, -width(s, 0.62f) / 2, -172, 0.62f, 0.6f, WHITE); }
#endif
        *out = out_v; *on = (unsigned)out_n * 4; return 1;
    }
    if (tw == 128 && th == 128 && n == 24) {       /* the arrows */
        for (int r = 0; r < R_SELECTS; r++) if (row_of[r] >= 0) for (int m = -1; m <= 1; m += 2) {
            static const float g[3][3] = {{222.2f, 183.9f, 15.8f}, {217.0f, 187.3f, 11.8f}, {214.2f, 189.3f, 9.6f}};
            for (int i = 0; i < 3; i++) {
                uint32_t c = i == 1 ? BLACK : (i == 0) == (cur == r) ? YELLOW : WHITE; float y = line_y(row_of[r]), h = g[i][2] * SMALL;
                quad(126.48f + (float)m * g[i][0], y + h, 126.48f + (float)m * g[i][1], y - h, 0.5f, 0, 1, 0.75f, c);
            }
        }
        *out = out_v; *on = (unsigned)out_n * 4; return 1;
    }
    return 0;
}
int rt_game_draw_quads(uint32_t vs, uint32_t ps, const void *verts, unsigned n, unsigned stride, const void **out, unsigned *on) {
    extern unsigned rt_draw_tex0_w, rt_draw_tex0_h; (void)ps;
    if (alive <= 0 || vs != 0x1f78d371u || stride != sizeof(Vtx) || n < 4) return 0;
    return page_draw((const Vtx *)verts, n, rt_draw_tex0_w, rt_draw_tex0_h, out, on);
}
void rt_game_frame(void) { if (alive > 0) alive--; }

/* The game reads its settings back from the registry when it starts (misc.c keeps it): not the picture's size and full screen,
   which are this page's own (display.cfg) */
int rt_game_registry_skip(const char *name) { return !strcmp(name, "res_width") || !strcmp(name, "res_height") || !strcmp(name, "res_fullscreen"); }
