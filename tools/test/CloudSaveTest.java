package io.github.bittahbandit1.openhex;

import java.io.File;
import java.nio.file.*;
import java.util.*;

/** tools/android_cloud_test.sh: the sync's rules, against a pretend cloud. */
public final class CloudSaveTest {
    static final long ME = 76561190000000001L; static final String FILE = ME + ".sdat", NAME = "%GameInstall%" + FILE;
    static class Fake implements CloudSave.Remote {
        Map<String, byte[]> f = new TreeMap<>(); Map<String, Long> t = new HashMap<>(); int puts, gets; boolean lossy, cut; long me = ME;
        void set(String n, String d, long time) { f.put(n, d.getBytes()); t.put(n, time); }
        public long account() { return me; }
        public List<CloudSave.Item> list() { List<CloudSave.Item> l = new ArrayList<>(); f.forEach((n, d) -> l.add(new CloudSave.Item(n, CloudSave.sha(d), t.get(n), "PC"))); return l; }
        public byte[] get(CloudSave.Item i) { gets++; byte[] d = f.get(i.name); return cut ? Arrays.copyOf(d, d.length - 1) : d.clone(); }
        public void put(String n, byte[] d, long time, List<String> rm) { puts++; for (String x : rm) f.remove(x); if (n != null && !lossy) { f.put(n, d); t.put(n, time); } }
    }
    Path root; File game, notes, backup; Fake cloud = new Fake(); boolean stop;
    CloudSaveTest() throws Exception { root = Files.createTempDirectory("cloud"); game = root.resolve("game").toFile(); notes = root.resolve("notes").toFile(); backup = root.resolve("backup").toFile(); game.mkdirs(); notes.mkdirs(); }
    CloudSave s() { return new CloudSave(game, notes, backup, () -> stop); }
    void here(String n, String d, long time) throws Exception { Files.write(game.toPath().resolve(n), d.getBytes()); new File(game, n).setLastModified(time); }
    String here(String n) throws Exception { File f = new File(game, n); return f.exists() ? new String(Files.readAllBytes(f.toPath())) : null; }
    String up() { byte[] d = cloud.f.get(NAME); return d == null ? null : new String(d); }
    List<String> kept() throws Exception { List<String> l = new ArrayList<>(); File[] a = backup.listFiles(); if (a != null) for (File f : a) l.add(new String(Files.readAllBytes(f.toPath()))); Collections.sort(l); return l; }
    CloudSave.Act go(String choice) throws Exception { return s().sync(cloud, choice).act; }
    static int n; static void is(Object a, Object b, String what) { n++; if (!Objects.equals(a, b)) throw new AssertionError(what + ": " + a + ", expected " + b); }
    interface Body { void run(CloudSaveTest t) throws Exception; }
    static void test(String name, Body b) throws Exception { CloudSaveTest t = new CloudSaveTest(); try { b.run(t); } catch (Throwable e) { System.out.println("FAILED " + name); throw e; } System.out.println("ok  " + name); }
    static void fails(Body b, CloudSaveTest t, String what) { n++; try { b.run(t); } catch (Exception e) { return; } throw new AssertionError(what + " did not fail"); }

    public static void main(String[] a) throws Exception {
        CloudSave.Act N = CloudSave.Act.NOTHING, U = CloudSave.Act.UPLOAD, D = CloudSave.Act.DOWNLOAD, Q = CloudSave.Act.ASK;
        test("nothing anywhere", t -> { is(t.go(null), N, "act"); is(t.cloud.puts, 0, "puts"); is(t.s().changed(), true, "changed"); });
        test("new device gets the cloud's save", t -> { t.cloud.set(NAME, "pc", 1000_000); is(t.go(null), D, "act"); is(t.here(FILE), "pc", "save"); is(new File(t.game, FILE).lastModified(), 1000_000L, "time"); is(t.s().changed(), false, "changed"); is(t.s().account(), ME, "account"); is(t.go(null), N, "again"); is(t.cloud.gets, 1, "gets"); });
        test("first upload", t -> { t.here(FILE, "me", 5000_000); is(t.go(null), U, "act"); is(t.up(), "me", "cloud"); is(t.cloud.t.get(NAME), 5000_000L, "time"); is(t.go(null), N, "again"); });
        test("played here", t -> { t.cloud.set(NAME, "1", 1); t.go(null); t.here(FILE, "2", 9000); is(t.s().changed(), true, "changed"); is(t.go(null), U, "act"); is(t.up(), "2", "cloud"); });
        test("played on the PC", t -> { t.cloud.set(NAME, "1", 1000); t.go(null); t.cloud.set(NAME, "2", 9000); is(t.go(null), D, "act"); is(t.here(FILE), "2", "save"); is(t.kept(), List.of("1"), "backup"); });
        test("both: asks and changes nothing", t -> { t.cloud.set(NAME, "1", 1000); t.go(null); t.cloud.set(NAME, "pc", 9000); t.here(FILE, "me", 8000); CloudSave.Result r = t.s().sync(t.cloud, null);
            is(r.act, Q, "act"); is(r.here, 8000L, "here"); is(r.cloud, 9000L, "cloud"); is(r.machine, "PC", "machine"); is(t.here(FILE), "me", "save"); is(t.up(), "pc", "cloud"); is(t.cloud.puts, 0, "puts"); is(t.go(null), Q, "still"); });
        test("both: the cloud's", t -> { t.cloud.set(NAME, "pc", 9000); t.here(FILE, "me", 8000); is(t.go("cloud"), D, "act"); is(t.here(FILE), "pc", "save"); is(t.kept(), List.of("me"), "backup"); is(t.go(null), N, "after"); });
        test("both: this device's", t -> { t.cloud.set(NAME, "pc", 9000); t.here(FILE, "me", 8000); is(t.go("here"), U, "act"); is(t.up(), "me", "cloud"); is(t.kept(), List.of("pc"), "backup"); is(t.go(null), N, "after"); });
        test("same on both sides, never synced", t -> { t.cloud.set(NAME, "x", 9000); t.here(FILE, "x", 8000); is(t.go(null), N, "act"); t.here(FILE, "y", 9999); is(t.go(null), U, "then"); });
        test("the cloud lost its copy", t -> { t.here(FILE, "x", 8000); t.go(null); t.cloud.f.clear(); is(t.go(null), U, "act"); is(t.up(), "x", "cloud"); });
        test("the save was removed here", t -> { t.cloud.set(NAME, "x", 8000); t.go(null); new File(t.game, FILE).delete(); is(t.go(null), D, "act"); is(t.here(FILE), "x", "save"); });
        test("an empty save is no save", t -> { t.cloud.set(NAME, "x", 8000); t.here(FILE, "", 9000); is(t.go(null), D, "act"); is(t.here(FILE), "x", "save"); });
        test("macOS notes are removed from the cloud", t -> { t.cloud.set("%GameInstall%._" + FILE, "junk", 1); t.here(FILE, "me", 8000); is(t.go(null), U, "act"); is(t.cloud.f.keySet(), Set.of(NAME), "files"); t.cloud.set("%GameInstall%._" + FILE, "junk", 1); is(t.go(null), N, "act 2"); is(t.cloud.f.keySet(), Set.of(NAME), "files 2"); });
        test("progress from before signing in", t -> { t.here(CloudSave.NOBODY, "early", 8000); is(t.go(null), U, "act"); is(t.up(), "early", "cloud"); is(t.here(FILE), "early", "save"); is(t.here(CloudSave.NOBODY), null, "old file"); is(t.kept(), List.of("early"), "backup"); });
        test("progress from before signing in, and a cloud save", t -> { t.here(CloudSave.NOBODY, "early", 8000); t.cloud.set(NAME, "pc", 1); is(t.go(null), Q, "act"); is(t.here(CloudSave.NOBODY), "early", "kept"); is(t.go("cloud"), D, "choice"); is(t.here(FILE), "pc", "save"); is(t.here(CloudSave.NOBODY), null, "old file"); is(t.kept(), List.of("early"), "backup"); });
        test("another account's save is left alone", t -> { t.here("76561190000000002.sdat", "other", 8000); t.cloud.set(NAME, "pc", 1); is(t.go(null), D, "act"); is(t.here("76561190000000002.sdat"), "other", "other"); });
        test("changing accounts asks, not overwrites", t -> { t.here(FILE, "me", 8000); t.go(null); Fake second = new Fake(); second.me = 76561190000000002L; t.cloud = second; is(t.go(null), N, "act"); is(t.here(FILE), "me", "save"); second.set("%GameInstall%76561190000000002.sdat", "two", 1); t.here("76561190000000002.sdat", "three", 1); is(t.go(null), Q, "ask"); });
        test("an upload that did not stick is an error, and tried again", t -> { t.here(FILE, "me", 8000); t.cloud.lossy = true; fails(x -> x.go(null), t, "upload"); is(t.s().changed(), true, "changed"); t.cloud.lossy = false; is(t.go(null), U, "again"); });
        test("a broken download changes nothing", t -> { t.cloud.set(NAME, "12", 1000); t.go(null); t.cloud.set(NAME, "345", 9000); t.cloud.cut = true; fails(x -> x.go(null), t, "download"); is(t.here(FILE), "12", "save"); });
        test("stopped in time", t -> { t.cloud.set(NAME, "pc", 1000); t.stop = true; fails(x -> x.go(null), t, "sync"); is(t.here(FILE), null, "save"); });
        test("the cloud's own spelling of the name is kept", t -> { t.cloud.set("%gameinstall%/" + FILE, "1", 1); t.go(null); t.here(FILE, "2", 9000); is(t.go(null), U, "act"); is(t.cloud.f.keySet(), Set.of("%gameinstall%/" + FILE), "files"); });
        test("ten backups", t -> { t.cloud.set(NAME, "0", 1000); t.go(null); for (int i = 1; i < 14; i++) { t.cloud.set(NAME, "v" + i, 1000 + i); t.go(null); Thread.sleep(i < 13 ? 5 : 0); } n++; if (t.kept().size() > 10) throw new AssertionError("backups " + t.kept().size()); is(t.here(FILE), "v13", "save"); });
        System.out.println(n + " checks passed");
    }
}
