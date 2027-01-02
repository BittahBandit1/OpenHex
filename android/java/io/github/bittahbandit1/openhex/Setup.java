package io.github.bittahbandit1.openhex;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.DocumentsContract;
import android.view.*;
import android.widget.*;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.io.File;
import java.util.*;

/** The first screen: get the game, build it, play. Once everything is ready the icon starts the game directly. */
public final class Setup extends Activity {
    private static final int BACK = 0xFF101216, CARD = 0xFF1B1F26, TEXT = 0xFFF1F3F6, DIM = 0xFFA6AEBB, ACCENT = 0xFF2F6FE4, GOOD = 0xFF55C08A, BAD = 0xFFFF8A80;
    private static final String CLOUD = "cloud";
    private Files files; private LinearLayout steps, side; private final Handler ui = new Handler(Looper.getMainLooper()); private String shown = ""; private int place; private String job;
    private TextView title, detail, left; private ProgressBar bar; private ImageView code; private String codeText; private boolean asked;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b); files = new Files(this); Intent i = getIntent();
        boolean start = files.ready() && State.task == null && Intent.ACTION_MAIN.equals(i.getAction());
        if (start && !Cloud.on(this) || Cloud.playing && start) { play(); return; }
        Journal.start(this); getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout page = new LinearLayout(this); page.setBackgroundColor(BACK); page.setPadding(dp(32), dp(24), dp(32), dp(24)); page.setGravity(Gravity.CENTER_VERTICAL);
        steps = column(); side = column(); side.setBackground(round(CARD, 16, 0)); side.setPadding(dp(24), dp(24), dp(24), dp(24));
        ScrollView a = new ScrollView(this), c = new ScrollView(this); a.addView(steps); c.addView(side); a.setVerticalScrollBarEnabled(false); a.setFocusable(false); c.setFocusable(false);
        page.addView(a, new LinearLayout.LayoutParams(0, -2, 4)); LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, -2, 5); p.leftMargin = dp(32); page.addView(c, p); setContentView(page);
        WindowInsetsController bars = getWindow().getInsetsController(); if (bars != null) { bars.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE); bars.hide(WindowInsets.Type.systemBars()); }
        List<File> l = files.places(); File u = files.unfinished(); place = 0;
        if (u != null) place = l.indexOf(u); else for (int k = 0; k < l.size(); k++) if (Files.free(l.get(place)) < Files.GAME_SIZE + Files.BUILD_SIZE && Files.free(l.get(k)) > Files.free(l.get(place)) + 1_000_000_000L) place = k;
        if (start) cloud(null);
    }
    @Override protected void onStart() { super.onStart(); front = true; if (steps != null) { shown = ""; ui.post(look); } }
    @Override protected void onStop() { super.onStop(); front = false; ui.removeCallbacks(look); }
    private final Runnable look = new Runnable() { public void run() { refresh(); ui.postDelayed(this, 500); } };

    // ---- Steam Cloud before the game: a newer save is fetched, a changed one uploaded; then the game starts ----
    private volatile int round; private boolean front; private CloudSave.Result clash;
    private void start() { if (Cloud.on(this) && !Cloud.playing) cloud(null); else play(); }
    private void cloud(String choice) {
        clash = null; State.error = null; State.note = null; if (!Cloud.network(this)) { if (choice == null) { play(); return; } State.error = "Steam Cloud needs the internet."; return; }
        State.task = CLOUD; State.step("Steam Cloud", choice == null ? "Checking for a newer save" : "Syncing your save"); int me = ++round;
        new Thread(() -> {
            CloudSave.Result r = null; String bad = null;
            try { r = Cloud.sync(getApplicationContext(), choice, () -> round != me); } catch (Problem p) { bad = p.getMessage(); Journal.i("Steam Cloud: " + bad); } catch (Exception e) { bad = "The save could not be synced."; if (round == me) Journal.w("Steam Cloud", e); }
            CloudSave.Result o = r; String b = bad; ui.post(() -> { if (round != me) return; State.task = null; if (isDestroyed()) return;
                if (b != null && choice != null) { State.error = "Steam Cloud: " + b + " Nothing was changed."; return; } if (o != null && o.act == CloudSave.Act.ASK) { clash = o; shown = ""; refresh(); return; }
                if (!front) { shown = ""; return; }   // left meanwhile: the game must not jump in front of another app
                if (b != null) Toast.makeText(getApplicationContext(), "Steam Cloud: " + b + " Playing with the save on this device.", Toast.LENGTH_LONG).show(); play(); });
        }, "cloud").start();
    }
    private void skip() { round++; State.task = null; Cloud.stopSync(); play(); }
    private String when(long t) { return android.text.format.DateUtils.formatDateTime(this, t, android.text.format.DateUtils.FORMAT_SHOW_DATE | android.text.format.DateUtils.FORMAT_SHOW_TIME | android.text.format.DateUtils.FORMAT_ABBREV_MONTH); }

    private void refresh() {
        File game = files.game(); boolean built = files.built(), busy = State.task != null, half = files.unfinished() != null;
        String now = game + "|" + built + busy + half + State.error + State.note + (State.qr != null) + place + (clash != null) + CLOUD.equals(State.task);
        if (!now.equals(shown)) { shown = now; draw(game != null, built, busy, half); }
        if (!busy) return;
        title.setText(State.title); detail.setText(State.detail); detail.setVisibility(State.detail.isEmpty() ? View.GONE : View.VISIBLE);
        if (State.qr != null) { if (!State.qr.equals(codeText)) { codeText = State.qr; code.setImageBitmap(qr(codeText)); } return; }
        if (State.total > 0 && !asked) { asked = true; if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1); }   // the progress notification
        long t = State.total, d = State.done; bar.setIndeterminate(t == 0); if (t > 0) bar.setProgress((int) (d * 1000 / t));
        left.setText(t > 0 ? d * 100 / t + " %   " + State.left() : "");
    }
    private void draw(boolean game, boolean built, boolean busy, boolean half) {
        steps.removeAllViews(); side.removeAllViews(); codeText = null;
        steps.addView(text("OpenHex", 30, TEXT, true)); space(steps, 6); steps.addView(text("An unofficial port of Sonic Lost World, built on this device from your own copy.", 15, DIM, false)); space(steps, 24);
        step(1, "Game files", game, !game); step(2, "Build for this device", built, game && !built); step(3, "Play", false, game && built);
        if (busy) {
            title = text("", 21, TEXT, true); detail = text("", 15, DIM, false); side.addView(title); space(side, 8); side.addView(detail); space(side, 16);
            if (State.qr != null) {
                code = new ImageView(this); code.setBackground(round(Color.WHITE, 12, 0)); code.setPadding(dp(10), dp(10), dp(10), dp(10)); code.setContentDescription("QR code for signing in to Steam");
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(184), dp(184)); p.gravity = Gravity.CENTER_HORIZONTAL; side.addView(code, p);
                space(side, 12); button("Steam app on this device? Approve there", false, this::here);   // a phone can't scan its own screen: the code is a link the Steam app opens
            } else {
                bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal); bar.setMax(1000); bar.setProgressTintList(android.content.res.ColorStateList.valueOf(ACCENT)); bar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ACCENT));
                side.addView(bar, new LinearLayout.LayoutParams(-1, dp(12))); space(side, 8); left = text("", 15, TEXT, false); side.addView(left);
            }
            space(side, 20); if (CLOUD.equals(State.task)) { button("Play without waiting", false, this::skip); return; }
            button("Stop", false, () -> startService(new Intent(this, Work.class).setAction(Work.STOP))); return;
        }
        if (clash != null) {
            head("Which save do you want to keep?", "This device and Steam Cloud have different saves. A copy of the other one is kept in Documents/OpenHex/Save backups.");
            button("Steam Cloud: " + when(clash.cloud) + (clash.machine.isEmpty() ? "" : ", from " + clash.machine), clash.cloud >= clash.here, () -> cloud(CloudSave.CLOUD));
            button("This device: " + when(clash.here), clash.cloud < clash.here, () -> cloud(CloudSave.HERE));
            button("Decide later, and play with this device's", false, () -> { clash = null; play(); }); return;
        }
        if (State.error != null) { side.addView(text(State.error, 16, BAD, false)); space(side, 16); }
        if (State.note != null) { side.addView(text(State.note, 16, GOOD, false)); space(side, 16); }
        List<File> l = files.places();
        if (!game) {
            head(half ? "Continue getting the game" : "Get the game", "You need to own Sonic Lost World on Steam. The download is about 8 GB. You sign in by scanning a code with the Steam app, so your password never enters this app.");
            button(half ? "Continue with Steam" : "Download from Steam", true, () -> work(Work.DOWNLOAD, null));
            button("Copy from a folder or drive", false, () -> { job = Work.FOLDER; pick(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)); });
            if (!Environment.isExternalStorageManager()) button("Use a copy already on this device", false, this::access);
            if (l.size() > 1 && !half) button("Save to: " + placeName(l.get(place)), false, () -> place = (place + 1) % l.size());
        } else if (!built) {
            head("Build the game", "This turns the game's program into code for this device. It happens once, takes roughly 10 to 20 minutes, and makes the device warm. Keep it on its charger.");
            button(new File(files.tools(), "work/gen/.complete").exists() ? "Continue building" : "Build", true, () -> work(Work.BUILD, null));
        } else {
            head("Ready to play", "From now on the app's icon starts the game. The picture's settings are in the game: Options, Video. To come back here, hold the icon and choose Setup. Logs are in Documents/OpenHex.");
            button("Play", true, this::start);
            if (new Token(this).name() == null) button("Sign in to Steam to sync your save", false, () -> work(Work.CLOUD, null));
            else { boolean on = Cloud.on(this); button("Steam Cloud saves: " + (on ? "on" : "off"), false, () -> { Cloud.set(this, !on); shown = ""; }); }
        }
        Token t = new Token(this); if (t.name() != null) button("Sign out of Steam (" + t.name() + ")", false, () -> { t.clear(); shown = ""; });
    }
    // the controller's A button presses the highlighted button
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getKeyCode() != KeyEvent.KEYCODE_BUTTON_A) return super.dispatchKeyEvent(e);
        View f = getCurrentFocus(); if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0 && f instanceof Button) f.performClick(); return true;
    }
    private void work(String what, Uri uri) { State.error = null; State.note = null; State.task = what; State.step("Starting", ""); Work.start(this, what, files.places().get(place).getPath(), uri);
    }
    private void pick(Intent i) { try { startActivityForResult(i, 7); } catch (ActivityNotFoundException e) { State.error = "This device has no file picker."; } }
    @Override protected void onActivityResult(int r, int ok, Intent i) { super.onActivityResult(r, ok, i); if (r == 7 && ok == RESULT_OK && i != null && i.getData() != null && job != null) work(job, i.getData()); }
    @Override protected void onSaveInstanceState(Bundle b) { super.onSaveInstanceState(b); b.putString("job", job); }
    @Override protected void onRestoreInstanceState(Bundle b) { super.onRestoreInstanceState(b); job = b.getString("job"); }
    private void play() { try { files.choose(files.game()); } catch (java.io.IOException e) { Journal.w("game folder", e); } startActivity(new Intent(this, OpenHexActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish(); }

    private void here() { String q = State.qr; if (q != null) try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(q)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (ActivityNotFoundException e) { Journal.w("no app for the sign-in link", e); } }
    private void access() { try { startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName()))); } catch (ActivityNotFoundException e) { startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); } }
    private String placeName(File f) { boolean card = f.getPath().startsWith("/storage/") && !f.getPath().startsWith("/storage/emulated"); return (card ? "SD card" : f.getPath().startsWith("/storage/") ? "shared storage" : "internal storage") + " (" + Files.gb(Files.free(f)) + " free)"; }
    private static Bitmap qr(String s) {
        try { BitMatrix m = new QRCodeWriter().encode(s, BarcodeFormat.QR_CODE, 600, 600, Collections.singletonMap(com.google.zxing.EncodeHintType.MARGIN, 1)); int w = m.getWidth(), h = m.getHeight(); int[] p = new int[w * h]; for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) p[y * w + x] = m.get(x, y) ? Color.BLACK : Color.WHITE; return Bitmap.createBitmap(p, w, h, Bitmap.Config.ARGB_8888); }
        catch (Exception e) { return null; }
    }
    // ---- small building blocks ----
    private int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private void space(LinearLayout l, int n) { l.addView(new View(this), new LinearLayout.LayoutParams(1, dp(n))); }
    private TextView text(String s, int size, int color, boolean bold) { TextView t = new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color); t.setLineSpacing(0, 1.15f); if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); return t; }
    private void head(String a, String b) { side.addView(text(a, 21, TEXT, true)); space(side, 8); side.addView(text(b, 15, DIM, false)); space(side, 20); }
    private GradientDrawable round(int color, int r, int line) { GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(r)); if (line != 0) g.setStroke(dp(3), line); return g; }
    private void step(int n, String name, boolean done, boolean now) {
        LinearLayout r = new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL); TextView c = text(done ? "✓" : "" + n, 16, done || now ? Color.WHITE : DIM, true); c.setGravity(Gravity.CENTER); c.setBackground(round(done ? 0xFF2F7D57 : now ? ACCENT : 0xFF2A303A, 18, 0));
        r.addView(c, dp(36), dp(36)); TextView t = text(name, 18, now || done ? TEXT : DIM, now); t.setPadding(dp(14), 0, 0, 0); r.addView(t); r.setContentDescription(name + (done ? ", done" : now ? ", next" : ", later")); steps.addView(r); space(steps, 14);
    }
    private void button(String s, boolean main, Runnable go) {
        Button b = new Button(this); b.setText(s); b.setAllCaps(false); b.setTextSize(17); b.setTextColor(TEXT); b.setMinHeight(dp(52)); b.setStateListAnimator(null); int color = main ? ACCENT : 0xFF2A303A;
        StateListDrawable d = new StateListDrawable(); d.addState(new int[]{android.R.attr.state_pressed}, round(main ? 0xFF2558B8 : 0xFF3A4250, 12, Color.WHITE)); d.addState(new int[]{android.R.attr.state_focused}, round(color, 12, Color.WHITE)); d.addState(new int[]{}, round(color, 12, 0)); b.setBackground(d);
        b.setOnClickListener(v -> { go.run(); refresh(); }); LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.bottomMargin = dp(10); side.addView(b, p); if (main) b.post(b::requestFocusFromTouch);
    }
}
