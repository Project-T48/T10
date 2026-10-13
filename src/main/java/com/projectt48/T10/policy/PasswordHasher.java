package com.projectt48.T10.policy;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.HashVaultDataBase;
import com.projectt48.T10.enums.SecretState;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.enumClass.enumTypeHash;
import com.projectt48.globalEncryptCore.model.hashOutput;
import com.projectt48.globalEncryptCore.model.parameterHash;
import com.projectt48.globalEncryptVector.api.globalEncrypt;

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
        boolean ok = globalEncrypt.verifyHashModel(rawValue, stored.get().hash());
        if (ok) {
            long count = vault.incrementVerifyCount(idHash, stored.get().verifyCount());
            if (count >= REHASH_EVERY_N_VERIFICATIONS) {
                vault.update(globalEncrypt.rehashData(rawValue, stored.get().hash()));
                // Reset, not left to grow: verifyCount reads as "verifications since the last
                // rehash," not a lifetime total
                vault.resetVerifyCount(idHash);
            }
        }
        return ok;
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
