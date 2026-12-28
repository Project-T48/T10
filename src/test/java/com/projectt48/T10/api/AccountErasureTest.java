package com.projectt48.T10.api;

import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.testing.AppContextTestBase;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Everything an account owns goes with it — not only its rows, but what the rows point at: the
 * hashes in the hash vault (password, rescue keys, API token secrets), the key of its second
 * factor, its blocks on the realm.
 */
@Tag("privacy")
@Tag("slow")
class AccountErasureTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static final String OTP_SECRET = "JBSWY3DPEHPK3PXP";

    private String idUser;

    @BeforeEach
    void accountWithASecondFactor() {
        idUser = Accounts.registerAccount(HOST_REALM, "effacement-" + UUID.randomUUID() + "@example.com",
                "u-" + UUID.randomUUID(), PASSWORD, OTP_SECRET).orElseThrow().idUser();
    }

    @Test
    @DisplayName("Deleting an account on a realm deletes every hash, key and block it held there")
    void realmDeletionTakesEverythingWithIt() throws SQLException {
        String passwordHash = single("SELECT password FROM confUserRealm WHERE realmId = ? AND idUser = ?", HOST_REALM, idUser);
        RescueKeys.regenerateRescueKeysWithoutProof(HOST_REALM, idUser);
        List<String> rescueKeyHashes = list(dbManager, "SELECT valueKey FROM userKey WHERE idUser = ? AND idRealm = ?", idUser, HOST_REALM);
        String publicId = Tokens.issueWithoutProof(HOST_REALM, idUser, "ci", null, null).info().publicId();
        String tokenHash = single("SELECT secretHash FROM userApiToken WHERE publicId = ?", publicId);
        Admin.blockAccountWithoutProof(HOST_REALM, idUser, "effacement", Duration.ofMinutes(1));
        long encryptionKeys = countInVault("SELECT COUNT(*) FROM confEncryptKeyVault");
        assertFalse(rescueKeyHashes.isEmpty(), "preparation: rescue keys");

        com.projectt48.T10.service.RgpdService.deleteRealm(HOST_REALM, idUser);

        assertHashDeleted(passwordHash);
        rescueKeyHashes.forEach(AccountErasureTest::assertHashDeleted);
        assertHashDeleted(tokenHash);
        assertEquals(encryptionKeys - 1, countInVault("SELECT COUNT(*) FROM confEncryptKeyVault"),
                "The key of the two-factor secret must go with the account");
        assertEquals(0, count("SELECT COUNT(*) FROM userBlock WHERE idUser = ?", idUser),
                "The account's blocks on this realm go with it");
    }

    @Test
    @DisplayName("A password change deletes the former password's hash")
    void passwordChangeDeletesTheFormerHash() throws SQLException {
        String before = single("SELECT password FROM confUserRealm WHERE realmId = ? AND idUser = ?", HOST_REALM, idUser);
        String newPassword = "NouveauMotDePasse2024!";

        assertTrue(Accounts.updatePasswordWithoutProof(HOST_REALM, idUser, newPassword, newPassword));

        String after = single("SELECT password FROM confUserRealm WHERE realmId = ? AND idUser = ?", HOST_REALM, idUser);
        assertNotEquals(before, after);
        assertHashDeleted(before);
        assertEquals(1, countInVault("SELECT COUNT(*) FROM confHashValueVault WHERE idHash = ?", after));
    }

    @Test
    @DisplayName("Replacing the second factor's secret deletes the former secret's key")
    void secondFactorChangeDeletesTheFormerKey() throws SQLException {
        long encryptionKeys = countInVault("SELECT COUNT(*) FROM confEncryptKeyVault");

        assertTrue(Otp.updateTwoFactorSecretWithoutProof(HOST_REALM, idUser, "KRSXG5CTMVRXEZLU"));

        assertEquals(encryptionKeys, countInVault("SELECT COUNT(*) FROM confEncryptKeyVault"),
                "A key added for the new secret, the old one's deleted");
    }

    private static void assertHashDeleted(String idHash) {
        assertNotNull(idHash, "preparation: a hash to follow");
        try {
            assertEquals(0, countInVault("SELECT COUNT(*) FROM confHashValueVault WHERE idHash = ?", idHash), idHash);
            assertEquals(0, countInVault("SELECT COUNT(*) FROM confHashParameterVault WHERE idHash = ?", idHash), idHash);
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private static String single(String sql, Object... params) throws SQLException {
        return single(dbManager, sql, params);
    }

    private static String single(DbManager database, String sql, Object... params) throws SQLException {
        List<String> values = list(database, sql, params);
        return values.isEmpty() ? null : values.getFirst();
    }

    private static List<String> list(DbManager database, String sql, Object... params) throws SQLException {
        try (Connection connection = database.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                statement.setObject(i + 1, params[i]);
            }
            List<String> values = new ArrayList<>();
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    values.add(rs.getString(1));
                }
            }
            return values;
        }
    }

    private static long count(String sql, Object... params) throws SQLException {
        return Long.parseLong(single(sql, params));
    }

    /** The same, in the vault: the hashes and keys live there, not with the accounts. */
    private static long countInVault(String sql, Object... params) throws SQLException {
        return Long.parseLong(single(vault, sql, params));
    }
}
