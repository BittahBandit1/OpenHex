package in.dragonbra.javasteam.util;

/** Takes the place of JavaSteam's class of the same name (the first one in the app wins): the same sum, in native code. Starts at 0, not 1. */
public final class Adler32 {
    public static final Adler32 INSTANCE = new Adler32();
    static { System.loadLibrary("openhex_unpack"); }
    private Adler32() { }
    private static native int sum(int start, byte[] data, int length);
    public static int calculate(byte[] data) { return sum(0, data, data.length); }
    public static int calculate(int start, byte[] data) { return sum(start, data, data.length); }
    public static int calculate(byte[] data, int length) { return sum(0, data, length); }
}
