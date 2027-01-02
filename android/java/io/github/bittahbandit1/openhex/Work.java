package io.github.bittahbandit1.openhex;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.*;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import java.io.*;
import java.util.*;

/** Does the long jobs, so they go on while the app is in the background or the screen is off. */
public final class Work extends Service {
    static final String DOWNLOAD = "download", FOLDER = "folder", BUILD = "build", SIGNIN = "signin", CLOUD = "cloudsignin", STOP = "stop";
    private Files files; private Steam steam; private Builder builder; private volatile boolean stopped; private Thread thread;
    private PowerManager.WakeLock wake; private WifiManager.WifiLock wifi; private final Handler ui = new Handler(Looper.getMainLooper());

    static void start(Context c, String job, String place, Uri uri) { c.startForegroundService(new Intent(c, Work.class).setAction(job).putExtra("place", place).setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)); }
    @Override public IBinder onBind(Intent i) { return null; }

    private Notification note() {
        NotificationManager m = getSystemService(NotificationManager.class); m.createNotificationChannel(new NotificationChannel("work", "Setup progress", NotificationManager.IMPORTANCE_LOW));
        Notification.Builder b = new Notification.Builder(this, "work").setSmallIcon(State.task == null ? android.R.drawable.stat_sys_download_done : android.R.drawable.stat_sys_download).setContentTitle(State.error != null ? "Setup needs your attention" : State.title)
            .setContentText(State.error != null ? State.error : State.total > 0 ? State.done * 100 / State.total + " % " + State.left() : State.detail).setOnlyAlertOnce(true).setOngoing(State.task != null)
            .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, Setup.class).putExtra("stay", true), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        if (State.task != null && State.error == null) b.setProgress(1000, State.total > 0 ? (int) (State.done * 1000 / State.total) : 0, State.total == 0);
        return b.build();
    }
    private final Runnable tick = new Runnable() { public void run() { if (State.task == null) return; getSystemService(NotificationManager.class).notify(1, note()); ui.postDelayed(this, 2000); } };

    @Override public int onStartCommand(Intent i, int flags, int id) {
        String job = i == null ? STOP : i.getAction();
        if (STOP.equals(job)) {
            stopped = true; if (steam != null) steam.stop(); if (builder != null) builder.stop();
            if (thread == null) { startForeground(1, note()); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); }
            return START_NOT_STICKY;
        }
        try { startForeground(1, note()); } catch (IllegalStateException e) { Journal.w("not restarted", e); stopSelf(); return START_NOT_STICKY; }
        if (thread != null) return START_REDELIVER_INTENT;
        files = new Files(this); stopped = false; Journal.start(this); Journal.i("job: " + job); State.error = null; State.note = null; State.task = job; State.step("Starting", "");
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "openhex:setup"); wake.acquire(24 * 3600 * 1000L);
        if (DOWNLOAD.equals(job)) { wifi = getSystemService(WifiManager.class).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "openhex:setup"); wifi.acquire(); }
        String place = i.getStringExtra("place"); Uri uri = i.getData();
        thread = new Thread(() -> {
            try { go(job, place == null ? null : new File(place), uri); }
            catch (Problem p) { State.error = p.getMessage(); Journal.w(p.kind + ": " + p.getMessage(), null); }
            catch (Throwable t) { Journal.w("failed", t); if (!stopped) State.error = "Something went wrong: " + (t.getMessage() == null ? t.toString() : t.getMessage()); }
            ui.post(this::end);
        }, "setup"); thread.start(); ui.post(tick);
        return SIGNIN.equals(job) || CLOUD.equals(job) || FOLDER.equals(job) ? START_NOT_STICKY : START_REDELIVER_INTENT;   // closed by the system: Android starts it again and it continues
    }
    private void end() {
        boolean ready = !SIGNIN.equals(State.task) && !CLOUD.equals(State.task) && !stopped && State.error == null && files.ready(); State.task = null; State.qr = null; thread = null; steam = null; builder = null;
        if (wake.isHeld()) wake.release(); if (wifi != null && wifi.isHeld()) wifi.release();
        stopForeground(STOP_FOREGROUND_REMOVE); if (ready) State.step("The game is ready", "");
        if (ready || State.error != null) getSystemService(NotificationManager.class).notify(2, note());
        stopSelf();
    }
    private void go(String job, File place, Uri uri) throws Exception {
        if (SIGNIN.equals(job)) { steam = new Steam(this); if (!stopped) steam.check(new File(getCacheDir(), "steam-check")); return; }
        if (CLOUD.equals(job)) {   // signing in only for the save
            steam = new Steam(this); try { steam.cloud().list(); } finally { steam.close(); }
            if (!stopped) State.note = "Signed in to Steam. Your save is synced with Steam Cloud when you start and when you leave the game."; return;
        }
        if (DOWNLOAD.equals(job)) { steam = new Steam(this); if (stopped) return; steam.download(place); if (stopped) return; files.choose(place); }
        if (FOLDER.equals(job)) copyFolder(uri, place);
        File game = files.game(); if (stopped || game == null) return;
        files.choose(game); if (files.built()) return;
        builder = new Builder(files); if (!stopped) builder.build(game);
    }

    // ---- copying the game from a folder the person picked (a drive, the SD card, Downloads) ----
    private static final class Item { Uri uri; String path; long size; }
    private void list(Uri tree, String id, String path, List<Item> out) {
        List<String[]> folders = new ArrayList<>();
        try (Cursor c = getContentResolver().query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, id), new String[]{Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_SIZE, Document.COLUMN_MIME_TYPE}, null, null, null)) {
            while (c != null && c.moveToNext()) {
                String name = c.getString(1); if (name == null || name.contains("/") || name.equals("..")) continue;
                if (Document.MIME_TYPE_DIR.equals(c.getString(3))) { folders.add(new String[]{c.getString(0), path + name + "/"}); continue; }
                Item i = new Item(); i.uri = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0)); i.path = path + name; i.size = c.getLong(2); out.add(i);
            }
        }
        for (String[] f : folders) list(tree, f[0], f[1], out);
    }
    private void copyFolder(Uri tree, File game) throws Exception {
        State.step("Looking at the folder", ""); List<Item> l = new ArrayList<>(); list(tree, DocumentsContract.getTreeDocumentId(tree), "", l);
        String base = null; for (Item i : l) { String p = i.path.toLowerCase(Locale.ROOT); if (p.equals(Files.DATA) || p.endsWith("/" + Files.DATA)) base = i.path.substring(0, i.path.length() - Files.DATA.length()); }
        if (base == null) throw new Problem("folder", "The game is not in that folder. Pick the folder that contains " + Files.EXE + " and the folders disk and movie.");
        final String b = base; l.removeIf(i -> !i.path.startsWith(b)); long total = 0, done = 0, need = 0;
        for (Item i : l) { total += i.size; if (new File(game, i.path.substring(b.length())).length() != i.size) need += i.size; }
        if (need > Files.free(game)) throw new Problem("space", "The game needs " + Files.gb(need) + ", and there is " + Files.gb(Files.free(game)) + " free here.");
        game.mkdirs(); new File(game, ".incomplete").createNewFile(); State.step("Copying the game", ""); byte[] buf = new byte[1 << 20];
        for (Item i : l) {
            File to = new File(game, i.path.substring(b.length())), part = new File(to.getPath() + ".part");
            if (to.length() != i.size || i.size == 0) {
                to.getParentFile().mkdirs(); long n = 0;
                try (InputStream in = getContentResolver().openInputStream(i.uri); OutputStream o = new FileOutputStream(part)) { for (int r; (r = in.read(buf)) > 0; ) { if (stopped) return; o.write(buf, 0, r); n += r; State.progress(done + n, total); State.detail = Files.gb(done + n) + " of " + Files.gb(total); } }
                if (n != i.size) throw new Problem("folder", i.path + " could not be read completely. Try again.");
                if (!part.renameTo(to)) throw new IOException("could not store " + to.getName());
            }
            done += i.size;
        }
        new File(game, ".incomplete").delete();
    }
}
