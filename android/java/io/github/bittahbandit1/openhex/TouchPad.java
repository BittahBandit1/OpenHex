package io.github.bittahbandit1.openhex;

import android.content.Context;
import android.graphics.*;
import android.hardware.input.InputManager;
import android.os.*;
import android.view.*;
import java.util.*;
import org.libsdl.app.SDLControllerManager;

/**
 * An on-screen controller in the Xbox layout, over the game while no real controller is connected. To the game it is one more
 * controller: it is registered with SDL as an Android game controller, so the game library knows nothing about it.
 */
final class TouchPad extends View implements InputManager.InputDeviceListener {
    private static final int ID = 0x4F48;                       // our device number for SDL (Android's own count up from 0)
    private static final int BUTTONS = 0x7FDF, AXES = 0x3F;     // SDL_GamepadButton bits 0-14 without Guide; two sticks and two triggers
    private static final int LT = -1, RT = -2;                  // (triggers are axes, not keys)

    private static final class Button {
        final String label; final int key, color; final boolean pill; float x, y, r; boolean down, locked; long tapped;
        Button(String label, int key, int color, boolean pill) { this.label = label; this.key = key; this.color = color; this.pill = pill; }
        boolean on() { return down || locked; }
    }
    private static final class Stick { float x, y, r, cx, cy, dx, dy; }
    /** What a finger holds, from the moment it lands until it lifts. */
    private static final class Finger { Button button; Stick stick; boolean face, dpad; }

    private final Button a = new Button("A", KeyEvent.KEYCODE_BUTTON_A, 0xFF7ED957, false), b = new Button("B", KeyEvent.KEYCODE_BUTTON_B, 0xFFFF6B5E, false),
        x = new Button("X", KeyEvent.KEYCODE_BUTTON_X, 0xFF5EB1FF, false), y = new Button("Y", KeyEvent.KEYCODE_BUTTON_Y, 0xFFFFD84D, false),
        lb = new Button("LB", KeyEvent.KEYCODE_BUTTON_L1, Color.WHITE, true), rb = new Button("RB", KeyEvent.KEYCODE_BUTTON_R1, Color.WHITE, true),
        lt = new Button("LT", LT, Color.WHITE, true), rt = new Button("RT", RT, Color.WHITE, true),
        back = new Button("Back", KeyEvent.KEYCODE_BUTTON_SELECT, Color.WHITE, false), start = new Button("Start", KeyEvent.KEYCODE_BUTTON_START, Color.WHITE, false),
        l3 = new Button("L3", KeyEvent.KEYCODE_BUTTON_THUMBL, Color.WHITE, false), r3 = new Button("R3", KeyEvent.KEYCODE_BUTTON_THUMBR, Color.WHITE, false);
    private final Button[] all = {a, b, x, y, lb, rb, lt, rt, back, start, l3, r3}, face = {a, b, x, y};
    private static final int[] DPAD = {KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT};
    private final boolean[] dpad = new boolean[4]; private float dpadX, dpadY, dpadR;
    private final Stick left = new Stick(), right = new Stick();
    private final Map<Integer, Finger> fingers = new HashMap<>();
    private final Set<Integer> sent = new HashSet<>();          // keys SDL knows as down
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG), text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path cross = new Path(); private final RectF box = new RectF();
    private final Handler ui = new Handler(Looper.getMainLooper()); private final InputManager inputs; private final boolean always; private boolean shown, running; private float u = 1;

    /** always: for tests on devices with built-in controls (am start ... --ez touch true); the real ones are taken away from SDL. */
    TouchPad(Context c, boolean always) {
        super(c); this.always = always; inputs = c.getSystemService(InputManager.class); setVisibility(GONE);
        line.setStyle(Paint.Style.STROKE); text.setTextAlign(Paint.Align.CENTER); text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
    }

    // ---- shown only while no controller is connected ----
    static boolean isController(InputDevice d) {
        if (d == null || d.getId() < 0) return false;
        int s = d.getSources(); boolean pad = (s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD, stick = (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK;
        return (pad || stick) && d.hasKeys(KeyEvent.KEYCODE_BUTTON_A)[0];   // (some phones list a fingerprint reader or a remote as a gamepad)
    }
    static boolean controllerConnected() { for (int id : InputDevice.getDeviceIds()) if (isController(InputDevice.getDevice(id))) return true; return false; }
    @Override public void onInputDeviceAdded(int id) { update(); }
    @Override public void onInputDeviceRemoved(int id) { update(); }
    @Override public void onInputDeviceChanged(int id) { update(); }
    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); inputs.registerInputDeviceListener(this, ui); running = true; ui.postDelayed(tick, 2000); update(); }
    @Override protected void onDetachedFromWindow() { running = false; ui.removeCallbacks(tick); inputs.unregisterInputDeviceListener(this); super.onDetachedFromWindow(); }
    private void update() {
        boolean want = always || !controllerConnected(); if (want == shown) return;
        shown = want; release(); setVisibility(want ? VISIBLE : GONE);
        if (!want) SDLControllerManager.nativeRemoveJoystick(ID);        // at once: the real controller then becomes the first one
    }
    /** Keeps SDL's side in step: SDL takes the controller only once it has started, and takes no input until the game has opened it. */
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!running) return;
            if (shown) {
                if (always) for (int id : InputDevice.getDeviceIds()) if (isController(InputDevice.getDevice(id))) SDLControllerManager.nativeRemoveJoystick(id);
                SDLControllerManager.nativeAddJoystick(ID, "OpenHex touch controls", "openhex-touch", 0, 0, BUTTONS, 6, AXES, 0, false); axes(); ui.postDelayed(TouchPad.this::axes, 100);
            }
            ui.postDelayed(this, 1000);
        }
    };

    // ---- to the game ----
    private void axes() {
        if (!shown) return;
        float[] v = {left.dx, left.dy, right.dx, right.dy, lt.on() ? 1 : -1, rt.on() ? 1 : -1};
        for (int i = 0; i < 6; i++) SDLControllerManager.onNativeJoy(ID, i, v[i]);
    }
    private void send() {
        Set<Integer> now = new HashSet<>();
        for (Button k : all) if (k.key > 0 && k.down) now.add(k.key);
        for (int i = 0; i < 4; i++) if (dpad[i]) now.add(DPAD[i]);
        for (int k : sent) if (!now.contains(k)) SDLControllerManager.onNativePadUp(ID, k);
        for (int k : now) if (!sent.contains(k)) SDLControllerManager.onNativePadDown(ID, k);
        sent.clear(); sent.addAll(now); axes(); invalidate();
    }
    /** Lets go of everything (the game went to the background, or a controller took over). */
    void release() {
        fingers.clear(); for (Button k : all) k.down = k.locked = false; Arrays.fill(dpad, false);
        for (Stick s : new Stick[]{left, right}) { s.dx = s.dy = 0; s.cx = s.x; s.cy = s.y; }
        send();
    }

    // ---- touch ----
    private Button nearest(Button[] of, float px, float py, float slack) {
        Button best = null; float d = Float.MAX_VALUE;
        for (Button k : of) { float t = k.pill ? k.r * 0.6f : 0, q = (float) Math.hypot(px - k.x, Math.max(0, Math.abs(py - k.y) - t)) / k.r; if (q < slack && q < d) { d = q; best = k; } }
        return best;
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        int n = e.getActionIndex(), id = e.getPointerId(n);
        switch (e.getActionMasked()) {
        case MotionEvent.ACTION_DOWN: fingers.clear();   // fall through
        case MotionEvent.ACTION_POINTER_DOWN: { Finger f = land(e.getX(n), e.getY(n), e.getEventTime()); if (f != null) fingers.put(id, f); break; }
        case MotionEvent.ACTION_POINTER_UP: fingers.remove(id); break;
        case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL: fingers.clear(); break;
        default: break;
        }
        for (Button k : all) k.down = false;
        Arrays.fill(dpad, false); boolean l = false, r = false;
        for (int i = 0; i < e.getPointerCount(); i++) {
            Finger f = fingers.get(e.getPointerId(i)); if (f == null) continue; float px = e.getX(i), py = e.getY(i);
            if (f.stick != null) { move(f.stick, px, py); if (f.stick == left) l = true; else r = true; }
            else if (f.dpad) {   // eight directions
                float dx = px - dpadX, dy = py - dpadY, m = (float) Math.hypot(dx, dy); if (m < dpadR * 0.22f) continue;
                dpad[0] = dy < -m * 0.38f; dpad[1] = dy > m * 0.38f; dpad[2] = dx < -m * 0.38f; dpad[3] = dx > m * 0.38f;
            }
            else if (f.face) { Button k = nearest(face, px, py, 1.7f); if (k != null) k.down = true; }   // a thumb can roll from one to the next
            else f.button.down = true;
        }
        if (!l) { left.dx = left.dy = 0; left.cx = left.x; left.cy = left.y; }
        if (!r) { right.dx = right.dy = 0; right.cx = right.x; right.cy = right.y; }
        send(); return true;   // (all touches: the game would take them for mouse clicks)
    }
    private Finger land(float px, float py, long when) {
        Finger f = new Finger(); Button k = nearest(all, px, py, 1.35f);
        if (k == a || k == b || k == x || k == y) { f.face = true; return f; }
        if (k != null) {
            if (k == lt || k == rt) {   // two quick taps keep a trigger held (running, with the thumb free to jump); the next tap lets go
                if (k.locked) { k.locked = false; k.tapped = 0; } else if (when - k.tapped < 300) k.locked = true; else k.tapped = when;
            }
            f.button = k; return f;
        }
        if (Math.hypot(px - dpadX, py - dpadY) < dpadR * 1.25f) { f.dpad = true; return f; }
        for (Stick s : new Stick[]{left, right}) if (Math.hypot(px - s.x, py - s.y) < s.r * 1.6f) {
            float m = (float) Math.hypot(px - s.x, py - s.y);   // near its middle the stick starts from where the thumb landed, so it doesn't jump
            s.cx = m < s.r * 0.5f ? px : s.x; s.cy = m < s.r * 0.5f ? py : s.y; f.stick = s; return f;
        }
        return null;
    }
    private static void move(Stick s, float px, float py) {
        float dx = (px - s.cx) / (s.r * 0.8f), dy = (py - s.cy) / (s.r * 0.8f), m = (float) Math.hypot(dx, dy); if (m > 1) { dx /= m; dy /= m; }
        s.dx = dx; s.dy = dy;
    }

    // ---- looks ----
    @Override public WindowInsets onApplyWindowInsets(WindowInsets i) { place(); return super.onApplyWindowInsets(i); }
    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { place(); }
    private static void put(Button k, float x, float y, float r) { k.x = x; k.y = y; k.r = r; }
    private void place() {
        int w = getWidth(), h = getHeight(); if (w == 0 || h == 0) return;
        float dp = getResources().getDisplayMetrics().density; u = Math.min(h / 432f, dp * 1.25f);   // thumb-sized: a phone's height, no larger than that on a tablet
        float l = 0, r = w; WindowInsets in = getRootWindowInsets(); DisplayCutout cut = in == null ? null : in.getDisplayCutout();
        if (cut != null) { l += cut.getSafeInsetLeft(); r -= cut.getSafeInsetRight(); }
        left.x = l + 112 * u; left.y = h - 178 * u; left.r = 60 * u; right.x = r - 232 * u; right.y = h - 72 * u; right.r = 50 * u;
        dpadX = l + 232 * u; dpadY = h - 72 * u; dpadR = 52 * u;
        float fx = r - 112 * u, fy = h - 178 * u, g = 48 * u, fr = 27 * u; put(a, fx, fy + g, fr); put(b, fx + g, fy, fr); put(x, fx - g, fy, fr); put(y, fx, fy - g, fr);
        // upright at the very edges: at 16:9 the game's lives, rings and score start right next to them
        put(lt, l + 34 * u, 50 * u, 22 * u); put(lb, l + 34 * u, 130 * u, 22 * u); put(rt, r - 34 * u, 50 * u, 22 * u); put(rb, r - 34 * u, 130 * u, 22 * u);
        put(back, w / 2f - 40 * u, 34 * u, 18 * u); put(start, w / 2f + 40 * u, 34 * u, 18 * u);
        put(l3, l + 232 * u, h - 150 * u, 17 * u); put(r3, r - 232 * u, h - 150 * u, 17 * u);   // (the corners have the game's item buttons)
        float t = dpadR * 0.34f, q = dpadR, X = dpadX, Y = dpadY; cross.reset(); cross.moveTo(X - t, Y - q);
        float[][] p = {{t, -q}, {t, -t}, {q, -t}, {q, t}, {t, t}, {t, q}, {-t, q}, {-t, t}, {-q, t}, {-q, -t}, {-t, -t}}; for (float[] c : p) cross.lineTo(X + c[0], Y + c[1]); cross.close();
        line.setStrokeWidth(1.6f * u); line.setPathEffect(null); line.setStrokeJoin(Paint.Join.ROUND); release();
        setSystemGestureExclusionRects(Collections.singletonList(new Rect(0, 0, w, h)));   // no "back" from a thumb near the edge
    }
    private static int alpha(int color, int a) { return (color & 0xFFFFFF) | a << 24; }
    private void paint(boolean on) { fill.setColor(on ? 0x99FFFFFF : 0x40101418); line.setColor(on ? 0xE6FFFFFF : 0x80FFFFFF); }
    @Override protected void onDraw(Canvas c) {
        for (Stick s : new Stick[]{left, right}) {
            boolean on = s.dx != 0 || s.dy != 0; paint(false); c.drawCircle(s.cx, s.cy, s.r, fill); c.drawCircle(s.cx, s.cy, s.r, line);
            paint(on); if (!on) fill.setColor(0x59FFFFFF); c.drawCircle(s.cx + s.dx * s.r * 0.6f, s.cy + s.dy * s.r * 0.6f, s.r * 0.48f, fill);
        }
        paint(false); c.drawPath(cross, fill); c.drawPath(cross, line); fill.setColor(0x99FFFFFF); float t = dpadR * 0.34f, m = dpadR * 0.67f;
        int[][] way = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}}; for (int i = 0; i < 4; i++) if (dpad[i]) c.drawCircle(dpadX + way[i][0] * m, dpadY + way[i][1] * m, t * 0.8f, fill);
        for (Button k : all) {
            paint(k.on());
            if (k.pill) { box.set(k.x - k.r, k.y - k.r * 1.6f, k.x + k.r, k.y + k.r * 1.6f); c.drawRoundRect(box, k.r, k.r, fill); c.drawRoundRect(box, k.r, k.r, line); }
            else { c.drawCircle(k.x, k.y, k.r, fill); if (k.color != Color.WHITE) line.setColor(alpha(k.color, k.on() ? 0xFF : 0xB0)); c.drawCircle(k.x, k.y, k.r, line); }
            float s = k.r * 0.36f; line.setColor(k.on() ? 0xFF20242A : 0xD9FFFFFF);
            if (k == start) for (int i = -1; i <= 1; i++) c.drawLine(k.x - s, k.y + i * s * 0.8f, k.x + s, k.y + i * s * 0.8f, line);
            else if (k == back) { c.drawRect(k.x - s, k.y - s, k.x + s * 0.4f, k.y + s * 0.4f, line); c.drawRect(k.x - s * 0.4f, k.y - s * 0.4f, k.x + s, k.y + s, line); }
            else { text.setColor(k.on() ? 0xFF20242A : alpha(k.color, 0xE6)); text.setTextSize(k.r * (k.label.length() == 1 ? 1.0f : 0.8f)); c.drawText(k.label, k.x, k.y - (text.ascent() + text.descent()) / 2, text); }
        }
    }
}
