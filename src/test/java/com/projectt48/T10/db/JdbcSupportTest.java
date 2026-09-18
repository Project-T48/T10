package com.projectt48.T10.db;

import com.projectt48.T10.Service.UserBlockService;
import com.projectt48.T10.interfaces.DatabaseAccessException;
import com.projectt48.T10.records.AccountDbConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A database that fails is an error, never an answer. Reads used to come back empty — no block, no role,
 * no account — and during an outage a blocked account read as unblocked.
 */
class JdbcSupportTest {

    /** A database that answers nothing: every connection fails, as during an outage. */
    private static final AccountDbManager DOWN = new AccountDbManager(AccountDbConfig.h2Local()) {
        @Override
        public Connection getConnection() throws SQLException {
            throw new SQLException("Base indisponible (simulée)", "08001");
        }
    };

    @Test
    @DisplayName("A read that fails is an error, never an empty answer")
    void failedReadsThrow() {
        assertThrows(DatabaseAccessException.class, () -> JdbcSupport.querySingle(DOWN, "SELECT 1", rs -> 1));
        assertThrows(DatabaseAccessException.class, () -> JdbcSupport.queryList(DOWN, "SELECT 1", rs -> 1));
    }

    @Test
    @DisplayName("A write that fails is an error")
    void failedWritesThrow() {
        assertThrows(DatabaseAccessException.class,
                () -> JdbcSupport.executeUpdate(DOWN, "DELETE FROM userBlock WHERE idUser = ?", "échec", "u"));
    }

    @Test
    @DisplayName("Bookkeeping alone stays quiet")
    void bookkeepingStaysQuiet() {
        assertEquals(0, JdbcSupport.executeUpdateQuiet(DOWN, "UPDATE userApiToken SET lastUsedAt = 1", "échec"));
    }

    @Test
    @DisplayName("During an outage, a block is not read as absent — nor roles, nor a user's settings")
    void outageIsNotReadAsAbsence() {
        assertThrows(DatabaseAccessException.class, () -> new UserBlockService(DOWN).getActiveBlock("u", "r"));
        assertThrows(DatabaseAccessException.class, () -> new RoleDataBase(DOWN).findRoles("r", "u"));
        assertThrows(DatabaseAccessException.class, () -> new UserSettingDataBase(DOWN).findUserSettings("u"));
    }

    @Test
    @DisplayName("Not an IllegalStateException, which several callers take for a closed session")
    void notAnIllegalStateException() {
        assertFalse(IllegalStateException.class.isAssignableFrom(DatabaseAccessException.class));
    }
}
