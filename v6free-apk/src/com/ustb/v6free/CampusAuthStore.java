package com.ustb.v6free;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Stores only the most recent successful campus credentials in app-private storage. */
public final class CampusAuthStore {

    private static final String PREFS = "campus_auth";
    private static final String KEY_USERNAME = "username";
    private static final String KEY_PASSWORD = "password";
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "v6free_campus_auth_v1";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";

    public static final class Credentials {
        public final String username;
        public final String password;

        Credentials(String username, String password) {
            this.username = username;
            this.password = password;
        }
    }

    private CampusAuthStore() {}

    public static Credentials load(Context ctx) {
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String username = prefs.getString(KEY_USERNAME, "");
        String password = "";
        String encrypted = prefs.getString(KEY_PASSWORD, "");
        if (!encrypted.isEmpty()) {
            try {
                password = decrypt(encrypted);
            } catch (Exception ignored) {
                prefs.edit().remove(KEY_PASSWORD).apply();
            }
        }
        return new Credentials(username, password);
    }

    public static boolean save(Context ctx, String username, String password) {
        try {
            String encrypted = encrypt(password);
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_USERNAME, username)
                    .putString(KEY_PASSWORD, encrypted)
                    .apply();
            return true;
        } catch (Exception ex) {
            AppLog.w("campus credential save failed: " + ex.getClass().getSimpleName());
            return false;
        }
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance(KEYSTORE);
        ks.load(null);
        java.security.Key existing = ks.getKey(KEY_ALIAS, null);
        if (existing instanceof SecretKey) {
            return (SecretKey) existing;
        }
        KeyGenerator generator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        generator.init(new KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build());
        return generator.generateKey();
    }

    private static String encrypt(String value) throws Exception {
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.ENCRYPT_MODE, key());
        byte[] iv = cipher.getIV();
        byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
        byte[] packed = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, packed, 0, iv.length);
        System.arraycopy(encrypted, 0, packed, iv.length, encrypted.length);
        return Base64.encodeToString(packed, Base64.NO_WRAP);
    }

    private static String decrypt(String packedText) throws Exception {
        byte[] packed = Base64.decode(packedText, Base64.NO_WRAP);
        if (packed.length < 13) {
            throw new IllegalArgumentException("encrypted value too short");
        }
        byte[] iv = new byte[12];
        byte[] encrypted = new byte[packed.length - iv.length];
        System.arraycopy(packed, 0, iv, 0, iv.length);
        System.arraycopy(packed, iv.length, encrypted, 0, encrypted.length);
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
        return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
    }
}
