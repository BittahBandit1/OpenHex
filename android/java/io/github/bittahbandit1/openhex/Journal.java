package io.github.bittahbandit1.openhex;

import android.app.ActivityManager;
import android.content.Context;
import android.os.*;
import android.util.Log;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** The setup's log: in Android's own log and in Documents/OpenHex/Logs/setup.log, where people can get at it. No account names or sign-in data. */
final class Journal {
    static final File FOLDER = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "OpenHex");
    private static File file;

    /** A file from an earlier installation belongs to that one and cannot be written: take the next name. */
    private static File open() {
        if (file != null) return file;
        File logs = new File(FOLDER, "Logs"); logs.mkdirs();
        for (int i = 1; i < 10; i++) {
            File f = new File(logs, i == 1 ? "setup.log" : "setup-" + i + ".log");
            if (f.length() > 2_000_000) f.delete();
            try (FileWriter w = new FileWriter(f, true)) { return file = f; } catch (IOException e) { /* the next one */ }
        }
        return null;
    }
    static synchronized void start(Context c) {
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo(); c.getSystemService(ActivityManager.class).getMemoryInfo(m); String version = "?";
        try { version = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName; } catch (Exception ignored) { }
        add('I', "---- OpenHex " + version + " on " + Build.MANUFACTURER + " " + Build.MODEL + " (" + Build.SOC_MODEL + "), Android " + Build.VERSION.RELEASE + ", " + Files.gb(m.totalMem) + " memory, " + Files.gb(Files.free(c.getFilesDir())) + " free", null);
        File about = new File(FOLDER, "About this folder.txt");
        if (!about.exists()) try (FileWriter w = new FileWriter(about)) {
            w.write("Logs: what the game and the setup did. When something goes wrong, send game.log (the last run), game.prev.log (the run before) and setup.log.\n");
        } catch (IOException ignored) { }
    }
    static void i(String s) { add('I', s, null); }
    static void w(String s, Throwable t) { add('W', s, t); }
    private static synchronized void add(char level, String s, Throwable t) {
        if (level == 'I') Log.i("OpenHexSetup", s); else Log.w("OpenHexSetup", s, t);
        File f = open(); if (f == null) return;
        try (PrintWriter w = new PrintWriter(new FileWriter(f, true))) { w.println(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss ", Locale.US).format(new Date()) + level + " " + s); if (t != null) t.printStackTrace(w); } catch (IOException ignored) { }
    }
}
