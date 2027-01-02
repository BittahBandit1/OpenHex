// OpenHex on Android: where Sonic Lost World's files are, and where saves go.
//   the game's files (copied from the PC install: disk, movie, slw.exe ...): /sdcard/OpenHex/Game, or "Game" in the
//   app's external files folder (/sdcard/Android/data/io.github.bittahbandit1.openhex/files). Reading files the app
//   didn't create takes "All files access" (the setup screen asks for it). A download by the setup screen is in the app's
//   own storage. Saves, settings and the log: the app's
//   external files folder. RT_GAME_DIR / RT_DATA_DIR override.
//   Test runs: when <files>/env exists, game.c's RT_DEV_DIR handling reads it (KEY=VALUE lines) and logs to <files>/game.log.
#ifdef __ANDROID__
#include "rt32.h"
#include <SDL3/SDL.h>
#include <SDL3/SDL_system.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

static char files[1024];
static const char *files_dir(void) {
    if (!files[0]) {
        const char *p = SDL_GetAndroidExternalStoragePath();
        snprintf(files, sizeof files, "%s", p && *p ? p : "/sdcard/Android/data/io.github.bittahbandit1.openhex/files");
        mkdir(files, 0755);
    }
    return files;
}
// before anything else: test-run switches (see game.c)
void slw_android_early(void) {
    char p[1100]; snprintf(p, sizeof p, "%s/env", files_dir());
    if (access(p, R_OK) == 0) { setenv("RT_DEV_DIR", files_dir(), 0); return; }
    // the log goes where people can get at it: Documents/OpenHex/Logs/game.log (the run before: game.prev.log)
    static const char *dirs[] = {"/sdcard/Documents/OpenHex", "/sdcard/Documents/OpenHex/Logs"};
    for (int i = 0; i < 2; i++) mkdir(dirs[i], 0775);
    char l[1200], o[1200];
    for (int i = 0; i < 2; i++) {
        snprintf(l, sizeof l, "%s/game.log", i ? files_dir() : dirs[1]); snprintf(o, sizeof o, "%s/game.prev.log", i ? files_dir() : dirs[1]);
        rename(l, o);
        if (freopen(l, "w", stderr)) { setvbuf(stderr, NULL, _IONBF, 0); setenv("RT_LOG_STDERR", "1", 0); break; }
    }
}
int slw_android_paths(void) {
    const char *dd = getenv("RT_DATA_DIR");
    snprintf(rt_data_dir, sizeof rt_data_dir, "%s", dd && *dd ? dd : files_dir());
    mkdir(rt_data_dir, 0755);
    const char *gd = getenv("RT_GAME_DIR");
    char p[1200], mine[1100], built[1100] = "";
    snprintf(mine, sizeof mine, "%s/Game", files_dir());
    {   // the folder the builder built from (BuilderActivity: files/gamedir.cfg, in the app's internal files)
        const char *in = SDL_GetAndroidInternalStoragePath();
        snprintf(p, sizeof p, "%s/gamedir.cfg", in ? in : "");
        FILE *f = fopen(p, "r");
        if (f) { if (fgets(built, sizeof built, f)) built[strcspn(built, "\r\n")] = 0; fclose(f); }
    }
    {   // the Steam account the saves belong to (Cloud.java), after the first sync with Steam Cloud
        const char *in = SDL_GetAndroidInternalStoragePath(); char id[32] = "";
        snprintf(p, sizeof p, "%s/steamid.cfg", in ? in : "");
        FILE *f = fopen(p, "r");
        if (f) { if (fgets(id, sizeof id, f)) id[strcspn(id, "\r\n")] = 0; fclose(f); }
        if (strlen(id) == 17) setenv("RT_STEAM_ID", id, 0);
    }
    const char *cands[] = {gd && *gd ? gd : NULL, built[0] ? built : NULL, "/sdcard/OpenHex/Game", mine};
    rt_game_dir[0] = 0;
    for (int i = 0; i < 4 && !rt_game_dir[0]; i++) {
        if (!cands[i]) continue;
        snprintf(p, sizeof p, "%s/disk/sonic2013_0.cpk", cands[i]);
        if (access(p, R_OK) == 0) snprintf(rt_game_dir, sizeof rt_game_dir, "%s", cands[i]);
        else rt_log("[game] no game files in %s", cands[i]);
    }
    if (!rt_game_dir[0]) {
        snprintf(rt_game_dir, sizeof rt_game_dir, "%s", gd && *gd ? gd : "/sdcard/OpenHex/Game");
        mkdir("/sdcard/OpenHex", 0775); mkdir(rt_game_dir, 0775);
        char msg[1600];
        snprintf(msg, sizeof msg, "Copy everything inside your PC's \"Sonic Lost World\" folder (disk, movie, slw.exe and the rest) "
                 "into this folder on the phone, allow OpenHex \"All files access\" when asked, then open OpenHex again:\n\n%s", rt_game_dir);
        SDL_ShowSimpleMessageBox(SDL_MESSAGEBOX_INFORMATION, "Game files needed", msg, NULL);
        return 0;
    }
    snprintf(p, sizeof p, "%s/display.cfg", rt_data_dir);
    int fresh = access(p, F_OK) != 0;
    if (!fresh) {   // what first launches wrote before (16:9 with black bars at the sides), untouched by the player
        char t[64] = ""; FILE *f = fopen(p, "r"); if (f) { t[fread(t, 1, sizeof t - 1, f)] = 0; fclose(f); }
        fresh = !strcmp(t, "resolution=1280x720\n");
    }
    if (fresh) {   // first launch: 720 lines in the screen's own shape (the whole screen, no bars), scaled up to it, with the
                   // 3D scene at 65% of that: what an Adreno 710 draws at 55-60 fps (the game's Options menu changes it)
        FILE *f = fopen(p, "w"); if (f) { fputs("resolution=720p\nrender_scale=0.65\n", f); fclose(f); }
    }
    return 1;
}
#endif
