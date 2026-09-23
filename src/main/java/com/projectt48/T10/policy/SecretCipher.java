package com.projectt48.T10.policy;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.functions.LocalFiles;
import com.projectt48.T10.records.DbCredentials;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Reusable AES/GCM symmetric cipher for secrets that must stay decryptable (unlike a user password,
 * which is hashed via {@link PasswordHasher} and never read back).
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

    /** Encrypts a plaintext value. */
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

    /** Decrypts a value produced by {@link #encrypt(String)}. */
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

    /**
     * Marks a value produced by {@link #seal}, so a reader tells it from a value stored in clear.
     */
    public static final String SEALED_PREFIX = "t10-sealed:";

    /**
     * Encrypts a value for storage, marked as sealed — for a file or a system property a value in
     * clear must never reach.
     */
    public static String seal(String plainValue) {
        if (plainValue == null || isSealed(plainValue)) {
            return plainValue;
        }
        return SEALED_PREFIX + encrypt(plainValue);
    }

    /** Whether this value was produced by {@link #seal}. */
    public static boolean isSealed(String value) {
        return value != null && value.startsWith(SEALED_PREFIX);
    }

    /**
     * The value {@link #seal} was given; a value not sealed is returned as it is.
     *
     * @throws IllegalStateException if the sealed value does not decrypt
     */
    public static String unseal(String value) {
        if (!isSealed(value)) {
            return value;
        }
        String encrypted = value.substring(SEALED_PREFIX.length());
        String decrypted = decrypt(encrypted);
        // decrypt() hands back what it could not decrypt
        if (decrypted.equals(encrypted)) {
            throw new IllegalStateException("[T10] Valeur scellée indéchiffrable : la clé " + KEY_FILE_NAME
                    + " a changé, ou la valeur a été modifiée.");
        }
        return decrypted;
    }

    private static SecretKeySpec masterKey() throws Exception {
        SecretKeySpec key = cachedKey;
        if (key == null) {
            synchronized (SecretCipher.class) {
                key = cachedKey;
                if (key == null) {
                    DbCredentials credentials = LocalFiles.generatePasswordBase(CommonDir.configurationT10, KEY_FILE_NAME, null);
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