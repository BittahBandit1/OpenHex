// OpenHex (Sonic Lost World) — game.c: runtime settings, then boot the recompiled guest.
#include "rt32.h"
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <errno.h>
#include <unistd.h>
#include <sys/stat.h>
#ifdef __APPLE__
#include <TargetConditionals.h>
#endif

// rt32.h doesn't declare the boot entry points (they live in rt32.c); declare them here.
void rt_init(const char *image_path);
void rt_run(void);
void mtlr_init(void) __attribute__((weak));
void *d3d9mtl_Direct3DCreate9(unsigned) __attribute__((weak));   // present in D3D9_BACKEND=metal builds

#if TARGET_OS_IPHONE
#include <dirent.h>
// A personal build (Makefile.ios: IPA_GAME) has the game's files in the app, which can't be written to, and the game
// keeps its saves next to them: the game folder stays in Documents, with a link to each of the app's files. Made at
// every start, because the app's own path changes when it is updated; files copied in by hand are left alone.
static void link_bundled_game(void) {
    extern int _NSGetExecutablePath(char *, uint32_t *);
    char app[1024], from[1300], to[1400]; uint32_t n = sizeof app;
    if (_NSGetExecutablePath(app, &n) != 0 || !strrchr(app, '/')) return;
    *strrchr(app, '/') = 0; strncat(app, "/Game", sizeof app - strlen(app) - 1);
    DIR *d = opendir(app); if (!d) return;
    for (struct dirent *e; (e = readdir(d));) {
        if (e->d_name[0] == '.') continue;
        snprintf(from, sizeof from, "%s/%s", app, e->d_name); snprintf(to, sizeof to, "%s/%s", rt_game_dir, e->d_name);
        struct stat st; if (lstat(to, &st) == 0) { if (!S_ISLNK(st.st_mode)) continue; unlink(to); }
        if (symlink(from, to) != 0) rt_log("[game] link %s: %s", e->d_name, strerror(errno));
    }
    closedir(d);
}
#endif

#ifdef __ANDROID__
#define main SDL_main   // SDLActivity calls SDL_main in libmain.so
__attribute__((visibility("default")))
#endif
int main(int argc, char **argv) {
#ifdef __ANDROID__
    extern void slw_android_early(void);
    slw_android_early();
#endif

    rt_game.name = "OpenHex";
    rt_game.window_title = "OpenHex";
    rt_game.exe  = "slw.exe";
    rt_game.win_dir  = "C:\\Games\\Sonic Lost World";
    rt_game.docs_dir = "C:\\Users\\Player\\Documents";
    rt_game.image = "orig.exe";
    rt_game.steam_app_id = 329440;   // Sonic Lost World

#if !TARGET_OS_IPHONE
    // test runs (tools/claude_runner.sh sets RT_DEV_DIR to claude-runs/): the log goes to <RT_DEV_DIR>/game.log, and
    // <RT_DEV_DIR>/env (KEY=VALUE lines, '#' comments) sets variables before anything else, RT_GAME_DIR and
    // RT_DATA_DIR included, so test switches change between runs without a rebuild
    {
        const char *cr = getenv("RT_DEV_DIR");
        if (cr && *cr && access(cr, W_OK) == 0) {
            char lp[1100]; snprintf(lp, sizeof lp, "%s/game.log", cr);
            if (freopen(lp, "w", stderr)) setvbuf(stderr, NULL, _IONBF, 0);
            snprintf(lp, sizeof lp, "%s/env", cr);
            FILE *ef = fopen(lp, "r");
            if (ef) {
                char line[1024];
                while (fgets(line, sizeof line, ef)) {
                    line[strcspn(line, "\r\n")] = 0;
                    char *eq = strchr(line, '=');
                    if (line[0] == '#' || !eq) continue;
                    *eq = 0; setenv(line, eq + 1, 1);
                    fprintf(stderr, "[claude-env] %s=%s\n", line, eq + 1);
                }
                fclose(ef);
            }
        }
    }
#endif

    // Host-side locations: the game data folder, and the save/data folder.
#if TARGET_OS_IPHONE
    // everything in the app's Documents folder (Files app > On My iPad > OpenHex): the game's files and its saves in
    // "Sonic Lost World" (copied from the PC install, or links to the ones inside a personal build), settings and the
    // log in "OpenHex"
    {
        const char *home = getenv("HOME"); char p[1100];
        snprintf(rt_game_dir, sizeof rt_game_dir, "%s/Documents/Sonic Lost World", home);
        snprintf(rt_data_dir, sizeof rt_data_dir, "%s/Documents/OpenHex", home);
        mkdir(rt_data_dir, 0755); mkdir(rt_game_dir, 0755);
        snprintf(p, sizeof p, "%s/display.cfg", rt_data_dir);
        if (access(p, F_OK) != 0) {   // first launch: the screen's own resolution, rendered at 75% and upscaled by MetalFX
            FILE *f = fopen(p, "w"); if (f) { fputs("resolution=native\nrender_scale=0.75\naa=metalfx\n", f); fclose(f); }
        }
        link_bundled_game();
        if (chdir(rt_game_dir) != 0) rt_log("[game] warning: chdir to %s failed: %s", rt_game_dir, strerror(errno));
    }
#elif defined(__APPLE__)
    // the Steam folder NSR passes, RT_GAME_DIR, a remembered or found Steam folder, or one the player picks (mac_paths.c)
    extern int slw_mac_paths(int, char **);
    if (!slw_mac_paths(argc, argv)) return 1;
    if (chdir(rt_game_dir) != 0) rt_log("[game] warning: chdir to %s failed: %s", rt_game_dir, strerror(errno));
#elif defined(__ANDROID__)
    // Android: the app's external files folder holds the game's files ("Game") and saves (android_paths.c)
    extern int slw_android_paths(void);
    if (!slw_android_paths()) return 1;
    if (chdir(rt_game_dir) != 0) rt_log("[game] warning: chdir to %s failed: %s", rt_game_dir, strerror(errno));
#else
    // Linux: saves and settings in $XDG_DATA_HOME/OpenHex (inside a Flatpak, its own data folder); the game's
    // files wherever the player keeps them (an SD card), found or picked once and remembered (linux_paths.c)
    extern int slw_linux_paths(void);
    if (!slw_linux_paths()) return 1;
    if (chdir(rt_game_dir) != 0) rt_log("[game] warning: chdir to %s failed: %s", rt_game_dir, strerror(errno));
#endif

    rt_verbose = getenv("RT_VERBOSE") != NULL;

    rt_log_to_file("OpenHex");
#if TARGET_OS_IPHONE
    {   // the game's files must be copied in once (Files app); until they are, say so on screen
        char p[1200]; snprintf(p, sizeof p, "%s/disk/sonic2013_0.cpk", rt_game_dir);
        extern void rt_ios_message(const char *title, const char *text);   // uikit32.m: shows it, never returns
        if (access(p, R_OK) != 0) {
            rt_log("[game] game files missing in %s", rt_game_dir);
            rt_ios_message("Game files needed",
                "Copy everything inside your PC's \"Sonic Lost World\" folder (disk, slw.exe and the rest) into Files > On My iPad > OpenHex > Sonic Lost World, then open OpenHex again.");
        }
    }
#endif
    rt_log("[game] game files: %s", rt_game_dir);
    rt_log("[game] saves and settings: %s", rt_data_dir);
    rt_verbose = getenv("RT_VERBOSE") != NULL;   // again: claude-runs/env may have set it
    if (d3d9mtl_Direct3DCreate9) mtlr_init();   // Metal backend: map the guest window into Metal before boot
    // Sonic Lost World binds sprint (run) to Right Ctrl on the keyboard; Mac keyboards have none, so Shift is Right
    // Ctrl by default (RT_SHIFT_AS_RCTRL=0 in the environment turns this off)
#ifdef __APPLE__
    setenv("RT_SHIFT_AS_RCTRL", "1", 0);
#endif
    // RT_TARGET_FPS (frame-rate unlock) also sets the display pacing rate unless RT_METAL_PACE is given
    if (getenv("RT_TARGET_FPS") && !getenv("RT_METAL_PACE")) setenv("RT_METAL_PACE", getenv("RT_TARGET_FPS"), 1);
#ifdef __ANDROID__
    {   // no app bundle: the image is the game's own slw.exe (the same file as orig.exe)
        static char img[1200]; snprintf(img, sizeof img, "%s/slw.exe", rt_game_dir);
        rt_init(img);
    }
#else
    rt_init(NULL);
#endif
    rt_run();
    return 0;
}
