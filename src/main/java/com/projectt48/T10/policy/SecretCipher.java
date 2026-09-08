package com.projectt48.T10.policy;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.functions.utilSave;
import com.projectt48.T10.records.DbCredentials;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Reusable AES/GCM symmetric cipher for secrets that must stay decryptable (unlike a user
 * password, which is hashed via {@link PasswordHasher} and never read back).
 *
 * Current uses: the TOTP secret (confUserRealm.twoFactorSecret, needed in clear to compute OTP
 * codes), and the remote DB password when passed through System Properties across isolated
 * ClassLoaders (AppLifecycleObserver).
 *
 * The master key is never hardcoded: it's derived from a secret generated/persisted locally via
 * the same mechanism used for H2 encryption credentials (utilSave / CommonDir.configurationDb),
 * avoiding a separate key-management channel.
 */
public final class SecretCipher {

    private static final String KEY_FILE_NAME = "T10secretMasterKey";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int GCM_TAG_LENGTH_BITS = 128;
    private static final int IV_LENGTH_BYTES = 12;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    private static volatile SecretKeySpec cachedKey;

    private SecretCipher() {
        // utility class, no instances
    }

    /**
     * Encrypts a plaintext value. Returns {@code null} if the input is {@code null}.
     */
    public static String encrypt(String plainValue) {
        if (plainValue == null) {
            return null;
        }
        try {
            byte[] iv = new byte[IV_LENGTH_BYTES];
            SECURE_RANDOM.nextBytes(iv);

            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.ENCRYPT_MODE, masterKey(), new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
            byte[] encrypted = cipher.doFinal(plainValue.getBytes(StandardCharsets.UTF_8));

            return Base64.getEncoder().encodeToString(iv) + "$" + Base64.getEncoder().encodeToString(encrypted);
        } catch (Exception e) {
            throw new IllegalStateException("Impossible de chiffrer la valeur.", e);
        }
    }

    /**
     * Decrypts a value produced by {@link #encrypt(String)}. Returns {@code null} if the input
     * is {@code null}. If the value doesn't match the expected encrypted format (e.g. legacy
     * plaintext data), it's returned as-is instead of throwing, for migration safety.
     */
    public static String decrypt(String storedValue) {
        if (storedValue == null) {
            return null;
        }
        String[] parts = storedValue.split("\\$");
        if (parts.length != 2) {
            return storedValue;
        }
        try {
            byte[] iv = Base64.getDecoder().decode(parts[0]);
            byte[] encrypted = Base64.getDecoder().decode(parts[1]);

            Cipher cipher = Cipher.getInstance(TRANSFORMATION);
            cipher.init(Cipher.DECRYPT_MODE, masterKey(), new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv));
            byte[] decrypted = cipher.doFinal(encrypted);

            return new String(decrypted, StandardCharsets.UTF_8);
        } catch (Exception e) {
            // Unexpected format (e.g. legacy plaintext containing a '$'): return as-is.
            return storedValue;
        }
    }

    private static SecretKeySpec masterKey() throws Exception {
        SecretKeySpec key = cachedKey;
        if (key == null) {
            synchronized (SecretCipher.class) {
                key = cachedKey;
                if (key == null) {
                    DbCredentials credentials = utilSave.generatePasswordBase(CommonDir.configurationT10, KEY_FILE_NAME, null);
                    MessageDigest sha256 = MessageDigest.getInstance("SHA-256");
                    byte[] keyBytes = sha256.digest(
                            (credentials.filePasswordHex() + credentials.userPassword()).getBytes(StandardCharsets.UTF_8));
                    key = new SecretKeySpec(keyBytes, "AES");
                    cachedKey = key;
                }
            }
        }
        return key;
    }
}