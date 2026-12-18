// OpenHex's game activity: SDL's, running SDL_main from the game library the builder made on this phone
// (BuilderActivity: files/game/libmain.so, translated and compiled from the player's own slw.exe).
package io.github.bittahbandit1.openhex;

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
}
