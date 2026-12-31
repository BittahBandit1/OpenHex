package io.github.bittahbandit1.openhex;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.*;

/**
 * Turns the person's own slw.exe into the game library (files/game/libmain.so) on this device: the framework's translator
 * writes C, clang compiles it for this phone's processor, lld links it with the prebuilt runtime. The programs are in the
 * app's library folder (the only place Android runs programs from), everything else in assets/toolchain.zip. A build that
 * was stopped goes on where it was.
 */
final class Builder {
    private final Files f; private volatile boolean stopped; private final Set<Process> running = ConcurrentHashMap.newKeySet();
    Builder(Files f) { this.f = f; }
    void stop() { stopped = true; for (Process p : running) p.destroy(); }

    /** The game's program must be the release the translator's fixes are written for. */
    static void check(File exe) throws Exception {
        String sha = Files.sha256(exe);
        if (!sha.equals(Files.EXE_SHA)) { Journal.w("slw.exe: " + sha, null); throw new Problem("exe", "This copy's slw.exe is not the Steam version OpenHex supports (2.0.0), or it was changed. Let Steam repair the game, or download it here."); }
    }
    /** What the processor can do and which core the game will run on. The prebuilt runtime needs ARMv8.2 (Snapdragon 845, 2018, and later). */
    private static String tune() throws Problem {
        String info = Files.read(new File("/proc/cpuinfo")); if (info == null) info = "";
        if (!info.isEmpty() && (!info.contains(" atomics") || !info.contains(" lrcpc"))) throw new Problem("cpu", "This device's processor is too old. OpenHex needs a Snapdragon 845 (2018) or later.");
        String[][] cores = {{"0xd4e", "cortex-x3"}, {"0xd48", "cortex-x2"}, {"0xd44", "cortex-x1"}, {"0xd4d", "cortex-a715"}, {"0xd47", "cortex-a710"}, {"0xd41", "cortex-a78"}, {"0xd0d", "cortex-a77"}, {"0xd0b", "cortex-a76"}};
        for (String[] c : cores) if (info.contains(c[0])) return c[1];
        return "cortex-a78";
    }
    /** Unpacks the build tools once per version. */
    private void unpack() throws IOException {
        File tc = f.tools(), mark = new File(tc, ".stamp"); String v = f.kitVersion(); if (v.equals(Files.read(mark))) return;
        State.step("Preparing", "Unpacking the build tools"); Files.delete(tc); byte[] b = new byte[1 << 16];
        try (ZipInputStream z = new ZipInputStream(new BufferedInputStream(f.c.getAssets().open("toolchain.zip"), 1 << 16))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null && !stopped; ) {
                File o = new File(tc, e.getName()); if (!o.getCanonicalPath().startsWith(tc.getCanonicalPath())) throw new IOException("bad name in toolchain.zip");
                if (e.isDirectory()) { o.mkdirs(); continue; }
                o.getParentFile().mkdirs(); try (OutputStream s = new FileOutputStream(o)) { for (int n; (n = z.read(b)) > 0; ) s.write(b, 0, n); }
            }
        }
        if (!stopped) Files.write(mark, v);
    }
    private interface Line { void read(String s); }
    private void run(File dir, Line line, String... cmd) throws Exception {
        if (stopped) return;
        File tc = f.tools(); ProcessBuilder b = new ProcessBuilder(cmd).directory(dir).redirectErrorStream(true); Map<String, String> e = b.environment();
        e.put("LD_LIBRARY_PATH", new File(tc, "usr/lib").getPath()); e.put("PYTHONHOME", new File(tc, "usr").getPath()); e.put("PYTHONDONTWRITEBYTECODE", "1");
        e.put("HOME", f.root.getPath()); e.put("TMPDIR", f.c.getCacheDir().getPath());
        Process p = b.start(); running.add(p); if (stopped) p.destroy(); ArrayDeque<String> tail = new ArrayDeque<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            for (String s; (s = r.readLine()) != null; ) { tail.add(s); if (tail.size() > 12) tail.remove(); if (line != null) line.read(s); }
        } catch (IOException x) { if (!stopped) throw x; }
        int code = p.waitFor(); running.remove(p); if (stopped || code == 0) return;
        String name = new File(cmd[0]).getName().replace("lib", "").replace("_exe.so", ""); for (String s : tail) Journal.w(name + ": " + s, null);
        throw new Problem("build", "The build stopped: " + name + " failed (" + code + "). " + (code == 137 || code == 9 ? "The device may have run out of memory: close other apps and continue." : "Details are in Documents/OpenHex/Logs/setup.log."));
    }

    void build(File game) throws Exception {
        String cpu = tune(); long begun = System.currentTimeMillis(); File exe = new File(game, Files.EXE);
        State.step("Checking the game's program", ""); check(exe); if (stopped) return;
        long need = Files.BUILD_SIZE - Files.used(f.tools()); if (Files.free(f.root) < need) throw new Problem("space", "Building needs about " + Files.gb(need) + " of free internal storage. There is " + Files.gb(Files.free(f.root)) + ".");
        unpack(); if (stopped) return;
        File work = new File(f.tools(), "work"), gen = new File(work, "gen"), objs = new File(f.tools(), "obj"), made = new File(gen, ".complete"); String lib = f.c.getApplicationInfo().nativeLibraryDir;

        // 1. translate (a few minutes); kept until the build is finished
        if (!f.stamp().equals(Files.read(made))) {
            Files.delete(gen); Files.delete(objs); State.step("Reading the game's program", "Translating its code. This takes a few minutes.");
            int jobs = Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() / 2)); AtomicInteger n = new AtomicInteger();
            run(work, s -> {   // two passes over about 124 chunks
                if (s.startsWith("  worker ")) { int i = s.lastIndexOf(" of "); try { State.progress(n.incrementAndGet(), 2L * Integer.parseInt(s.substring(i + 4).trim())); } catch (RuntimeException x) { /* only the progress */ } } else Journal.i("translator: " + s);
            }, lib + "/libpython_exe.so", "tools/translate_android.py", "tools", exe.getPath(), "gen", "--starts", "starts.txt", "--jobs", "" + jobs);
            run(work, null, lib + "/libpython_exe.so", "reapply_fixes.py"); if (stopped) return;
            Files.write(made, f.stamp()); Journal.i("translated in " + (System.currentTimeMillis() - begun) / 1000 + " s");
        }
        // 2. compile; finished files are kept, so it can go on after a stop
        File[] src = gen.listFiles((d, n) -> n.endsWith(".c")); if (src == null || src.length < 100) throw new Problem("build", "The game's program could not be translated.");
        Arrays.sort(src, (a, b) -> Long.compare(b.length(), a.length())); objs.mkdirs();
        State.step("Building the game for this device", "Keep the device on its charger. You can leave this screen or turn the display off; it goes on by itself.");
        int jobs = Math.max(1, Math.min(6, Runtime.getRuntime().availableProcessors() - 2)); android.app.ActivityManager.MemoryInfo m = new android.app.ActivityManager.MemoryInfo(); f.c.getSystemService(android.app.ActivityManager.class).getMemoryInfo(m); if (m.totalMem < 6_000_000_000L) jobs = Math.min(jobs, 3);
        ExecutorService pool = Executors.newFixedThreadPool(jobs); AtomicInteger done = new AtomicInteger(); List<Future<?>> all = new ArrayList<>(); long t0 = System.currentTimeMillis();
        for (File s : src) all.add(pool.submit(() -> {
            File o = new File(objs, s.getName().replace(".c", ".o")), t = new File(o.getPath() + ".tmp");
            if (!o.exists() && !stopped) {
                run(work, null, lib + "/libclang_exe.so", "--target=aarch64-linux-android29", "--sysroot=" + f.tools().getPath(), "-resource-dir", new File(f.tools(), "usr/lib/clang/21").getPath(),
                    "-O2", "-g0", "-fPIC", "-fno-strict-aliasing", "-w", "-march=armv8.2-a+rcpc", "-mtune=" + cpu, "-DRT_RELAX_FP", "-DGUEST_BASE=0x4000000000ull", "-Iruntime", "-c", s.getPath(), "-o", t.getPath());
                if (!stopped && !t.renameTo(o)) throw new IOException("could not store " + o.getName());
            }
            if (!stopped) State.progress(done.incrementAndGet(), src.length); return null;
        }));
        pool.shutdown();
        try { for (Future<?> x : all) x.get(); } catch (ExecutionException e) { stopAll(pool); Throwable c = e.getCause(); throw c instanceof Exception ? (Exception) c : e; }
        if (stopped) return; Journal.i("compiled for " + cpu + " with " + jobs + " at a time in " + (System.currentTimeMillis() - t0) / 1000 + " s");

        // 3. link
        State.step("Finishing", "Putting the game together"); File link = new File(f.tools(), "link"), out = new File(f.library().getPath() + ".new"); out.getParentFile().mkdirs();
        List<String> a = new ArrayList<>(Arrays.asList(lib + "/liblld_exe.so", "-flavor", "gnu", "-EL", "--fix-cortex-a53-843419", "-z", "now", "-z", "relro", "-z", "max-page-size=16384", "--hash-style=gnu", "--eh-frame-hdr", "-m", "aarch64linux",
            "-shared", "-soname", "libmain.so", "--no-undefined", "-Bsymbolic", "-o", out.getPath(), new File(link, "crtbegin_so.o").getPath()));
        Arrays.sort(src); for (File s : src) a.add(new File(objs, s.getName().replace(".c", ".o")).getPath());
        a.addAll(Arrays.asList("--whole-archive", new File(link, "libopenhex_rt.a").getPath(), "--no-whole-archive"));   // (SDL_main and all)
        for (String l : new String[]{"libavformat.a", "libavcodec.a", "libswscale.a", "libswresample.a", "libavutil.a", "libdxbc_spv.a", "libc++_static.a", "libc++abi.a"}) a.add(new File(link, l).getPath());
        a.add(lib + "/libSDL3.so"); for (String l : new String[]{"libandroid.so", "liblog.so", "libm.so", "libdl.so", "libclang_rt.builtins-aarch64-android.a", "libunwind.a", "libc.so", "crtend_so.o"}) a.add(new File(link, l).getPath());
        run(work, null, a.toArray(new String[0])); if (stopped) return;
        if (!out.renameTo(f.library())) throw new IOException("could not put the game library in place");
        Files.write(new File(f.root, "game/build.stamp"), f.stamp()); Files.delete(gen); Files.delete(objs);   // hundreds of MB
        Journal.i("built in " + (System.currentTimeMillis() - begun) / 60000 + " min");
    }
    private void stopAll(ExecutorService pool) { boolean s = stopped; stopped = true; pool.shutdownNow(); for (Process p : running) p.destroy(); try { pool.awaitTermination(10, TimeUnit.SECONDS); } catch (InterruptedException ignored) { } stopped = s; }
}
