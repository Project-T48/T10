package com.projectt48.T10.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;

import static com.projectt48.T10.db.JdbcSupport.executeUpdate;
import static com.projectt48.T10.db.JdbcSupport.queryList;

/** The keys that seal the vault (confVaultKey), and the entries they seal — VaultProtection's own. */
final class VaultKeyDataBase {

    enum State {
        /** Seals what is written. */
        ACTIVE,
        /** Sealed before the active one, or before the protection was turned off. */
        RETIRED
    }

    /** One key, sealed twice: neither value says it without the server or the code. */
    record Row(String keyId, State state, String sealedByServer, String sealedByCode, long stateAt, long sealedAt) {
    }

    /** One entry of the vault as stored. */
    record Entry(String idTransaction, String stored) {
    }

    private final DbManager vault;

    VaultKeyDataBase(DbManager vault) {
        this.vault = vault;
    }

    List<Row> keys() {
        return queryList(vault, "SELECT keyId, state, sealedByServer, sealedByCode, stateAt, sealedAt FROM confVaultKey",
                rs -> new Row(rs.getString(1), State.valueOf(rs.getString(2)), rs.getString(3), rs.getString(4),
                        rs.getLong(5), rs.getLong(6)));
    }

    /** Makes this key the active one, whatever was active retired — both or neither. */
    void activate(String keyId, String sealedByServer, String sealedByCode, long now) {
        try (Connection connection = vault.getConnection()) {
            boolean autoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try (PreparedStatement retire = connection.prepareStatement(
                    "UPDATE confVaultKey SET state = 'RETIRED', stateAt = ? WHERE state = 'ACTIVE'");
                 PreparedStatement insert = connection.prepareStatement("INSERT INTO confVaultKey (keyId, state, "
                         + "sealedByServer, sealedByCode, createdAt, stateAt, sealedAt) VALUES (?, 'ACTIVE', ?, ?, ?, ?, ?)")) {
                retire.setLong(1, now);
                retire.executeUpdate();
                insert.setString(1, keyId);
                insert.setString(2, sealedByServer);
                insert.setString(3, sealedByCode);
                insert.setLong(4, now);
                insert.setLong(5, now);
                insert.setLong(6, now);
                insert.executeUpdate();
                connection.commit();
            } catch (SQLException | RuntimeException e) {
                connection.rollback();
                throw e;
            } finally {
                connection.setAutoCommit(autoCommit);
            }
        } catch (SQLException e) {
            throw JdbcSupport.failure("Error activating a key of the vault", e);
        }
    }

    void retireActive(long now) {
        executeUpdate(vault, "UPDATE confVaultKey SET state = 'RETIRED', stateAt = ? WHERE state = 'ACTIVE'",
                "Error turning off the protection of the vault", now);
    }

    void updateServerSeal(String keyId, String sealedByServer, long now) {
        executeUpdate(vault, "UPDATE confVaultKey SET sealedByServer = ?, sealedAt = ? WHERE keyId = ?",
                "Error saving a key of the vault sealed again", sealedByServer, now, keyId);
    }

    void delete(String keyId) {
        executeUpdate(vault, "DELETE FROM confVaultKey WHERE keyId = ? AND state = 'RETIRED'",
                "Error deleting a retired key of the vault", keyId);
    }

    List<Entry> entries() {
        return queryList(vault, "SELECT idTransaction, keySymmetric FROM confEncryptKeyVault",
                rs -> new Entry(rs.getString(1), rs.getString(2)));
    }

    /** Replaces an entry's stored form — only if it is still the one read. */
    boolean replace(Entry read, String stored) {
        return executeUpdate(vault,
                "UPDATE confEncryptKeyVault SET keySymmetric = ? WHERE idTransaction = ? AND keySymmetric = ?",
                "Error sealing an entry of the vault", stored, read.idTransaction(), read.stored()) > 0;
    }
}
