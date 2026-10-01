package com.projectt48.T10.db;

import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.records.UserCredentials;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.querySingle;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The coffre loses what nobody names any more — and only that: never an entry written a moment
 * ago, never one named elsewhere, never a key while a value that may own it no longer reads.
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
        assertTrue(hashExists(idHash), "Une seule observation ne suffit pas");

        sweep.pass(databases, LATER);
        assertFalse(hashExists(idHash), "Retrouvée orpheline au passage suivant : supprimée");
    }

    @Test
    @DisplayName("An entry written a moment ago is never judged, whatever names it")
    void aYoungEntryStays() {
        VaultOrphanSweep sweep = new VaultOrphanSweep();
        String idHash = orphanHash();
        long now = System.currentTimeMillis();

        sweep.pass(databases, now);
        sweep.pass(databases, now);

        assertTrue(hashExists(idHash), "La première moitié d'une écriture en cours");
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

        assertTrue(hashExists(idHash), "L'empreinte du mot de passe d'un compte");
        assertTrue(keyExists(key), "La clé de son second facteur");
    }

    @Test
    @DisplayName("While a value that may own a key no longer reads, no key goes")
    void anUnreadableValueKeepsEveryKey() {
        VaultOrphanSweep sweep = new VaultOrphanSweep();
        String orphanKey = keyOf(GlobalEncryptCipher.encrypt(vault, "sans propriétaire",
                GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO));
        String realm = "illisible-" + UUID.randomUUID();
        executeUpdate(databases.configuration(),
                "INSERT INTO confCaptchaConfig (realmId, captchaProvider, captchaSecretKey) VALUES (?, 'ALTCHA', ?)",
                "insertion", realm, "ceci n'est pas une valeur chiffrée");
        try {
            sweep.pass(databases, LATER);
            sweep.pass(databases, LATER);

            assertTrue(keyExists(orphanKey), "Aucune clé n'est jugée tant qu'une valeur ne se relit pas");
        } finally {
            executeUpdate(databases.configuration(), "DELETE FROM confCaptchaConfig WHERE realmId = ?",
                    "nettoyage", realm);
        }

        sweep.pass(databases, LATER);
        sweep.pass(databases, LATER);
        assertFalse(keyExists(orphanKey), "La valeur relue, la clé orpheline part");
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
}
