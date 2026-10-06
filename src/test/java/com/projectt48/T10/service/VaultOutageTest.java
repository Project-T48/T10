package com.projectt48.T10.service;

import com.projectt48.T10.testing.T10TestInstance;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.db.T10Databases;
import com.projectt48.T10.interfaces.DatabaseAccessException;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.testing.AppContextTestBase;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A registration while the vault is out of reach: refused as an outage, with nothing written in the
 * accounts database — and accepted once the vault answers again, without a restart.
 */
@Tag("access")
class VaultOutageTest extends AppContextTestBase {

    private static final String PASSWORD = "MotDePasse2024!";

    private static JdbcDataSource freshH2() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL(T10TestInstance.h2MemoryUrl("t10-outage-" + UUID.randomUUID(), "vault"));
        dataSource.setUser("sa");
        return dataSource;
    }

    /**
     * A database whose server can be switched off: every new connection then refused, as a server
     * down.
     */
    private static DataSource switchable(DataSource real, AtomicBoolean down) {
        return (DataSource) Proxy.newProxyInstance(VaultOutageTest.class.getClassLoader(), new Class<?>[]{DataSource.class},
                (self, method, args) -> {
                    if (method.getName().equals("getConnection") && down.get()) {
                        throw new SQLException("Connection refused (trial: vault cut)", "08001");
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    private static int rows(DbManager accounts, String sql, String value) throws SQLException {
        try (Connection connection = accounts.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, value);
            try (ResultSet rs = statement.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    @Test
    @DisplayName("Vault down during a registration: an outage, nothing written in the accounts database; back up, it goes through")
    void registrationWhileTheVaultIsDown() throws SQLException {
        DbManager accounts = new DbManager(T10Databases.ACCOUNTS, freshH2());
        AtomicBoolean down = new AtomicBoolean();
        DbManager vault = new DbManager(T10Databases.VAULT, switchable(freshH2(), down));
        // Opened and migrated while up, as in a running installation.
        vault.getConnection().close();
        AccountVerifiedService service = new AccountVerifiedService(accounts, vault);
        String email = "panne-coffre-" + UUID.randomUUID() + "@example.com";
        String username = "p-" + UUID.randomUUID();

        down.set(true);
        assertThrows(DatabaseAccessException.class,
                () -> service.file(HOST_REALM, email, username, PASSWORD, null, null, null));

        assertEquals(0, rows(accounts, "SELECT COUNT(*) FROM confAccountBlobVerif WHERE email = ?", email),
                "No request: the vault is written before the row that points to it");
        assertEquals(0, rows(accounts, "SELECT COUNT(*) FROM confUser WHERE email = ?", email));

        down.set(false);
        AccountRequest filed = service.file(HOST_REALM, email, username, PASSWORD, null, null, null);

        assertFalse(filed.alreadyFiled(), "The vault back, the registration goes through, without a restart");
        assertEquals(1, rows(accounts, "SELECT COUNT(*) FROM confAccountBlobVerif WHERE email = ?", email));
    }
}
