package com.projectt48.T10.policy;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.HashVaultDataBase;
import com.projectt48.T10.internal.SecretState;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.enumClass.enumTypeHash;
import com.projectt48.globalEncryptCore.model.hashOutput;
import com.projectt48.globalEncryptCore.model.parameterHash;
import com.projectt48.globalEncryptVector.api.globalEncrypt;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;

/** Password/secret hashing via GlobalEncrypt (globalEncryptVector). */
public final class PasswordHasher {

    // Previous fixed defaults, kept as the values callers use unless they choose otherwise.
    public static final enumLevel DEFAULT_LEVEL = enumLevel.high;
    public static final enumTypeHash DEFAULT_TYPE_HASH = enumTypeHash.PBKDF2;

    // Every Nth successful verification of a given idHash rehashes it in place (fresh
    // salt/derivation, same idHash
    private static final long REHASH_EVERY_N_VERIFICATIONS = 15;

    // Timing-attack neutralization dummy (see UserDataBase's caller)
    private static final hashOutput DUMMY_HASH_OUTPUT = globalEncrypt.generateHashDataModel(
            new parameterHash("T10-timing-normalization-dummy-value", DEFAULT_LEVEL, DEFAULT_TYPE_HASH));

    private static final SecureRandom RANDOM = new SecureRandom();

    private PasswordHasher() {
        // utility class, no instances
    }

    /**
     * Hashes rawValue and stores the result in the vault under a freshly generated idHash — that
     * idHash is what the caller persists in its own column in place of the old hashData string.
     */
    public static String hash(DbManager dbManager, String rawValue, enumLevel level, enumTypeHash typeHash) {
        if (rawValue == null) {
            throw new IllegalArgumentException("The value to hash cannot be null.");
        }
        hashOutput output = globalEncrypt.generateHashDataModel(new parameterHash(rawValue, level, typeHash));
        new HashVaultDataBase(dbManager).store(output);
        return output.idHash();
    }

    /**
     * Verifies rawValue against the hash stored under idHash. A hash the vault lost (or the marker
     * written in its place, SecretState#MARKER) never verifies — and costs the same time as one that
     * does not match, so a broken account cannot be told from a wrong password.
     */
    public static boolean verify(DbManager dbManager, String rawValue, String idHash) {
        if (rawValue == null || idHash == null || idHash.isBlank()) {
            return false;
        }
        HashVaultDataBase vault = new HashVaultDataBase(dbManager);
        Optional<HashVaultDataBase.Loaded> stored = SecretState.isMarker(idHash) ? Optional.empty()
                : vault.loadForVerify(idHash);
        if (stored.isEmpty()) {
            verifyDummy(rawValue);
            return false;
        }
        if (stored.get().digest() != null) {
            return matchesDigest(rawValue, stored.get());
        }
        boolean ok = globalEncrypt.verifyHashModel(rawValue, stored.get().hash());
        if (ok) {
            long count = vault.incrementVerifyCount(idHash, stored.get().verifyCount());
            if (count >= REHASH_EVERY_N_VERIFICATIONS) {
                vault.rehash(stored.get(), globalEncrypt.rehashData(rawValue, stored.get().hash()));
            }
        }
        return ok;
    }

    // ===== Random secrets: an API token, a renewal token, a device's =====

    /**
     * Stores a random secret under its salted SHA-256: nothing can be guessed of a value nobody chose, so
     * the slow derivation a password asks would only slow every call down. Verified by {@link #verify},
     * as those stored derived before 0.0.192 still are.
     *
     * @return the idHash the caller keeps
     */
    public static String hashToken(DbManager dbManager, String token) {
        byte[] salt = new byte[16];
        RANDOM.nextBytes(salt);
        String encoded = Base64.getEncoder().encodeToString(salt);
        return new HashVaultDataBase(dbManager).storeDigest(encoded, digest(token, encoded));
    }

    /**
     * What {@link #verify} of a wrong token costs — a reading of the vault, a digest — for a token nothing
     * is stored of: the time taken does not say which exist.
     */
    public static void verifyDummyToken(DbManager dbManager, String token) {
        new HashVaultDataBase(dbManager).loadNothing();
        digest(token == null ? "" : token, "none");
    }

    private static boolean matchesDigest(String rawValue, HashVaultDataBase.Loaded stored) {
        return MessageDigest.isEqual(digest(rawValue, stored.salt()).getBytes(StandardCharsets.US_ASCII),
                stored.digest().getBytes(StandardCharsets.US_ASCII));
    }

    private static String digest(String value, String salt) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            sha.update(salt.getBytes(StandardCharsets.UTF_8));
            sha.update(value.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(sha.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /**
     * Runs a throwaway verification against a value that was never stored anywhere — see
     * UserDataBase's timing-attack neutralization (exactly one hash comparison always runs, real or
     * dummy, so an unknown idUser can't be distinguished from a wrong password by response time).
     */
    public static void verifyDummy(String rawValue) {
        globalEncrypt.verifyHashModel(rawValue, DUMMY_HASH_OUTPUT);
    }
}
