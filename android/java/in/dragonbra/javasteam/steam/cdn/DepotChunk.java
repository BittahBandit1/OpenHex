package in.dragonbra.javasteam.steam.cdn;

import in.dragonbra.javasteam.types.ChunkData;
import in.dragonbra.javasteam.util.*;
import in.dragonbra.javasteam.util.stream.MemoryStream;
import java.io.IOException;
import java.security.*;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.*;

/**
 * Takes the place of JavaSteam's class of the same name (the first one in the app wins): decrypts and unpacks one piece of a download.
 * The original does all of it in Java, which held downloads to about 100 Mbit/s; this uses the processor's AES and 7-Zip's LZMA decoder.
 */
public final class DepotChunk {
    public static final DepotChunk INSTANCE = new DepotChunk();
    static { System.loadLibrary("openhex_unpack"); }
    private DepotChunk() { }
    private static native int lzma(byte[] in, int length, byte[] out);
    private static final Provider FAST = Security.getProvider("AndroidOpenSSL");   // the default would be Bouncy Castle, in Java
    private static Cipher aes(String mode) throws GeneralSecurityException { return FAST != null ? Cipher.getInstance(mode, FAST) : Cipher.getInstance(mode); }

    public static int process(ChunkData info, byte[] data, byte[] out, byte[] key) throws IOException {
        if (out.length < info.getUncompressedLength()) throw new IllegalArgumentException("The destination buffer is too small");
        if (key.length != 32 || data.length < 32) throw new IllegalArgumentException("Wrong key or piece length");
        int n;
        try {
            SecretKeySpec k = new SecretKeySpec(key, "AES"); Cipher c = aes("AES/ECB/NoPadding"); c.init(Cipher.DECRYPT_MODE, k); byte[] iv = c.doFinal(data, 0, 16);
            c = aes("AES/CBC/PKCS5Padding"); c.init(Cipher.DECRYPT_MODE, k, new IvParameterSpec(iv)); byte[] b = new byte[data.length]; int got = c.doFinal(data, 16, data.length - 16, b);
            if (got < 16) throw new IOException("Not enough data in the piece");
            if (b[0] == 'V' && b[1] == 'Z' && b[2] == 'a') { n = lzma(b, got, out); if (n < 0) throw new IOException("LZMA error " + n); }
            else if (b[0] == 'V' && b[1] == 'S' && b[2] == 'Z' && b[3] == 'a') n = VZstdUtil.decompress(Arrays.copyOf(b, got), out, false);
            else if (b[0] == 'P' && b[1] == 'K' && b[2] == 3 && b[3] == 4) { try (MemoryStream m = new MemoryStream(b, 0, got)) { n = ZipUtil.decompress(m, out, false); } }
            else throw new IOException("Unknown packing " + Strings.toHex(Arrays.copyOf(b, 4)));
        } catch (GeneralSecurityException | RuntimeException e) { throw new IOException("Could not unpack piece " + Strings.toHex(info.getChunkID()) + ": " + e, e); }
        if (n != info.getUncompressedLength()) throw new IOException("The piece has the wrong size: " + n + ", not " + info.getUncompressedLength());
        if (Adler32.calculate(out, n) != info.getChecksum()) throw new IOException("The piece has the wrong checksum");
        return n;
    }
}
