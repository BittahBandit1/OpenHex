package io.github.bittahbandit1.openhex;

import android.app.*;
import android.content.*;
import android.net.*;
import android.os.*;
import java.io.File;
import java.util.concurrent.*;

/**
 * Steam Cloud while the game is played. Setup checks for a newer save before the game starts (begin), and this service, which
 * lives in Setup's process, uploads the save when the game is left: on the way to the home screen, and when the game ends.
 */
public final class Cloud extends Service {
    private static final String OFF = "cloudoff", PLAY = "play", LEFT = "left";
    /** The game runs (or waits in the background, with its save in memory). */
    static volatile boolean playing;
    private static volatile Steam steam; private static final Object ONE = new Object();   // one sync at a time
    private final ExecutorService worker = Executors.newSingleThreadExecutor(); private final Handler ui = new Handler(Looper.getMainLooper());

    static boolean on(Context c) { return new Token(c).name() != null && !new Files(c).on(OFF); }
    static void set(Context c, boolean on) { new Files(c).set(OFF, !on); }
    static boolean network(Context c) { ConnectivityManager m = c.getSystemService(ConnectivityManager.class); NetworkCapabilities n = m.getNetworkCapabilities(m.getActiveNetwork()); return n != null && n.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET); }
    private static CloudSave save(Context c, java.util.function.BooleanSupplier stopped) {
        Files f = new Files(c); File game = f.game(), open = new File(Journal.FOLDER, "Save backups"), own = new File(c.getExternalFilesDir(null), "Save backups"); open.mkdirs();
        return game == null ? null : new CloudSave(game, f.root, open.canWrite() ? open : own, stopped);
    }
    static CloudSave.Result sync(Context c, String choice, java.util.function.BooleanSupplier stopped) throws Exception {
        synchronized (ONE) {
            CloudSave s = save(c, stopped); if (s == null) return new CloudSave.Result(); Steam k = steam = new Steam(c, true); long t = System.currentTimeMillis();
            try {
                CloudSave.Result r = s.sync(k.cloud(), choice); Journal.i("Steam Cloud: " + r.act + (choice == null ? "" : ", chose " + choice) + ", " + (System.currentTimeMillis() - t) + " ms");
                if (r.act != CloudSave.Act.ASK) Files.write(new File(new Files(c).root, "steamid.cfg"), Long.toUnsignedString(s.account()));   // the game (android_paths.c) names its save after the account
                return r;
            } finally { steam = null; k.close(); }
        }
    }
    static void stopSync() { Steam k = steam; if (k != null) new Thread(k::stop).start(); }

    /** From the game's activity, in the game's process: the token dies with that process, which is how its end is noticed. */
    static void begin(Context c) { if (!on(c)) return; Bundle b = new Bundle(); b.putBinder("game", new Binder()); try { c.startForegroundService(new Intent(c, Cloud.class).setAction(PLAY).putExtras(b)); } catch (RuntimeException e) { Journal.w("Steam Cloud: not started", e); } }
    static void left(Context c) { if (!on(c)) return; try { c.startService(new Intent(c, Cloud.class).setAction(LEFT)); } catch (RuntimeException e) { Journal.w("Steam Cloud: not told", e); } }

    @Override public IBinder onBind(Intent i) { return null; }
    private Notification note(String title, String text, boolean stays) {
        NotificationManager m = getSystemService(NotificationManager.class); m.createNotificationChannel(new NotificationChannel("cloud", "Steam Cloud", NotificationManager.IMPORTANCE_LOW));
        return new Notification.Builder(this, "cloud").setSmallIcon(android.R.drawable.stat_sys_upload_done).setContentTitle(title).setContentText(text).setOngoing(stays).setAutoCancel(!stays)
            .setContentIntent(PendingIntent.getActivity(this, 1, new Intent(this, Setup.class).setAction(Intent.ACTION_MAIN), PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build();
    }
    @Override public int onStartCommand(Intent i, int flags, int id) {
        String what = i == null ? "" : i.getAction(); IBinder game = i == null || i.getExtras() == null ? null : i.getExtras().getBinder("game");
        if (PLAY.equals(what)) {
            startForeground(3, note("Steam Cloud", "Your save is uploaded when you leave the game.", true)); getSystemService(NotificationManager.class).cancel(4);
            try { if (game == null) throw new RemoteException(); game.linkToDeath(() -> ui.post(this::ended), 0); playing = true; } catch (RemoteException e) { ended(); }
        } else if (LEFT.equals(what) && playing) worker.execute(() -> upload(false));
        else if (!playing) stopSelf();
        return START_NOT_STICKY;
    }
    private void ended() { playing = false; worker.execute(() -> { upload(true); ui.post(() -> { if (!playing) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); } }); }); }
    private void upload(boolean last) {
        for (int n = 0; n < (last ? 4 : 1); n++) {
            try {
                if (n > 0) Thread.sleep(n * 10000L); CloudSave s = save(this, () -> false); if (s == null || !on(this) || !s.changed()) return;
                CloudSave.Result r = sync(this, null, () -> playing && last);   // (a new game was started meanwhile: its own end uploads)
                if (r.act == CloudSave.Act.ASK) getSystemService(NotificationManager.class).notify(4, note("Steam Cloud has a different save", "Open OpenHex to choose which one to keep.", false));
                return;
            } catch (InterruptedException e) { return; }
            catch (Exception e) { Journal.w("Steam Cloud: upload", e); if (e instanceof Problem && "signin".equals(((Problem) e).kind)) return; }
        }   // it is uploaded before the next start instead
    }
}
