// OpenHex on macOS: where Sonic Lost World's files are, and where saves and settings go.
//   game files: the folder Steam passes (NightSight Recomp, `nsr.py add --pass-paths`: app <exe> <game folder>),
//   else $RT_GAME_DIR, else the folder remembered in <data>/gamedir.cfg, else the game's folder in one of Steam's
//   libraries (libraryfolders.vdf), else the player picks it (a folder dialog); a picked or found folder is remembered.
//   saves and settings: $RT_DATA_DIR, else ~/Library/Application Support/OpenHex.
#if defined(__APPLE__)
#include <TargetConditionals.h>
#endif
#if defined(__APPLE__) && !TARGET_OS_IPHONE
#include "rt32.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

static int is_game_dir(const char *d) {
    char p[1200]; snprintf(p, sizeof p, "%s/disk/sonic2013_0.cpk", d);
    return d && *d && access(p, R_OK) == 0;
}
static int use(const char *d, const char *how) {
    if (!is_game_dir(d)) return 0;
    snprintf(rt_game_dir, sizeof rt_game_dir, "%s", d);
    size_t n = strlen(rt_game_dir); while (n > 1 && rt_game_dir[n - 1] == '/') rt_game_dir[--n] = 0;
    fprintf(stderr, "[game] game files (%s): %s\n", how, rt_game_dir);
    return 1;
}
static void remember(void) {
    char p[1200]; snprintf(p, sizeof p, "%s/gamedir.cfg", rt_data_dir);
    FILE *f = fopen(p, "w"); if (f) { fprintf(f, "%s\n", rt_game_dir); fclose(f); }
}
static int remembered(void) {
    char p[1200], d[1024] = ""; snprintf(p, sizeof p, "%s/gamedir.cfg", rt_data_dir);
    FILE *f = fopen(p, "r"); if (!f) return 0;
    if (!fgets(d, sizeof d, f)) d[0] = 0;
    fclose(f); d[strcspn(d, "\r\n")] = 0;
    return use(d, "remembered");
}
// Steam's libraries: "path" lines of steamapps/libraryfolders.vdf, plus Steam's own folder
static int steam_libraries(const char *home) {
    char steam[1100], p[1200], line[2048];
    snprintf(steam, sizeof steam, "%s/Library/Application Support/Steam", home);
    snprintf(p, sizeof p, "%s/steamapps/common/Sonic Lost World", steam);
    if (use(p, "Steam")) return 1;
    snprintf(p, sizeof p, "%s/steamapps/libraryfolders.vdf", steam);
    FILE *f = fopen(p, "r"); if (!f) return 0;
    int found = 0;
    while (!found && fgets(line, sizeof line, f)) {
        char *k = strstr(line, "\"path\""); if (!k) continue;
        char *a = strchr(k + 6, '"'); if (!a) continue;
        char *b = strchr(a + 1, '"'); if (!b) continue;
        *b = 0;
        char lib[1200]; size_t j = 0;
        for (char *s = a + 1; *s && j + 1 < sizeof lib; s++) { if (s[0] == '\\' && s[1] == '\\') s++; lib[j++] = *s; }   // VDF escapes
        lib[j] = 0;
        snprintf(p, sizeof p, "%s/steamapps/common/Sonic Lost World", lib);
        found = use(p, "Steam library");
    }
    fclose(f);
    return found;
}
// the player picks the folder (AppleScript's folder dialog: no AppKit needed here)
static int pick(void) {
    for (int tries = 0; tries < 3; tries++) {
        FILE *f = popen("/usr/bin/osascript -e 'POSIX path of (choose folder with prompt "
                        "\"Where is Sonic Lost World? Choose the game folder from your PC or Steam install "
                        "(the one with disk and slw.exe in it).\")' 2>/dev/null", "r");
        if (!f) return 0;
        char d[1024] = ""; if (!fgets(d, sizeof d, f)) d[0] = 0;
        int rc = pclose(f); d[strcspn(d, "\r\n")] = 0;
        if (rc != 0 || !d[0]) return 0;   // cancelled
        if (use(d, "picked")) return 1;
        system("/usr/bin/osascript -e 'display alert \"That folder doesn’t have Sonic Lost World’s files\" message "
               "\"Choose the folder that holds the disk folder and slw.exe.\"' >/dev/null 2>&1");
    }
    return 0;
}

// Steam Cloud syncs *.sdat in the game's folder when the game quits. On a drive that can't store macOS's file attributes
// (exFAT: most external drives) macOS keeps them in a second file, "._<save>.sdat", which matches too, and Steam, which
// has room for one save, can upload that one and drop the real save from the cloud. So those go, at start and at exit.
// (Only macOS's own: "._" names that begin with AppleDouble's signature.)
#include <dirent.h>
static void drop_save_sidecars(void) {
    DIR *d = opendir(rt_game_dir); if (!d) return;
    for (struct dirent *e; (e = readdir(d));) {
        size_t n = strlen(e->d_name); if (n < 8 || strncmp(e->d_name, "._", 2) || strcmp(e->d_name + n - 5, ".sdat")) continue;
        char p[1400]; snprintf(p, sizeof p, "%s/%s", rt_game_dir, e->d_name);
        unsigned char m[4] = {0}; FILE *f = fopen(p, "rb"); if (!f) continue;
        size_t got = fread(m, 1, 4, f); fclose(f);
        if (got == 4 && !memcmp(m, "\x00\x05\x16\x07", 4)) fprintf(stderr, "[game] %s: %s\n", e->d_name, unlink(p) ? "could not be removed" : "removed (macOS attributes; not for Steam Cloud)");
    }
    closedir(d);
}
void rt_game_exit(void) { drop_save_sidecars(); }   // (ExitProcess: kernel32.c)

int slw_mac_paths(int argc, char **argv) {
    const char *home = getenv("HOME"); if (!home) home = "/tmp";
    const char *dd = getenv("RT_DATA_DIR");
    if (dd && *dd) snprintf(rt_data_dir, sizeof rt_data_dir, "%s", dd);
    else snprintf(rt_data_dir, sizeof rt_data_dir, "%s/Library/Application Support/OpenHex", home);
    mkdir(rt_data_dir, 0755);

    int ok = (argc > 2 && use(argv[2], "from Steam")) || use(getenv("RT_GAME_DIR"), "RT_GAME_DIR") || remembered();
    if (!ok && (steam_libraries(home) || pick())) { ok = 1; remember(); }
    if (!ok) {
        system("/usr/bin/osascript -e 'display alert \"OpenHex needs Sonic Lost World’s files\" message "
               "\"Install Sonic Lost World with Steam, or copy its folder from a PC, then open OpenHex again.\"' >/dev/null 2>&1");
        return 0;
    }
    drop_save_sidecars(); atexit(drop_save_sidecars);
    return 1;
}
#endif

#if defined(__APPLE__) && TARGET_OS_IPHONE
void rt_game_exit(void) {}   // (ExitProcess: kernel32.c; nothing to do here)
#endif
