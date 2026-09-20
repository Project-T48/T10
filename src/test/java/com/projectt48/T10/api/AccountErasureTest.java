package com.projectt48.T10.api;

import com.projectt48.T10.testing.AppContextTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
 * Everything an account owns goes with it — not only its rows, but what the rows point at: the hashes in
 * the hash vault (password, rescue keys, API token secrets), the key of its second factor, its blocks on
 * the realm. Rows used to be deleted and the vault entries left behind for good.
 * <p>
 * Read straight from the tables: the vaults are reachable only through the rows being deleted, so no
 * service can say what it left there.
 */
class AccountErasureTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";
    private static final String OTP_SECRET = "JBSWY3DPEHPK3PXP";
    private static final long MINUTE = 60_000L;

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
        RescueKeys.regenerateRescueKeys(HOST_REALM, idUser);
        List<String> rescueKeyHashes = list("SELECT valueKey FROM userKey WHERE idUser = ? AND idRealm = ?", idUser, HOST_REALM);
        String publicId = Tokens.issue(HOST_REALM, idUser, "ci", null, null).info().publicId();
        String tokenHash = single("SELECT secretHash FROM userApiToken WHERE publicId = ?", publicId);
        Admin.blockAccount(HOST_REALM, idUser, "effacement", MINUTE);
        long encryptionKeys = count("SELECT COUNT(*) FROM confEncryptKeyVault");
        assertFalse(rescueKeyHashes.isEmpty(), "préparation : clés de secours");

        com.projectt48.T10.Service.Rgpd.deleteRealm(HOST_REALM, idUser);

        assertHashDeleted(passwordHash);
        rescueKeyHashes.forEach(AccountErasureTest::assertHashDeleted);
        assertHashDeleted(tokenHash);
        assertEquals(encryptionKeys - 1, count("SELECT COUNT(*) FROM confEncryptKeyVault"),
                "La clé du secret de double authentification doit partir avec le compte");
        assertEquals(0, count("SELECT COUNT(*) FROM userBlock WHERE idUser = ?", idUser),
                "Les blocages du compte sur ce realm partent avec lui");
    }

    @Test
    @DisplayName("A password change deletes the former password's hash")
    void passwordChangeDeletesTheFormerHash() throws SQLException {
        String before = single("SELECT password FROM confUserRealm WHERE realmId = ? AND idUser = ?", HOST_REALM, idUser);
        String newPassword = "NouveauMotDePasse2024!";

        assertTrue(Accounts.updatePassword(HOST_REALM, idUser, newPassword, newPassword));

        String after = single("SELECT password FROM confUserRealm WHERE realmId = ? AND idUser = ?", HOST_REALM, idUser);
        assertNotEquals(before, after);
        assertHashDeleted(before);
        assertEquals(1, count("SELECT COUNT(*) FROM confHashValueVault WHERE idHash = ?", after));
    }

    @Test
    @DisplayName("Replacing the second factor's secret deletes the former secret's key")
    void secondFactorChangeDeletesTheFormerKey() throws SQLException {
        long encryptionKeys = count("SELECT COUNT(*) FROM confEncryptKeyVault");

        assertTrue(Otp.updateTwoFactorSecret(HOST_REALM, idUser, "KRSXG5CTMVRXEZLU"));

        assertEquals(encryptionKeys, count("SELECT COUNT(*) FROM confEncryptKeyVault"),
                "Une clé ajoutée pour le nouveau secret, celle de l'ancien supprimée");
    }

    private static void assertHashDeleted(String idHash) {
        assertNotNull(idHash, "préparation : un hash à suivre");
        try {
            assertEquals(0, count("SELECT COUNT(*) FROM confHashValueVault WHERE idHash = ?", idHash), idHash);
            assertEquals(0, count("SELECT COUNT(*) FROM confHashParameterVault WHERE idHash = ?", idHash), idHash);
        } catch (SQLException e) {
            throw new AssertionError(e);
        }
    }

    private static String single(String sql, Object... params) throws SQLException {
        List<String> values = list(sql, params);
        return values.isEmpty() ? null : values.getFirst();
    }

    private static List<String> list(String sql, Object... params) throws SQLException {
        try (Connection connection = dbManager.getConnection();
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
}
