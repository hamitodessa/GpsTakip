package com.hamit;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

public final class GpsTokenStore {
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");

    private GpsTokenStore() {}

    private static String alias(boolean test) {
        return test ? "obs_gps_test_v1" : "obs_gps_prod_v1";
    }

    private static AtomicFile file(Context context, boolean test) {
        return new AtomicFile(new File(context.getNoBackupFilesDir(),
                test ? "gps_token_test.bin" : "gps_token_prod.bin"));
    }

    private static SecretKey key(boolean test, boolean create) throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(alias(test), null);
        if (existing != null || !create) return existing;

        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(alias(test),
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return generator.generateKey();
    }

    public static boolean valid(String token) {
        return token != null && TOKEN.matcher(token).matches();
    }

    public static synchronized void save(Context context, boolean test, String token) throws Exception {
        if (!valid(token)) throw new IllegalArgumentException("Geçersiz cihaz anahtarı.");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key(test, true));
        byte[] iv = cipher.getIV();
        byte[] encrypted = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
        AtomicFile target = file(context, test);
        FileOutputStream output = target.startWrite();
        try {
            output.write(iv.length);
            output.write(iv);
            output.write(encrypted);
            target.finishWrite(output);
        } catch (Exception e) {
            target.failWrite(output);
            throw e;
        }
    }

    public static synchronized String read(Context context, boolean test) throws Exception {
        AtomicFile source = file(context, test);
        if (!source.getBaseFile().exists()) return null;
        byte[] data = source.readFully();
        if (data.length < 30 || data.length > 256) return null;
        int ivLength = data[0] & 0xff;
        if (ivLength != 12 || data.length <= 1 + ivLength + 16) return null;
        SecretKey key = key(test, false);
        if (key == null) return null;
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key,
                new GCMParameterSpec(128, Arrays.copyOfRange(data, 1, 1 + ivLength)));
        byte[] bytes = cipher.doFinal(Arrays.copyOfRange(data, 1 + ivLength, data.length));
        try {
            String token = new String(bytes, StandardCharsets.UTF_8);
            return valid(token) ? token : null;
        } finally {
            Arrays.fill(bytes, (byte) 0);
        }
    }
}
