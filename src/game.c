// Sonic Lost World — game.c: runtime settings, then boot the recompiled guest.
#include "rt32.h"
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <errno.h>
#include <unistd.h>

// rt32.h doesn't declare the boot entry points (they live in rt32.c); declare them here.
void rt_init(const char *image_path);
void rt_run(void);
void mtlr_init(void);
void *d3d9mtl_Direct3DCreate9(unsigned) __attribute__((weak));   // present in D3D9_BACKEND=metal builds

int main(int argc, char **argv) {
    (void)argc; (void)argv;

    rt_game.name = "Sonic Lost World";
    rt_game.exe  = "slw.exe";
    rt_game.win_dir  = "C:\\Games\\Sonic Lost World";
    rt_game.docs_dir = "C:\\Users\\Player\\Documents";
    rt_game.image = "orig.exe";
    rt_game.steam_app_id = 329440;   // Sonic Lost World

    // Host-side locations: the game data folder, and the save/data folder.
    const char *gd = getenv("RT_GAME_DIR");
    if (!gd || !*gd) gd = "/Volumes/1TB TG/SteamLibrary/steamapps/common/Sonic Lost World";
    snprintf(rt_game_dir, sizeof rt_game_dir, "%s", gd);
    if (chdir(rt_game_dir) != 0) rt_log("[game] warning: chdir to %s failed: %s", rt_game_dir, strerror(errno));

    const char *dd = getenv("RT_DATA_DIR");
    if (!dd || !*dd) dd = "/Users/piestudios/Documents/deepseek-harness/default-workspace/slw-save";
    snprintf(rt_data_dir, sizeof rt_data_dir, "%s", dd);

    rt_verbose = getenv("RT_VERBOSE") != NULL;

    rt_log_to_file("SonicLostWorld");
    // [claude] test runs: when slw-recomp/claude-runs/ exists, also send the log there so it can be read without
    // access to ~/Library/Logs. Delete the folder to turn this off.
    {
        const char *cr = "/Users/piestudios/Documents/deepseek-harness/default-workspace/slw-recomp/claude-runs";
        if (access(cr, W_OK) == 0) {
            char lp[1100]; snprintf(lp, sizeof lp, "%s/game.log", cr);
            if (freopen(lp, "w", stderr)) setvbuf(stderr, NULL, _IONBF, 0);
            // claude-runs/env: KEY=VALUE lines applied before boot, so test switches (DXVK_CONFIG, RT_*) can change
            // between runs without a rebuild. '#' starts a comment.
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
    rt_verbose = getenv("RT_VERBOSE") != NULL;   // again: claude-runs/env may have set it
    if (d3d9mtl_Direct3DCreate9) mtlr_init();   // Metal backend: map the guest window into Metal before boot
    // Sonic Lost World binds sprint (run) to Right Ctrl on the keyboard; Mac keyboards have none, so Shift is Right
    // Ctrl by default (RT_SHIFT_AS_RCTRL=0 in the environment turns this off)
    setenv("RT_SHIFT_AS_RCTRL", "1", 0);
    // RT_TARGET_FPS (frame-rate unlock) also sets the display pacing rate unless RT_METAL_PACE is given
    if (getenv("RT_TARGET_FPS") && !getenv("RT_METAL_PACE")) setenv("RT_METAL_PACE", getenv("RT_TARGET_FPS"), 1);
    rt_init(NULL);
    rt_run();
    return 0;
}
