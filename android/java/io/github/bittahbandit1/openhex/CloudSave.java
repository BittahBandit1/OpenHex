package io.github.bittahbandit1.openhex;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.function.BooleanSupplier;

/**
 * Keeps the game's save the same here and in Steam Cloud. The game keeps one file next to its other files, named after the
 * account: [Steam ID].sdat. Steam's own client syncs it by the rule "*.sdat in the game's folder", so a PC, a Mac and this
 * device share it. Nothing is overwritten without a copy in the backup folder, and when both sides changed, the person chooses.
 * (No Android or Steam in here, so that it can be tested anywhere: tools/android_cloud_test.sh.)
 */
final class CloudSave {
    /** A file in the cloud. */
    static final class Item { String name, sha, machine; long time; Item(String name, String sha, long time, String machine) { this.name = name; this.sha = sha; this.time = time; this.machine = machine; }
        String base() { return name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('%')) + 1); } }
    /** The cloud of the account that is signed in. */
    interface Remote { long account() throws Exception; List<Item> list() throws Exception; byte[] get(Item i) throws Exception;
        /** Stores a file (none if name is null) and removes others, in one go. */
        void put(String name, byte[] data, long time, List<String> remove) throws Exception; }
    enum Act { NOTHING, UPLOAD, DOWNLOAD, ASK }
    static final class Result { Act act; long here, cloud; String machine = ""; }   // the times are for the question, in ms
    static final String CLOUD = "cloud", HERE = "here", ROOT = "%GameInstall%";
    /** What the game calls a player it has no Steam ID for (steam32.c, offline_steam_id). */
    static final String NOBODY = "76561197960265729.sdat";
    private final File game, notes, backup; private final BooleanSupplier stopped;

    CloudSave(File game, File notes, File backup, BooleanSupplier stopped) { this.game = game; this.notes = notes; this.backup = backup; this.stopped = stopped; }

    /** From the checksums of this device's save, the cloud's, and the one both had last time. */
    static Act decide(String here, String cloud, String last) {
        if (cloud == null) return here == null ? Act.NOTHING : Act.UPLOAD;
        if (here == null) return Act.DOWNLOAD;
        if (here.equals(cloud)) return Act.NOTHING;
        return cloud.equals(last) ? Act.UPLOAD : here.equals(last) ? Act.DOWNLOAD : Act.ASK;
    }

    /** The account of the last sync, 0 if there was none. */
    long account() { String[] l = state(); return l == null ? 0 : Long.parseUnsignedLong(l[0]); }
    /** Whether the save changed since the last sync: answers without asking Steam. */
    boolean changed() { String[] l = state(); if (l == null) return true; try { File f = new File(game, l[0] + ".sdat"); return f.length() > 0 && !sha(read(f)).equals(l[1]); } catch (IOException e) { return true; } }
    private File note() { return new File(notes, "cloud.cfg"); }
    private String[] state() { try { String[] l = new String(java.nio.file.Files.readAllBytes(note().toPath())).trim().split("\\s+"); return l.length == 2 ? l : null; } catch (IOException e) { return null; } }
    private void state(String id, String sha) throws IOException { write(note(), (id + " " + sha + "\n").getBytes()); }

    /** @param choice CLOUD or HERE to answer a question, null otherwise: a result with Act.ASK then changed nothing. */
    Result sync(Remote r, String choice) throws Exception {
        String id = Long.toUnsignedString(r.account()), file = id + ".sdat"; File mine = new File(game, file), from = mine;
        if (mine.length() == 0) from = new File(game, NOBODY).length() > 0 ? new File(game, NOBODY) : null;   // progress made before signing in
        byte[] here = from == null ? null : stable(from); long time = from == null ? 0 : from.lastModified();
        Item cloud = null; List<String> junk = new ArrayList<>();
        for (Item i : r.list()) {
            if (i.base().equals(file)) { if (cloud == null || i.time > cloud.time) cloud = i; }
            else if (i.base().startsWith("._") && i.base().endsWith(".sdat")) junk.add(i.name);   // macOS's own notes about a file, which take the save's only place
        }
        String[] last = state(); String a = here == null ? null : sha(here), b = cloud == null ? null : cloud.sha;
        Result o = new Result(); o.act = decide(a, b, last != null && last[0].equals(id) ? last[1] : null); o.here = time; if (cloud != null) { o.cloud = cloud.time; o.machine = cloud.machine; }
        if (o.act == Act.ASK) { if (choice == null) return o; o.act = choice.equals(CLOUD) ? Act.DOWNLOAD : Act.UPLOAD; if (o.act == Act.UPLOAD) keep(r.get(cloud), "cloud", file); }
        if (stopped.getAsBoolean()) throw new InterruptedException();
        if (o.act == Act.DOWNLOAD) {
            byte[] d = r.get(cloud); if (d.length == 0 || !sha(d).equals(b)) throw new IOException("the save did not arrive whole");
            if (stopped.getAsBoolean()) throw new InterruptedException();
            if (here != null) keep(here, "device", from.getName());
            write(mine, d); mine.setLastModified(cloud.time); a = b;
        } else if (o.act == Act.UPLOAD) {
            if (from != mine) { write(mine, here); mine.setLastModified(time); }
            r.put(cloud == null ? ROOT + file : cloud.name, here, time, junk); junk.clear();
            boolean there = false; for (Item i : r.list()) there |= i.base().equals(file) && i.sha.equals(a); if (!there) throw new IOException("Steam did not keep the save");
        }
        if (!junk.isEmpty()) r.put(null, null, 0, junk);
        File other = new File(game, NOBODY); if (!file.equals(NOBODY) && other.length() > 0 && mine.length() > 0) { keep(read(other), "device", NOBODY); other.delete(); }   // it lives on under the account's name, or the person chose the other one
        if (a != null) state(id, a);
        return o;
    }

    /** The game may be writing it right now: two equal readings. */
    private static byte[] stable(File f) throws Exception {
        byte[] a = read(f); for (int i = 0; i < 20; i++) { Thread.sleep(i == 0 && System.currentTimeMillis() - f.lastModified() > 5000 ? 0 : 400); byte[] b = read(f); if (b.length > 0 && Arrays.equals(a, b)) return b; a = b; }
        throw new IOException("the save keeps changing");
    }
    private void keep(byte[] d, String which, String name) throws IOException {
        backup.mkdirs(); File[] l = backup.listFiles((x, n) -> n.endsWith(".sdat")); if (l == null) throw new IOException("no backup folder");
        for (File f : l) if (f.length() == d.length && Arrays.equals(read(f), d)) return;
        write(new File(backup, new SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(new Date()) + " " + which + " " + name), d);
        Arrays.sort(l, Comparator.comparing(File::getName)); for (int i = 0; i < l.length - 9; i++) l[i].delete();
    }
    private static byte[] read(File f) throws IOException { return java.nio.file.Files.readAllBytes(f.toPath()); }
    private static void write(File f, byte[] d) throws IOException {
        f.getParentFile().mkdirs(); File t = new File(f.getPath() + ".new"); try (FileOutputStream o = new FileOutputStream(t)) { o.write(d); o.getFD().sync(); }
        java.nio.file.Files.move(t.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }
    static String sha(byte[] d) { try { return hex(MessageDigest.getInstance("SHA-1").digest(d)); } catch (java.security.GeneralSecurityException e) { throw new IllegalStateException(e); } }
    static String hex(byte[] d) { StringBuilder s = new StringBuilder(); for (byte x : d) s.append(String.format("%02x", x)); return s.toString(); }
}
