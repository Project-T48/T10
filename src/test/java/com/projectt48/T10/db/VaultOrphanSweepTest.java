package com.projectt48.T10.db;

import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.internal.UserCredentials;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.querySingle;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The vault loses what nobody names any more — and only that: never an entry written a moment ago,
 * never one named elsewhere, never a key while a value that may own it no longer reads.
 */
@Tag("database")
class VaultOrphanSweepTest extends DatabaseTestBase {

    private static final long LATER = System.currentTimeMillis() + VaultOrphanSweep.GRACE_MS * 3;

    private static String orphanHash() {
        return PasswordHasher.hash(vault, "orphelin-" + UUID.randomUUID(),
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);
    }

    private static boolean hashExists(String idHash) {
        return new HashVaultDataBase(vault).load(idHash).isPresent();
    }

    private static String keyOf(String encrypted) {
        return GlobalEncryptCipher.vaultRefOf(encrypted);
    }

    private static boolean keyExists(String idTransaction) {
        return new EncryptKeyVaultDataBase(vault).getKey(idTransaction).isPresent();
    }

    @Test
    @DisplayName("An entry nobody names goes at the second pass that finds it so, not the first")
    void anOrphanGoesAtTheSecondPass() {
        VaultOrphanSweep sweep = new VaultOrphanSweep();
        String idHash = orphanHash();

        sweep.pass(databases, LATER);
        assertTrue(hashExists(idHash), "A single observation is not enough");

        sweep.pass(databases, LATER);
        assertFalse(hashExists(idHash), "Found orphaned on the next pass: deleted");
    }

    @Test
    @DisplayName("An entry written a moment ago is never judged, whatever names it")
    void aYoungEntryStays() {
        VaultOrphanSweep sweep = new VaultOrphanSweep();
        String idHash = orphanHash();
        long now = System.currentTimeMillis();

        sweep.pass(databases, now);
        sweep.pass(databases, now);

        assertTrue(hashExists(idHash), "The first half of a write in progress");
    }

    @Test
    @DisplayName("An entry an account names stays")
    void aNamedEntryStays() {
        VaultOrphanSweep sweep = new VaultOrphanSweep();
        UserDataBase users = new UserDataBase(dbManager, vault);
        String idUser = "balayage-" + UUID.randomUUID();
        users.createGlobalUser(idUser, idUser + "@example.com");
        users.linkUserToRealm("T11", new UserCredentials(idUser, idUser, "MotDePasse2024!", "secret-totp"),
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH,
                GlobalEncryptCipher.DEFAULT_LEVEL, enumAlgoSymmetric.AES);
        String idHash = querySingle(dbManager, "SELECT password FROM confUserRealm WHERE idUser = ?",
                rs -> rs.getString(1), idUser).orElseThrow();
        String key = keyOf(querySingle(dbManager, "SELECT twoFactorSecret FROM confUserRealm WHERE idUser = ?",
                rs -> rs.getString(1), idUser).orElseThrow());

        sweep.pass(databases, LATER);
        sweep.pass(databases, LATER);

        assertTrue(hashExists(idHash), "The hash of an account's password");
        assertTrue(keyExists(key), "The key of its second factor");
    }

    @Test
    @DisplayName("While a value that may own a key no longer reads, no key goes")
    void anUnreadableValueKeepsEveryKey() {
        VaultOrphanSweep sweep = new VaultOrphanSweep();
        String orphanKey = keyOf(GlobalEncryptCipher.encrypt(vault, "without an owner",
                GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO));
        String realm = "illisible-" + UUID.randomUUID();
        executeUpdate(databases.configuration(),
                "INSERT INTO confCaptchaConfig (realmId, captchaProvider, captchaSecretKey) VALUES (?, 'ALTCHA', ?)",
                "insertion", realm, "this is not an encrypted value");
        try {
            sweep.pass(databases, LATER);
            sweep.pass(databases, LATER);

            assertTrue(keyExists(orphanKey), "No key is judged while a value cannot be read back");
        } finally {
            executeUpdate(databases.configuration(), "DELETE FROM confCaptchaConfig WHERE realmId = ?",
                    "nettoyage", realm);
        }

        sweep.pass(databases, LATER);
        sweep.pass(databases, LATER);
        assertFalse(keyExists(orphanKey), "The value read back, the orphaned key goes");
    }

    @Test
    @DisplayName("Parameters left without their hash go at once")
    void strayParametersGo() {
        String idHash = "parametres-seuls-" + UUID.randomUUID();
        executeUpdate(vault, "INSERT INTO confHashParameterVault (idHash, parametersJson) VALUES (?, '{}')",
                "insertion", idHash);

        new VaultOrphanSweep().pass(databases, System.currentTimeMillis());

        assertFalse(querySingle(vault, "SELECT idHash FROM confHashParameterVault WHERE idHash = ?",
                rs -> rs.getString(1), idHash).isPresent());
    }

    @Test
    @DisplayName("Beside an accounts database that is empty, or another instance's, nothing is swept")
    void foreignDatabasesSweepNothing() throws Exception {
        IsolatedDatabases set = IsolatedDatabases.create();
        InstallationIdentity.establish(set.databases, null, java.util.Map.of());
        String idHash = PasswordHasher.hash(set.databases.vault(), "orphelin-" + UUID.randomUUID(),
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH);
        // The vault's accounts replaced by an empty database: nothing names its entries any more.
        set.execute(T10Databases.ACCOUNTS, "DELETE FROM confInstallation");
        VaultOrphanSweep sweep = new VaultOrphanSweep();

        assertEquals(0, sweep.pass(set.databases, LATER).total());
        assertEquals(0, sweep.pass(set.databases, LATER).total());
        assertTrue(new HashVaultDataBase(set.databases.vault()).load(idHash).isPresent(), "The vault keeps everything");

        // Another instance's accounts: the same.
        IsolatedDatabases other = IsolatedDatabases.create();
        InstallationIdentity.establish(other.databases, null, java.util.Map.of());
        other.execute(T10Databases.ACCOUNTS, "UPDATE confInstallation SET installationId = ?", "zother");
        java.util.Map<DbStore, javax.sql.DataSource> mixed = new java.util.HashMap<>(set.sources);
        mixed.put(T10Databases.ACCOUNTS, other.sources.get(T10Databases.ACCOUNTS));
        T10Databases foreign = IsolatedDatabases.open(mixed);
        sweep.pass(foreign, LATER);
        sweep.pass(foreign, LATER);
        assertTrue(new HashVaultDataBase(set.databases.vault()).load(idHash).isPresent());
    }
}
