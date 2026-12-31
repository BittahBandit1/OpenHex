package io.github.bittahbandit1.openhex;

import android.content.Context;
import android.os.Environment;
import android.os.StatFs;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Where things are: the game's files, and the code built from its program. */
final class Files {
    static final String EXE = "slw.exe", DATA = "disk/sonic2013_0.cpk";
    /** The release this project is written against: the Steam version's slw.exe, 2.0.0. Steam delivers it without copy protection. */
    static final String EXE_SHA = "ffc358474f10a6c15df6b17fe5de4eaf91c3c7dd379122cf610b023754020670";
    static final long GAME_SIZE = 8_000_000_000L, BUILD_SIZE = 1_800_000_000L;
    final Context c; final File root;

    Files(Context c) { this.c = c; root = c.getFilesDir(); }

    /** Every place that can hold a download: the app's own storage first, then its folder on shared storage and the SD card. */
    List<File> places() {
        List<File> l = new ArrayList<>(); l.add(new File(root, "download"));
        for (File f : c.getExternalFilesDirs(null)) if (f != null) l.add(new File(f, "Game"));
        return l;
    }
    /** Copies people put on the device themselves (readable with "All files access" only). */
    private static List<File> own() {
        List<File> l = new ArrayList<>(); if (!Environment.isExternalStorageManager()) return l;
        File sd = Environment.getExternalStorageDirectory(); l.add(new File(sd, "OpenHex/Game"));
        for (String d : new String[]{"", "OpenHex/", "Download/", "Documents/", "Games/"}) l.add(new File(sd, d + "Sonic Lost World"));
        return l;
    }
    static boolean complete(File game) { return new File(game, EXE).length() > 1_000_000 && new File(game, DATA).length() > 1_000_000 && !new File(game, ".incomplete").exists(); }
    static boolean started(File game) { return new File(game, ".incomplete").exists(); }
    /** The game: a finished download first, else a copy of the person's own. */
    File game() { for (File f : places()) if (complete(f)) return f; for (File f : own()) if (complete(f)) return f; return null; }
    File unfinished() { for (File f : places()) if (started(f)) return f; return null; }
    /** Tells the game (src/android_paths.c) which folder to read. */
    void choose(File game) throws IOException { write(new File(root, "gamedir.cfg"), game.getPath()); }

    File tools() { return new File(root, "toolchain"); }
    File library() { return new File(root, "game/libmain.so"); }
    File bundled() { return new File(c.getApplicationInfo().nativeLibraryDir, "libmain.so"); }   // a development APK carries it

    /** Changes whenever what the build makes would change (tools/android_toolchain.sh writes it). */
    String kitVersion() { try (InputStream in = c.getAssets().open("kit-version")) { return text(in); } catch (IOException e) { return "none"; } }
    String stamp() { return kitVersion() + " " + EXE_SHA; }
    /** The code was built, and by this version of the build tools. */
    boolean built() { return bundled().exists() || library().exists() && stamp().equals(read(new File(root, "game/build.stamp"))); }
    boolean ready() { return game() != null && built(); }

    // the picture settings (display.cfg, read by the game when it starts): lines of the picture, and how much of them the 3D scene gets
    private File display() { File f = c.getExternalFilesDir(null); return new File(f == null ? root : f, "display.cfg"); }
    static final String[] PICTURE = {"Fast", "Balanced", "Sharp"}; private static final String[] SCALE = {"0.65", "0.8", "1"};
    int picture() {
        String s = read(display()); if (s == null || s.equals("resolution=1280x720")) return 0;   // (that is what first starts of older versions wrote)
        for (int i = 0; i < SCALE.length; i++) if (s.contains("render_scale=" + SCALE[i])) return i;
        return 2;
    }
    void picture(int i) { try { write(display(), "resolution=720p\nrender_scale=" + SCALE[i] + "\n"); } catch (IOException e) { Journal.w("picture setting", e); } }

    static long free(File f) { while (f != null && !f.exists()) f = f.getParentFile(); return f == null ? 0 : new StatFs(f.getPath()).getAvailableBytes(); }
    /** Space the files in a folder really take, so files that are still being filled count only what is there. */
    static long used(File f) {
        File[] l = f.listFiles();
        if (l == null) { try { return android.system.Os.lstat(f.getPath()).st_blocks * 512; } catch (Exception e) { return 0; } }
        long n = 0; for (File x : l) n += used(x); return n;
    }
    static void delete(File f) { File[] l = f.listFiles(); if (l != null) for (File x : l) delete(x); f.delete(); }
    static String text(InputStream in) throws IOException { return new String(in.readAllBytes(), StandardCharsets.UTF_8).trim(); }
    static String read(File f) { try (InputStream in = new FileInputStream(f)) { return text(in); } catch (IOException e) { return null; } }
    static void write(File f, String s) throws IOException { f.getParentFile().mkdirs(); try (OutputStream o = new FileOutputStream(f)) { o.write(s.getBytes(StandardCharsets.UTF_8)); } }
    static String gb(long n) { return String.format(Locale.US, "%.1f GB", n / 1e9); }
    static String sha256(File f) throws Exception {
        MessageDigest d = MessageDigest.getInstance("SHA-256"); byte[] b = new byte[1 << 20];
        try (InputStream in = new FileInputStream(f)) { for (int n; (n = in.read(b)) > 0; ) d.update(b, 0, n); }
        StringBuilder s = new StringBuilder(); for (byte x : d.digest()) s.append(String.format("%02x", x)); return s.toString();
    }
}
