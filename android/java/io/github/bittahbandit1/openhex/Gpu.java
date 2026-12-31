package io.github.bittahbandit1.openhex;

import android.content.Context;
import android.graphics.*;
import android.os.*;
import android.widget.*;
import java.io.File;
import java.util.Locale;

/** The Vulkan driver the game runs on, and its frame rate (android/gpu/gpu.cpp). */
final class Gpu {
    private Gpu() { }
    private static native boolean start(String libraries, boolean turnip);
    private static native int frames();
    /** Turnip is for Adreno graphics only. */
    static boolean adreno() { return new File("/dev/kgsl-3d0").exists(); }
    /**
     * Before SDL starts. The game's own menu chooses the driver, so a Turnip that doesn't get as far as that menu must not be tried
     * twice: a start with it leaves a mark until the game has drawn for a while, and a start that finds one goes back.
     */
    static void start(Context c, Files files) {
        System.loadLibrary("openhex_gpu"); boolean turnip = files.on("turnip") && adreno();
        if (turnip && files.on("turnip_trying")) { turnip = false; files.set("turnip", false); Toast.makeText(c, "The Turnip driver did not start the game last time. Using the built-in one.", Toast.LENGTH_LONG).show(); }
        files.set("turnip_trying", turnip);
        if (turnip) { Handler h = new Handler(Looper.getMainLooper()); h.postDelayed(new Runnable() { @Override public void run() { if (frames() > 600) files.set("turnip_trying", false); else h.postDelayed(this, 1000); } }, 1000); }
        start(c.getApplicationInfo().nativeLibraryDir, turnip);
    }

    /** Frames per second over the last half second or so, at the top of the screen. */
    static final class Counter extends TextView {
        private int last = -1; private long at;
        private final Runnable tick = new Runnable() {
            @Override public void run() {
                int n = frames(); long t = SystemClock.elapsedRealtimeNanos();
                if (last >= 0) setText(String.format(Locale.US, "%.0f FPS", (n - last) * 1e9 / (t - at)));
                last = n; at = t; postDelayed(this, 500);
            }
        };
        Counter(Context c) {
            super(c); setTextSize(12); setTextColor(Color.WHITE); setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL)); setShadowLayer(4, 0, 0, Color.BLACK);
            setFontFeatureSettings("tnum"); int p = (int) (4 * getResources().getDisplayMetrics().density); setPadding(p, p / 4, p, p / 4);
        }
        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); post(tick); }
        @Override protected void onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow(); }
    }
}
