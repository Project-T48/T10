package com.projectt48.T10.db;

import com.projectt48.T10.internal.SecretState;
import com.projectt48.T10.functions.GlobalEncryptCipher;
import com.projectt48.T10.policy.PasswordHasher;
import com.projectt48.T10.internal.UserCredentials;
import com.projectt48.globalEncryptCore.enumClass.enumAlgoSymmetric;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.util.List;
import java.util.UUID;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.querySingle;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A secret the vault lost reads as lost — a refusal, never « not configured » — and the rows that
 * name one are repaired only when the developer turned it on: the second pass that finds them so,
 * and only if they still name what they named.
 */
@Tag("database")
class LostSecretsTest extends DatabaseTestBase {

    private static final String REALM = "T11";
    private static final String PASSWORD = "MotDePasse2024!";
    private static final long LATER = System.currentTimeMillis() + VaultOrphanSweep.GRACE_MS * 3;

    private final UserDataBase users = new UserDataBase(dbManager, vault);

    @AfterEach
    void repairForgotten() throws IOException {
        Files.deleteIfExists(LostSecretRepair.file());
    }

    /** An account with a password and a second factor on REALM. */
    private String account() {
        String idUser = "perdu-" + UUID.randomUUID();
        users.createGlobalUser(idUser, idUser + "@example.com");
        users.linkUserToRealm(REALM, new UserCredentials(idUser, idUser, PASSWORD, "secret-totp"),
                PasswordHasher.DEFAULT_LEVEL, PasswordHasher.DEFAULT_TYPE_HASH,
                GlobalEncryptCipher.DEFAULT_LEVEL, enumAlgoSymmetric.AES);
        return idUser;
    }

    private String column(String column, String idUser) {
        return querySingle(dbManager, "SELECT " + column + " FROM confUserRealm WHERE realmId = ? AND idUser = ?",
                rs -> rs.getString(1), REALM, idUser).orElse(null);
    }

    /** What a vault restored from an older backup does to this account: both its secrets gone. */
    private void vaultForgets(String idUser) {
        new HashVaultDataBase(vault).delete(column("password", idUser));
        GlobalEncryptCipher.deleteVaultEntry(vault, column("twoFactorSecret", idUser));
    }

    private static List<LostSecrets.Found> foundFor(String who) {
        return LostSecrets.scan(databases).stream().filter(found -> who.equals(found.who())).toList();
    }

    @Test
    @DisplayName("Nothing, present, lost: the three readings of a stored secret")
    void threeReadings() {
        assertEquals(SecretState.NONE, GlobalEncryptCipher.read(vault, null).state());
        assertEquals(SecretState.LOST, GlobalEncryptCipher.read(vault, SecretState.MARKER).state());

        String encrypted = GlobalEncryptCipher.encrypt(vault, "valeur", GlobalEncryptCipher.DEFAULT_LEVEL,
                GlobalEncryptCipher.DEFAULT_ALGO);
        GlobalEncryptCipher.Read present = GlobalEncryptCipher.read(vault, encrypted);
        assertEquals(SecretState.PRESENT, present.state());
        assertEquals("valeur", present.value());

        GlobalEncryptCipher.deleteVaultEntry(vault, encrypted);
        GlobalEncryptCipher.Read lost = GlobalEncryptCipher.read(vault, encrypted);
        assertEquals(SecretState.LOST, lost.state(), "A key the vault no longer has");
        assertEquals(null, lost.value());
    }

    @Test
    @DisplayName("An account whose secrets the vault lost refuses its password and still asks for a code")
    void lostSecretsRefuse() {
        String idUser = account();
        vaultForgets(idUser);

        assertTrue(users.findByIdUserRealmAndPassword(REALM, idUser, PASSWORD).isEmpty(),
                "The right password, but nothing left to check it against");
        assertTrue(users.isUseOtp(REALM, idUser), "A lost second factor is still asked for — never switched off");
        assertTrue(users.findTwoFactorByIdUser(REALM, idUser).isEmpty(), "And no code can match it");
        assertEquals(2, foundFor(idUser).size(), "Both rows are found: " + foundFor(idUser));
    }

    @Test
    @DisplayName("Repair off: found, never touched")
    void offTouchesNothing() {
        String idUser = account();
        String password = column("password", idUser);
        vaultForgets(idUser);
        LostSecrets repair = new LostSecrets();

        repair.pass(databases);
        repair.pass(databases);

        assertEquals(password, column("password", idUser));
        assertEquals(2, foundFor(idUser).size());
    }

    @Test
    @DisplayName("Repair on: an account's lost secrets are marked at the second pass, and it can be given new ones")
    void onMarksAtTheSecondPass() {
        String idUser = account();
        String password = column("password", idUser);
        vaultForgets(idUser);
        LostSecretRepair.set(true);
        LostSecrets repair = new LostSecrets();

        repair.pass(databases);
        assertEquals(password, column("password", idUser), "A single observation is not enough");

        LostSecrets.Result result = repair.pass(databases);
        assertEquals(SecretState.MARKER, column("password", idUser));
        assertEquals(SecretState.MARKER, column("twoFactorSecret", idUser));
        assertTrue(result.marked() >= 2, "Both marked: " + result);
        assertTrue(users.isUseOtp(REALM, idUser), "Marked lost, the second factor is still asked for");
        assertTrue(foundFor(idUser).stream().allMatch(LostSecrets.Found::marked), "Shown as marked");

        // The way out of a lost authenticator: a rescue key switches the second factor off.
        users.updateTwoFactorSecret(REALM, idUser, null, GlobalEncryptCipher.DEFAULT_LEVEL, enumAlgoSymmetric.AES);
        assertFalse(users.isUseOtp(REALM, idUser));
    }

    @Test
    @DisplayName("A rescue key whose hash the vault lost goes, with its row")
    void lostRescueKeyGoes() {
        String idUser = "cle-" + UUID.randomUUID();
        executeUpdate(dbManager, "INSERT INTO userKey (idUser, idRealm, idKey, valueKey) VALUES (?, ?, ?, ?)",
                "insertion", idUser, REALM, "k-" + UUID.randomUUID(), "absente-" + UUID.randomUUID());
        LostSecretRepair.set(true);
        LostSecrets repair = new LostSecrets();

        repair.pass(databases);
        repair.pass(databases);

        assertEquals(0, querySingle(dbManager, "SELECT COUNT(*) FROM userKey WHERE idUser = ?",
                rs -> rs.getInt(1), idUser).orElseThrow());
    }

    @Test
    @DisplayName("A secret replaced between two passes is not repaired")
    void replacedMeanwhileStays() {
        String idUser = account();
        vaultForgets(idUser);
        LostSecretRepair.set(true);
        LostSecrets repair = new LostSecrets();

        repair.pass(databases);
        users.updateTwoFactorSecret(REALM, idUser, "nouveau-totp", GlobalEncryptCipher.DEFAULT_LEVEL, enumAlgoSymmetric.AES);
        repair.pass(databases);

        assertNotEquals(SecretState.MARKER, column("twoFactorSecret", idUser));
        assertEquals("nouveau-totp", users.findTwoFactorByIdUser(REALM, idUser).orElseThrow());
    }

    @Test
    @DisplayName("The orphan sweep reads past a marker: no key is held back by it")
    void sweepReadsPastTheMarker() {
        String realm = "marque-" + UUID.randomUUID();
        executeUpdate(databases.configuration(),
                "INSERT INTO confCaptchaConfig (realmId, captchaProvider, captchaSecretKey) VALUES (?, 'ALTCHA', ?)",
                "insertion", realm, SecretState.MARKER);
        String orphanKey = GlobalEncryptCipher.vaultRefOf(GlobalEncryptCipher.encrypt(vault, "sans propriétaire",
                GlobalEncryptCipher.DEFAULT_LEVEL, GlobalEncryptCipher.DEFAULT_ALGO));
        try {
            VaultOrphanSweep sweep = new VaultOrphanSweep();
            sweep.pass(databases, LATER);
            sweep.pass(databases, LATER);

            assertTrue(new EncryptKeyVaultDataBase(vault).getKey(orphanKey).isEmpty(),
                    "The marker is not an unreadable value: the orphaned key goes");
        } finally {
            executeUpdate(databases.configuration(), "DELETE FROM confCaptchaConfig WHERE realmId = ?",
                    "nettoyage", realm);
        }
    }

    @Test
    @DisplayName("The application's code chooses once; the choice recorded prevails")
    void codeSeedsOnce() {
        assertFalse(LostSecretRepair.enabled(), "Off until somebody says otherwise");

        assertTrue(LostSecretRepair.seed(true));
        assertTrue(LostSecretRepair.enabled());

        assertFalse(LostSecretRepair.seed(false), "Recorded already");
        assertTrue(LostSecretRepair.enabled());

        LostSecretRepair.set(false);
        assertFalse(LostSecretRepair.enabled(), "The DevCenter changes it");
    }
}
