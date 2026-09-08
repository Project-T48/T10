package com.projectt48.T10.policy;

import com.projectt48.T10.db.AccountDbManager;
import com.projectt48.T10.db.HashVaultDataBase;
import com.projectt48.globalEncryptCore.enumClass.enumLevel;
import com.projectt48.globalEncryptCore.enumClass.enumTypeHash;
import com.projectt48.globalEncryptCore.model.hashOutput;
import com.projectt48.globalEncryptCore.model.parameterHash;
import com.projectt48.globalEncryptVector.api.globalEncrypt;

import java.util.Optional;

/**
 * Password/secret hashing via GlobalEncrypt (globalEncryptVector). Since globalEncryptCore 3.0
 * (hashOutput model, parameterVerifyHash removed), a hash is no longer one self-describing
 * string: it splits into an idHash, the derived hashData, a salt, and algorithm-specific
 * parameters — verifyHashModel needs the full hashOutput reconstructed, not just a hash string
 * plus level/typeHash.
 * <p>
 * This class stores that split for the caller, in a two-table vault (see HashVaultDataBase —
 * hashData physically separate from salt/params, same discipline as GlobalEncryptCipher's
 * key/ciphertext separation) and exposes only the opaque idHash — callers (UserDataBase,
 * KeyDataBase, DeviceTokenDataBase) store/present that string exactly as they stored the old
 * hashData string before; no other change needed on their end besides threading a dbManager
 * through.
 */
public final class PasswordHasher {

    // Previous fixed defaults, kept as the values callers use unless they choose otherwise.
    public static final enumLevel DEFAULT_LEVEL = enumLevel.high;
    public static final enumTypeHash DEFAULT_TYPE_HASH = enumTypeHash.PBKDF2;

    // Every Nth successful verification of a given idHash rehashes it in place (fresh
    // salt/derivation, same idHash — see globalEncrypt#rehashData) — a periodic refresh against
    // long-term exposure, independent of whether the configured parameters themselves changed
    // (see globalEncrypt#needsRehash for that separate, config-driven case — not used here, this
    // is a flat cadence per the product decision).
    private static final long REHASH_EVERY_N_VERIFICATIONS = 15;

    // Timing-attack neutralization dummy (see UserDataBase's caller) — computed once, NEVER
    // persisted to the vault, so no AccountDbManager is needed for this one.
    private static final hashOutput DUMMY_HASH_OUTPUT = globalEncrypt.generateHashDataModel(
            new parameterHash("T10-timing-normalization-dummy-value", DEFAULT_LEVEL, DEFAULT_TYPE_HASH));

    private PasswordHasher() {
        // utility class, no instances
    }

    /**
     * Hashes rawValue and stores the result in the vault under a freshly generated idHash — that
     * idHash is what the caller persists in its own column in place of the old hashData string.
     */
    public static String hash(AccountDbManager dbManager, String rawValue, enumLevel level, enumTypeHash typeHash) {
        if (rawValue == null) {
            throw new IllegalArgumentException("La valeur à hacher ne peut pas être nulle.");
        }
        hashOutput output = globalEncrypt.generateHashDataModel(new parameterHash(rawValue, level, typeHash));
        new HashVaultDataBase(dbManager).store(output);
        return output.idHash();
    }

    /**
     * Verifies rawValue against the hash stored under idHash. Every REHASH_EVERY_N_VERIFICATIONS
     * successful call additionally rehashes the stored entry in place (same idHash, fresh
     * salt/derivation) — see class javadoc.
     */
    public static boolean verify(AccountDbManager dbManager, String rawValue, String idHash) {
        if (rawValue == null || idHash == null || idHash.isBlank()) {
            return false;
        }
        HashVaultDataBase vault = new HashVaultDataBase(dbManager);
        Optional<hashOutput> stored = vault.load(idHash);
        if (stored.isEmpty()) {
            return false;
        }
        boolean ok = globalEncrypt.verifyHashModel(rawValue, stored.get());
        if (ok) {
            long count = vault.incrementVerifyCount(idHash);
            if (count >= REHASH_EVERY_N_VERIFICATIONS) {
                vault.update(globalEncrypt.rehashData(rawValue, stored.get()));
                // Reset, not left to grow: verifyCount reads as "verifications since the last
                // rehash," not a lifetime total — an entry verified for years would otherwise
                // accumulate an unbounded, meaningless-past-this-point count.
                vault.resetVerifyCount(idHash);
            }
        }
        return ok;
    }

    /**
     * Runs a throwaway verification against a value that was never stored anywhere — see
     * UserDataBase's timing-attack neutralization (exactly one hash comparison always runs, real
     * or dummy, so an unknown idUser can't be distinguished from a wrong password by response
     * time). No AccountDbManager needed: DUMMY_HASH_OUTPUT never touches the vault.
     */
    public static void verifyDummy(String rawValue) {
        globalEncrypt.verifyHashModel(rawValue, DUMMY_HASH_OUTPUT);
    }
}
