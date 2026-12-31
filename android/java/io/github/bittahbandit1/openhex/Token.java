package io.github.bittahbandit1.openhex;

import android.content.*;
import android.security.keystore.*;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** Keeps the Steam sign-in (account name and Steam's sign-in token, never a password), locked with a key that stays in the device's keystore. */
final class Token {
    private static final String KEY = "steam"; private final SharedPreferences p;
    Token(Context c) { p = c.getSharedPreferences("steam", 0); }
    private static SecretKey key() throws Exception {
        KeyStore k = KeyStore.getInstance("AndroidKeyStore"); k.load(null);
        if (k.containsAlias(KEY)) return (SecretKey) k.getKey(KEY, null);
        KeyGenerator g = KeyGenerator.getInstance("AES", "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT).setBlockModes("GCM").setEncryptionPaddings("NoPadding").build());
        return g.generateKey();
    }
    void save(String name, String token) {
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key()); byte[] d = c.doFinal(token.getBytes(StandardCharsets.UTF_8));
            p.edit().putString("name", name).putString("iv", Base64.encodeToString(c.getIV(), 2)).putString("token", Base64.encodeToString(d, 2)).apply();
        } catch (Exception e) { clear(); }   // not kept: sign in again next time
    }
    /** Steam allows one session per account, home network and number, so every installation needs its own. */
    int session(boolean renew) { int n = p.getInt("session", 0); if (n == 0 || renew) { n = 1 + new java.security.SecureRandom().nextInt(Integer.MAX_VALUE - 1); p.edit().putInt("session", n).apply(); } return n; }
    String name() { return p.getString("name", null); }
    String token() {
        try {
            if (p.getString("token", null) == null) return null;
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(p.getString("iv", ""), 2)));
            return new String(c.doFinal(Base64.decode(p.getString("token", ""), 2)), StandardCharsets.UTF_8);
        } catch (Exception e) { clear(); return null; }
    }
    void clear() { p.edit().remove("name").remove("iv").remove("token").remove("worked").remove("refused").apply(); }   // the session number and the waiting time stay
    /** When Steam refuses sign-ins for a while: how often it did, and when to try again. Kept, so starting over does not shorten the wait. */
    long until() { return p.getLong("until", 0); }
    int refused() { return p.getInt("refused", 0); }
    boolean worked() { return p.getBoolean("worked", false); }
    void refused(int n, long until) { p.edit().putInt("refused", n).putLong("until", until).apply(); }
    void accepted() { p.edit().putBoolean("worked", true).remove("refused").remove("until").apply(); }
    /** What Steam says about the sign-in token: its purpose and dates. Without the account or the token itself. */
    static String about(String t) {
        try { org.json.JSONObject o = new org.json.JSONObject(new String(Base64.decode(t.split("\\.")[1], Base64.URL_SAFE), StandardCharsets.UTF_8)); long now = System.currentTimeMillis() / 1000;
            return "for " + o.opt("aud") + ", valid from " + (o.optLong("nbf") - now) + " s to " + (o.optLong("exp") - now) / 86400 + " days from now"; }
        catch (Exception e) { return "not readable"; }
    }
}
