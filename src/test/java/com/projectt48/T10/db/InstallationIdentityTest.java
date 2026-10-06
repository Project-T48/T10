package com.projectt48.T10.db;

import com.projectt48.T10.records.DbConfig;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which installation each database belongs to: three new ones make one, three that go together are
 * kept, and anything else — two installations, a database new beside the others, an older copy — is
 * refused unless a move said so.
 */
@Tag("platform")
class InstallationIdentityTest {

    private static String installationOf(T10Databases databases, DbStore store) {
        return InstallationIdentity.read(databases.get(store)).orElseThrow().installationId();
    }

    private static DbMove move(DbStore store, DbMove.Content content, String installationId) {
        DbMove.StoreMove storeMove = new DbMove.StoreMove(DbPlace.internal(DbConfig.h2Local(), DbPlace.Origin.SCREEN),
                content);
        return new DbMove(store.equals(T10Databases.ACCOUNTS) ? storeMove : null,
                store.equals(T10Databases.VAULT) ? storeMove : null,
                store.equals(T10Databases.CONFIGURATION) ? storeMove : null, installationId, installationId, 0L);
    }

    @Test
    @DisplayName("Three new databases make a new installation, each with its own seal")
    void threeNewDatabasesMakeAnInstallation() {
        IsolatedDatabases set = IsolatedDatabases.create();

        Map<DbStore, String> seals = InstallationIdentity.establish(set.databases, null, Map.of());

        String installation = InstallationIdentity.current(set.databases).orElseThrow();
        for (DbStore store : T10Databases.STORES) {
            assertEquals(installation, installationOf(set.databases, store));
            assertEquals(seals.get(store), InstallationIdentity.read(set.databases.get(store)).orElseThrow().seal());
        }
        assertEquals(3, Set.copyOf(seals.values()).size(), "Each database has its own seal");
        assertTrue(InstallationIdentity.consistent(set.databases));
    }

    @Test
    @DisplayName("The next start finds the databases it expects, and changes nothing")
    void nextStartKeepsTheSeals() {
        IsolatedDatabases set = IsolatedDatabases.create();
        Map<DbStore, String> seals = InstallationIdentity.establish(set.databases, null, Map.of());

        assertEquals(seals, InstallationIdentity.establish(set.databases, null, seals));
    }

    @Test
    @DisplayName("The databases of two installations are never used together")
    void twoInstallationsAreRefused() {
        IsolatedDatabases one = IsolatedDatabases.create();
        IsolatedDatabases other = IsolatedDatabases.create();
        InstallationIdentity.establish(one.databases, null, Map.of());
        InstallationIdentity.establish(other.databases, null, Map.of());
        Map<DbStore, DataSource> mixed = new HashMap<>(one.sources);
        mixed.put(T10Databases.ACCOUNTS, other.sources.get(T10Databases.ACCOUNTS));
        T10Databases databases = IsolatedDatabases.open(mixed);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> InstallationIdentity.establish(databases, null, Map.of()));

        assertTrue(refused.getMessage().contains("different installations"), refused.getMessage());
        assertFalse(InstallationIdentity.consistent(databases), "Nor swept as if they were");
    }

    @Test
    @DisplayName("A database new beside the others is refused — unless a move started it empty")
    void newDatabaseBesideOthers() throws SQLException {
        IsolatedDatabases set = IsolatedDatabases.create();
        Map<DbStore, String> seals = InstallationIdentity.establish(set.databases, null, Map.of());
        String installation = InstallationIdentity.current(set.databases).orElseThrow();
        set.execute(T10Databases.ACCOUNTS, "DELETE FROM confInstallation");

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> InstallationIdentity.establish(set.databases, null, seals));
        assertTrue(refused.getMessage().contains("'accounts' is new"), refused.getMessage());
        assertFalse(InstallationIdentity.consistent(set.databases));

        Map<DbStore, String> after = InstallationIdentity.establish(set.databases,
                move(T10Databases.ACCOUNTS, DbMove.Content.EMPTY, installation), seals);

        assertEquals(installation, installationOf(set.databases, T10Databases.ACCOUNTS));
        assertNotEquals(seals.get(T10Databases.ACCOUNTS), after.get(T10Databases.ACCOUNTS));
        assertEquals(seals.get(T10Databases.VAULT), after.get(T10Databases.VAULT));
        assertTrue(InstallationIdentity.consistent(set.databases));
    }

    @Test
    @DisplayName("A database just filled from the archive is a new one: a new seal, the same installation")
    void importedDatabaseIsResealed() {
        IsolatedDatabases set = IsolatedDatabases.create();
        Map<DbStore, String> seals = InstallationIdentity.establish(set.databases, null, Map.of());
        String installation = InstallationIdentity.current(set.databases).orElseThrow();

        Map<DbStore, String> after = InstallationIdentity.establish(set.databases,
                move(T10Databases.VAULT, DbMove.Content.IMPORT, installation), seals);

        assertNotEquals(seals.get(T10Databases.VAULT), after.get(T10Databases.VAULT));
        assertEquals(installation, installationOf(set.databases, T10Databases.VAULT));
    }

    @Test
    @DisplayName("An older copy of a database of this installation is refused")
    void olderCopyIsRefused() {
        IsolatedDatabases set = IsolatedDatabases.create();
        Map<DbStore, String> seals = new HashMap<>(InstallationIdentity.establish(set.databases, null, Map.of()));
        seals.put(T10Databases.VAULT, UUID.randomUUID().toString());

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> InstallationIdentity.establish(set.databases, null, seals));

        assertTrue(refused.getMessage().contains("'vault'") && refused.getMessage().contains("older copy"),
                refused.getMessage());
    }

    @Test
    @DisplayName("A move that keeps a database finding three empty ones is refused: they are not the ones it was validated on")
    void keptButEmptyIsRefused() {
        IsolatedDatabases set = IsolatedDatabases.create();

        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> InstallationIdentity
                .establish(set.databases, move(T10Databases.ACCOUNTS, DbMove.Content.KEEP, "x"), Map.of()));

        assertTrue(refused.getMessage().contains("carry no installation"), refused.getMessage());
    }

    @Test
    @DisplayName("Two rows are a hand-written table: T10 does not choose between them")
    void twoRowsAreRefused() throws SQLException {
        IsolatedDatabases set = IsolatedDatabases.create();
        InstallationIdentity.establish(set.databases, null, Map.of());
        set.execute(T10Databases.VAULT, "INSERT INTO confInstallation (installationId, placeSeal, createdAt) VALUES (?, ?, 0)",
                "autre", "autre");

        assertThrows(IllegalStateException.class, () -> InstallationIdentity.read(set.databases.vault()));
        assertFalse(InstallationIdentity.consistent(set.databases));
    }

    @Test
    @DisplayName("A pool looked at before T10 built anything there holds nothing; one T10 built holds its row")
    void peekThroughAPool() throws SQLException {
        JdbcDataSource untouched = IsolatedDatabases.newSources().get(T10Databases.ACCOUNTS);
        assertTrue(InstallationIdentity.peek(untouched).isEmpty());

        IsolatedDatabases set = IsolatedDatabases.create();
        Map<DbStore, String> seals = InstallationIdentity.establish(set.databases, null, Map.of());
        assertEquals(seals.get(T10Databases.ACCOUNTS),
                InstallationIdentity.peek(set.sources.get(T10Databases.ACCOUNTS)).orElseThrow().seal());
    }
}
