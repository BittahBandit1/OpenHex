// OpenHex on Linux: where Sonic Lost World's files are, and where saves go.
//   game files: $RT_GAME_DIR, else the folder remembered in <data>/gamedir.cfg, else the first folder found holding
//   disk/sonic2013_0.cpk on removable storage or in the home folder, else the player picks it (folder dialog).
//   saves/settings: $RT_DATA_DIR, else $XDG_DATA_HOME/OpenHex (~/.var/app/<id>/data/OpenHex in a Flatpak).
#ifndef __APPLE__
#include "rt32.h"
#include <SDL3/SDL.h>
#include <glob.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

static int is_game_dir(const char *d) {
    char p[1200]; snprintf(p, sizeof p, "%s/disk/sonic2013_0.cpk", d);
    return access(p, R_OK) == 0;
}
static void remember(const char *d) {
    char p[1200]; snprintf(p, sizeof p, "%s/gamedir.cfg", rt_data_dir);
    FILE *f = fopen(p, "w"); if (f) { fprintf(f, "%s\n", d); fclose(f); }
}
static int search(void) {
    const char *home = getenv("HOME"); char pat[1200];
    const char *roots[] = { "/run/media/*/*", "/media/*/*", "/media/*", "/mnt/*", "/storage/*", "/roms", "/userdata", "%s", "%s/Games" };
    // in each root: the folder itself, one and two levels down (SD/Sonic Lost World, SD/Games/Sonic Lost World,
    // SD/SteamLibrary/steamapps/common/Sonic Lost World)
    const char *subs[] = { "", "/*", "/*/*", "/*/*/*/*" };
    for (unsigned r = 0; r < sizeof roots / sizeof *roots; r++)
        for (unsigned k = 0; k < sizeof subs / sizeof *subs; k++) {
            char root[1024]; snprintf(root, sizeof root, roots[r], home ? home : "/");
            snprintf(pat, sizeof pat, "%s%s/disk/sonic2013_0.cpk", root, subs[k]);
            glob_t g; if (glob(pat, GLOB_NOSORT, NULL, &g) != 0) continue;
            for (size_t i = 0; i < g.gl_pathc; i++) {
                char *p = g.gl_pathv[i]; char *e = strstr(p, "/disk/sonic2013_0.cpk"); if (!e) continue; *e = 0;
                snprintf(rt_game_dir, sizeof rt_game_dir, "%s", p);
                globfree(&g); return 1;
            }
            globfree(&g);
        }
    return 0;
}
static volatile int picked;   // 0 waiting, 1 chose a folder, -1 cancelled / failed
static void SDLCALL on_pick(void *u, const char *const *list, int filter) {
    (void)u; (void)filter;
    if (list && list[0]) { snprintf(rt_game_dir, sizeof rt_game_dir, "%s", list[0]); picked = 1; } else picked = -1;
}
static const char *help =
    "Copy the game's folder from your Steam install (steamapps/common/Sonic Lost World, with its 'disk' and 'movie' "
    "folders) to your SD card or home folder, then start the game again. It is found automatically. To use a "
    "specific folder, run:  flatpak run --env=RT_GAME_DIR=/path/to/Sonic\\ Lost\\ World io.github.bittahbandit1.OpenHex";

int slw_linux_paths(void) {
    const char *dd = getenv("RT_DATA_DIR"); char buf[1024];
    if (!dd || !*dd) {
        const char *x = getenv("XDG_DATA_HOME"), *h = getenv("HOME");
        if (x && *x) snprintf(buf, sizeof buf, "%s/OpenHex", x); else snprintf(buf, sizeof buf, "%s/.local/share/OpenHex", h ? h : ".");
        dd = buf;
    }
    snprintf(rt_data_dir, sizeof rt_data_dir, "%s", dd);
    { char p[1100]; snprintf(p, sizeof p, "%s", rt_data_dir); for (char *s = p + 1; *s; s++) if (*s == '/') { *s = 0; mkdir(p, 0755); *s = '/'; } mkdir(p, 0755); }

    const char *gd = getenv("RT_GAME_DIR");
    if (gd && *gd) { snprintf(rt_game_dir, sizeof rt_game_dir, "%s", gd); return 1; }
    { char p[1200]; snprintf(p, sizeof p, "%s/gamedir.cfg", rt_data_dir); FILE *f = fopen(p, "r");
      if (f) { char line[1024] = ""; if (fgets(line, sizeof line, f)) { line[strcspn(line, "\r\n")] = 0; if (is_game_dir(line)) { snprintf(rt_game_dir, sizeof rt_game_dir, "%s", line); fclose(f); return 1; } } fclose(f); } }
    if (search()) { remember(rt_game_dir); return 1; }
    // not found: ask (the desktop portal's folder chooser; on systems without one this fails and we explain)
    if (SDL_Init(SDL_INIT_VIDEO)) {
        SDL_ShowOpenFolderDialog(on_pick, NULL, NULL, NULL, false);
        while (!picked) { SDL_Event e; SDL_WaitEventTimeout(&e, 50); }
        if (picked == 1 && is_game_dir(rt_game_dir)) { remember(rt_game_dir); return 1; }
        SDL_ShowSimpleMessageBox(SDL_MESSAGEBOX_ERROR, "OpenHex: Sonic Lost World's files not found", help, NULL);
    }
    fprintf(stderr, "OpenHex: Sonic Lost World's files not found.\n%s\n", help);
    return 0;
}
#endif
