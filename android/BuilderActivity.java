// OpenHex's builder: the Android counterpart of the macOS installer. Nothing from Sonic Lost World ships in this app:
// it finds the player's copy of the game (the Steam release's files, copied to the phone), checks slw.exe is the
// supported release, translates its code with the framework's translator and compiles it into the game library
// (files/game/libmain.so) right here, with the toolchain in assets/toolchain.zip (tools/android_toolchain.sh). Then it
// starts the game. Once built, opening the app goes straight to the game until the app is updated.
package io.github.bittahbandit1.openhex;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

public class BuilderActivity extends Activity {
    // the release this project is written against: the Steam build of slw.exe (version 2.0.0, no DRM wrapper)
    static final String SHA_SLW = "ffc358474f10a6c15df6b17fe5de4eaf91c3c7dd379122cf610b023754020670";
    static final String GAME_FOLDER = "Sonic Lost World";

    final Handler ui = new Handler(Looper.getMainLooper());
    TextView status, log; EditText folder; ProgressBar bar; Button build, play, access;
    ScrollView logScroll;
    volatile boolean building;

    // ---------------- screen ----------------
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        boolean ask = getIntent().getBooleanExtra("builder", false);
        if (!ask && isBuilt()) { startGame(); return; }
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(Color.rgb(18, 20, 28));
        TextView title = text("OpenHex", 26, true);
        TextView sub = text("Builds Sonic Lost World for this phone from your own copy of the game (the Steam release). "
            + "Copy the game's folder (slw.exe, disk, movie and the rest) to the phone first.", 14, false);
        sub.setTextColor(Color.rgb(170, 176, 190));
        root.addView(title); root.addView(sub);
        root.addView(text("Game folder", 14, true), margins(0, dp(16), 0, 0));
        folder = new EditText(this);
        folder.setTextColor(Color.WHITE); folder.setSingleLine(true); folder.setTextSize(14);
        folder.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        root.addView(folder);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        access = button("Allow file access", v -> askAccess());
        build = button("Build", v -> startBuild());
        play = button("Play", v -> startGame());
        row.addView(access); row.addView(build); row.addView(play);
        root.addView(row, margins(0, dp(8), 0, 0));
        status = text("", 15, true);
        root.addView(status, margins(0, dp(12), 0, 0));
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        root.addView(bar);
        log = text("", 11, false);
        log.setTypeface(Typeface.MONOSPACE);
        log.setTextColor(Color.rgb(150, 200, 150));
        logScroll = new ScrollView(this);
        logScroll.addView(log);
        root.addView(logScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
        refresh();
    }

    @Override
    protected void onResume() { super.onResume(); if (status != null && !building) refresh(); }

    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
    TextView text(String s, int size, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(Color.WHITE);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    Button button(String s, View.OnClickListener l) { Button b = new Button(this); b.setText(s); b.setOnClickListener(l); b.setAllCaps(false); return b; }
    LinearLayout.LayoutParams margins(int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(l, t, r, b); return p;
    }

    boolean hasAccess() { return Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager(); }
    void askAccess() {
        try { startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName()))); }
        catch (Exception e) { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
    }

    void refresh() {
        boolean acc = hasAccess();
        access.setVisibility(acc ? View.GONE : View.VISIBLE);
        if (folder.getText().length() == 0 && acc) { String f = findGame(); if (f != null) folder.setText(f); }
        boolean built = isBuilt();
        play.setVisibility(built ? View.VISIBLE : View.GONE);
        build.setText(built ? "Rebuild" : "Build");
        build.setEnabled(acc && !building);
        if (!acc) setStatus("OpenHex needs \"All files access\" to read the game's files. Tap Allow file access.");
        else if (folder.getText().length() == 0) setStatus("Sonic Lost World's folder was not found. Copy it to the phone (e.g. to "
            + "Internal storage/OpenHex/Game) and enter its path above.");
        else if (built) setStatus("Ready to play.");
        else setStatus("Ready to build (about 15 minutes; keep OpenHex open and the phone charging).");
    }
    void setStatus(String s) { ui.post(() -> status.setText(s)); }
    void progress(double f) { ui.post(() -> bar.setProgress((int)(f * 1000))); }
    final StringBuilder logText = new StringBuilder();
    void logLine(String s) {
        ui.post(() -> {
            logText.append(s).append('\n');
            if (logText.length() > 20000) logText.delete(0, logText.length() - 16000);
            log.setText(logText);
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        });
    }

    // the game folder: where the guide says to put it, else a "Sonic Lost World" or "Game" folder near the top of storage
    String findGame() {
        File sd = Environment.getExternalStorageDirectory();
        List<File> c = new ArrayList<>(Arrays.asList(new File(sd, "OpenHex/Game"), new File(sd, "OpenHex/" + GAME_FOLDER), new File(sd, GAME_FOLDER)));
        for (String d : new String[] {"Download", "Documents", "Games", "OpenHex"}) {
            c.add(new File(sd, d + "/" + GAME_FOLDER));
            File[] sub = new File(sd, d).listFiles();
            if (sub != null) for (File s : sub) if (s.isDirectory()) c.add(s);
        }
        for (File f : c) if (new File(f, "slw.exe").isFile() && new File(f, "disk/sonic2013_0.cpk").isFile()) return f.getAbsolutePath();
        return null;
    }

    // built for this version of the app?
    File stampFile() { return new File(getFilesDir(), "game/build.stamp"); }
    String stamp() {
        try { return "v" + getPackageManager().getPackageInfo(getPackageName(), 0).getLongVersionCode() + " " + SHA_SLW; }
        catch (Exception e) { return "?"; }
    }
    boolean isBuilt() { return OpenHexActivity.devBuild(this) || (OpenHexActivity.gameLibrary(this).isFile() && stamp().equals(read(stampFile()))); }
    static String read(File f) {
        try (FileInputStream in = new FileInputStream(f)) { byte[] b = new byte[(int)f.length()]; int n = in.read(b); return new String(b, 0, Math.max(n, 0)).trim(); }
        catch (IOException e) { return ""; }
    }
    static void write(File f, String s) throws IOException { f.getParentFile().mkdirs(); try (FileOutputStream o = new FileOutputStream(f)) { o.write(s.getBytes()); } }

    void startGame() {
        startActivity(new Intent(this, OpenHexActivity.class));
        finish();
    }

    // ---------------- the build ----------------
    void startBuild() {
        if (building) return;
        building = true;
        build.setEnabled(false); play.setVisibility(View.GONE); folder.setEnabled(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        String game = folder.getText().toString().trim();
        new Thread(() -> {
            boolean ok = false;
            try { ok = runBuild(new File(game)); }
            catch (Exception e) { logLine("error: " + e.getMessage()); setStatus("The build failed: " + e.getMessage()); }
            final boolean done = ok;
            ui.post(() -> {
                building = false; folder.setEnabled(true);
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                build.setEnabled(true); build.setText(done ? "Rebuild" : "Build");
                play.setVisibility(done ? View.VISIBLE : View.GONE);
            });
        }, "openhex-build").start();
    }

    static class Fail extends Exception { Fail(String s) { super(s); } }

    boolean runBuild(File game) throws Exception {
        long t0 = System.currentTimeMillis();
        // 1. the game
        setStatus("[1/5] Checking your copy of the game"); progress(0);
        File exe = new File(game, "slw.exe");
        if (!exe.isFile()) throw new Fail("slw.exe was not found in " + game);
        if (!new File(game, "disk/sonic2013_0.cpk").isFile()) throw new Fail("the game's data (disk/sonic2013_0.cpk) was not found in " + game);
        String sha = sha256(exe);
        if (!sha.equals(SHA_SLW)) throw new Fail("slw.exe is not from the supported Steam release (SHA-256 " + sha + "). Make sure the game is fully updated and not modified.");
        logLine("slw.exe: the Steam release (2.0.0)");
        if (!new File(game, "movie").isDirectory()) logLine("note: no movie folder: cutscenes won't play");
        write(new File(getFilesDir(), "gamedir.cfg"), game.getAbsolutePath());

        // 2. the toolchain
        File tc = new File(getFilesDir(), "toolchain");
        String tcStamp = stamp();
        if (!tcStamp.equals(read(new File(tc, ".stamp")))) {
            setStatus("[2/5] Unpacking the build tools");
            deleteTree(tc);
            unzipAsset("toolchain.zip", tc);
            write(new File(tc, ".stamp"), tcStamp);
        }
        File work = new File(tc, "work"), gen = new File(work, "gen");
        String nlib = getApplicationInfo().nativeLibraryDir;

        // 3. translate
        setStatus("[3/5] Translating the game's code (about 3 minutes)"); progress(0.05);
        deleteTree(gen);
        int jobs = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));
        run(work, nlib + "/libpython_exe.so", "tools/translate_android.py", "tools", exe.getAbsolutePath(), "gen", "--starts", "starts.txt", "--jobs", "" + jobs);
        run(work, nlib + "/libpython_exe.so", "reapply_fixes.py");

        // 4. compile
        File[] srcs = gen.listFiles((d, n) -> n.endsWith(".c"));
        if (srcs == null || srcs.length < 100) throw new Fail("the translator made no code");
        Arrays.sort(srcs);
        setStatus("[4/5] Compiling (" + srcs.length + " files, about 10 minutes)");
        File objs = new File(tc, "obj"); deleteTree(objs); objs.mkdirs();
        int cj = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 2));
        ExecutorService pool = Executors.newFixedThreadPool(cj);
        AtomicInteger done = new AtomicInteger();
        List<Future<?>> fs = new ArrayList<>();
        for (File src : srcs) {
            fs.add(pool.submit(() -> {
                File o = new File(objs, src.getName().replace(".c", ".o"));
                run(work, nlib + "/libclang_exe.so", "--target=aarch64-linux-android29", "--sysroot=" + tc.getAbsolutePath(),
                    "-resource-dir", new File(tc, "usr/lib/clang/21").getAbsolutePath(), "-O2", "-g0", "-fPIC", "-fno-strict-aliasing", "-w",
                    "-DGUEST_BASE=0x4000000000ull", "-Iruntime", "-c", src.getAbsolutePath(), "-o", o.getAbsolutePath());
                int n = done.incrementAndGet();
                progress(0.2 + 0.75 * n / srcs.length);
                setStatus("[4/5] Compiling: " + n + " of " + srcs.length);
                return null;
            }));
        }
        pool.shutdown();
        try { for (Future<?> f : fs) f.get(); }
        catch (java.util.concurrent.ExecutionException e) { pool.shutdownNow(); Throwable c = e.getCause(); throw c instanceof Exception ? (Exception)c : e; }

        // 5. link
        setStatus("[5/5] Linking the game"); progress(0.96);
        File link = new File(tc, "link"), out = new File(getFilesDir(), "game/libmain.so.new");
        out.getParentFile().mkdirs();
        List<String> a = new ArrayList<>(Arrays.asList(nlib + "/liblld_exe.so", "-flavor", "gnu", "-EL", "--fix-cortex-a53-843419",
            "-z", "now", "-z", "relro", "-z", "max-page-size=16384", "--hash-style=gnu", "--eh-frame-hdr", "-m", "aarch64linux",
            "-shared", "-soname", "libmain.so", "--no-undefined", "-Bsymbolic", "-o", out.getAbsolutePath(),
            new File(link, "crtbegin_so.o").getAbsolutePath()));
        File[] os = objs.listFiles(); Arrays.sort(os);
        for (File o : os) a.add(o.getAbsolutePath());
        a.add("--whole-archive"); a.add(new File(link, "libopenhex_rt.a").getAbsolutePath()); a.add("--no-whole-archive");   // (SDL_main and all)
        for (String l : new String[] {"libavformat.a", "libavcodec.a", "libswscale.a", "libswresample.a", "libavutil.a",
                                      "libdxbc_spv.a", "libc++_static.a", "libc++abi.a"})
            a.add(new File(link, l).getAbsolutePath());
        a.addAll(Arrays.asList(nlib + "/libSDL3.so", new File(link, "libandroid.so").getAbsolutePath(), new File(link, "liblog.so").getAbsolutePath(),
            new File(link, "libm.so").getAbsolutePath(), new File(link, "libdl.so").getAbsolutePath(),
            new File(link, "libclang_rt.builtins-aarch64-android.a").getAbsolutePath(), new File(link, "libunwind.a").getAbsolutePath(),
            new File(link, "libc.so").getAbsolutePath(), new File(link, "crtend_so.o").getAbsolutePath()));
        run(work, a.toArray(new String[0]));
        File lib = new File(getFilesDir(), "game/libmain.so");
        if (!out.renameTo(lib)) throw new Fail("couldn't put the game library in place");
        write(stampFile(), stamp());
        deleteTree(gen); deleteTree(objs);   // (hundreds of MB)
        progress(1);
        long s = (System.currentTimeMillis() - t0) / 1000;
        logLine("built in " + s / 60 + " min " + s % 60 + " s");
        setStatus("Done. Tap Play.");
        return true;
    }

    // a program from the app's native library folder (the only place Android lets an app run programs from), with the
    // toolchain's libraries and Python's home
    void run(File dir, String... cmd) throws Exception {
        File tc = new File(getFilesDir(), "toolchain");
        ProcessBuilder pb = new ProcessBuilder(cmd).directory(dir).redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        env.put("LD_LIBRARY_PATH", new File(tc, "usr/lib").getAbsolutePath());
        env.put("PYTHONHOME", new File(tc, "usr").getAbsolutePath());
        env.put("PYTHONDONTWRITEBYTECODE", "1");
        env.put("HOME", getFilesDir().getAbsolutePath());
        env.put("TMPDIR", getCacheDir().getAbsolutePath());
        Process p = pb.start();
        StringBuilder tail = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = r.readLine()) != null) {
                boolean quiet = line.startsWith("  worker ");   // the translator's per-chunk progress
                if (!quiet) logLine(line);
                tail.append(line).append('\n');
                if (tail.length() > 4000) tail.delete(0, tail.length() - 3000);
            }
        }
        int rc = p.waitFor();
        if (rc != 0) {
            String name = new File(cmd[0]).getName().replace("lib", "").replace("_exe.so", "");
            throw new Fail(name + " failed (exit " + rc + "): " + lastLines(tail.toString(), 3));
        }
    }
    static String lastLines(String s, int n) {
        String[] l = s.trim().split("\n");
        return String.join(" | ", Arrays.copyOfRange(l, Math.max(0, l.length - n), l.length));
    }

    void unzipAsset(String name, File to) throws IOException {
        int n = 0;
        byte[] buf = new byte[1 << 16];
        try (InputStream in = getAssets().open(name); ZipInputStream z = new ZipInputStream(new java.io.BufferedInputStream(in, 1 << 16))) {
            ZipEntry e;
            while ((e = z.getNextEntry()) != null) {
                File f = new File(to, e.getName());
                if (!f.getCanonicalPath().startsWith(to.getCanonicalPath())) continue;
                if (e.isDirectory()) { f.mkdirs(); continue; }
                f.getParentFile().mkdirs();
                try (OutputStream o = new FileOutputStream(f)) { int k; while ((k = z.read(buf)) > 0) o.write(buf, 0, k); }
                if (++n % 200 == 0) logLine("  unpacked " + n + " files");
            }
        }
        logLine("unpacked the build tools (" + n + " files)");
    }
    static void deleteTree(File f) {
        File[] l = f.listFiles();
        if (l != null) for (File c : l) deleteTree(c);
        f.delete();
    }
    static String sha256(File f) throws Exception {
        MessageDigest d = MessageDigest.getInstance("SHA-256");
        byte[] b = new byte[1 << 20];
        try (FileInputStream in = new FileInputStream(f)) { int n; while ((n = in.read(b)) > 0) d.update(b, 0, n); }
        StringBuilder s = new StringBuilder();
        for (byte x : d.digest()) s.append(String.format("%02x", x));
        return s.toString();
    }
}
