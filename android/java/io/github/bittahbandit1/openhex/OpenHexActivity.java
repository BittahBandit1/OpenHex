// OpenHex's game activity: SDL's, running SDL_main from the game library the builder made on this phone
// (Builder: files/game/libmain.so, translated and compiled from the player's own slw.exe).
package io.github.bittahbandit1.openhex;

import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.RelativeLayout;
import java.io.File;
import org.libsdl.app.SDLActivity;

public class OpenHexActivity extends SDLActivity {
    // (a development APK, make -f Makefile.android devapk, carries it ready-built among its own libraries)
    static File gameLibrary(android.content.Context c) {
        File dev = new File(c.getApplicationInfo().nativeLibraryDir, "libmain.so");
        return dev.exists() ? dev : new File(c.getFilesDir(), "game/libmain.so");
    }
    static boolean devBuild(android.content.Context c) { return new File(c.getApplicationInfo().nativeLibraryDir, "libmain.so").exists(); }

    @Override
    protected String[] getLibraries() { return new String[] { "SDL3" }; }

    @Override
    public void loadLibraries() {
        super.loadLibraries();
        System.load(gameLibrary(this).getAbsolutePath());
    }

    @Override
    protected String getMainSharedObject() { return gameLibrary(this).getAbsolutePath(); }

    private Files files; private TouchPad pad; private Gpu.Counter counter;
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (mLayout == null) return;   // (the game library could not be loaded: SDL shows why)
        files = new Files(this); Gpu.start(this, files);
        pad = new TouchPad(this, getIntent() != null && getIntent().getBooleanExtra("touch", false)); mLayout.addView(pad, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        counter(files.on("fps")); Cloud.begin(this);
    }
    /** To the home screen or another app: Android may end the game there without a word, so the save is uploaded now. */
    @Override
    protected void onStop() { super.onStop(); if (files != null) Cloud.left(this); }
    private void counter(boolean on) {
        if (!on) { if (counter != null) mLayout.removeView(counter); counter = null; return; }
        if (counter != null) return;
        RelativeLayout.LayoutParams top = new RelativeLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        top.addRule(RelativeLayout.CENTER_HORIZONTAL); counter = new Gpu.Counter(this); mLayout.addView(counter, top);
    }
    /** From the game's Options menu (src/slw_options.c): the frame rate display on or off. */
    @Override
    protected boolean onUnhandledMessage(int command, Object param) {
        if (command != 0x8001) return super.onUnhandledMessage(command, param);
        counter(param instanceof Integer && (Integer) param != 0); return true;
    }
    @Override
    public void onWindowFocusChanged(boolean focus) { super.onWindowFocusChanged(focus); if (focus) fullScreen(); else if (pad != null) pad.release(); }
    /** The whole screen, without the system's bars: started from Setup's Play button the window kept them, over the picture's top and bottom. */
    @SuppressWarnings("deprecation")
    private void fullScreen() {
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN); getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FORCE_NOT_FULLSCREEN);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }
}
