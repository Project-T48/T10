package com.projectt48.T10.db;

import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.records.DbConfig;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which instance each database belongs to: three new ones are this instance's, three that go together
 * are kept, and anything else — two instances, another instance's, a database new beside the others,
 * an older copy — is refused unless a move said so (docs/PLAN-STRUCTURE-BASES.md, decisions 41 and 42).
 */
@Tag("platform")
class InstallationIdentityTest {

    private static String installationOf(T10Databases databases, DbStore store) {
        return InstallationIdentity.read(databases.get(store)).orElseThrow().installationId();
    }

    private static DbMove.StoreMove storeMove(DbMove.Content content) {
        return new DbMove.StoreMove(DbPlace.internal(DbConfig.h2Local(), DbPlace.Origin.SCREEN), content);
    }

    /** A move of one database, on this instance. */
    private static DbMove move(DbStore store, DbMove.Content content, String installationId) {
        DbMove.StoreMove storeMove = storeMove(content);
        return new DbMove(store.equals(T10Databases.ACCOUNTS) ? storeMove : null,
                store.equals(T10Databases.VAULT) ? storeMove : null,
                store.equals(T10Databases.CONFIGURATION) ? storeMove : null, installationId, installationId,
                null, false, 0L);
    }

    /** A move of the three databases, with the same content. */
    private static DbMove moveOfThree(DbMove.Content content, String installationId, String importSet,
                                      boolean takesOther) {
        DbMove.StoreMove storeMove = storeMove(content);
        return new DbMove(storeMove, storeMove, storeMove, installationId, T10Instance.id(), importSet, takesOther, 0L);
    }

    /** Makes the three databases carry {@code installation}, as another instance's would. */
    private static void carry(IsolatedDatabases set, String installation) throws SQLException {
        for (DbStore store : T10Databases.STORES) {
            set.execute(store, "UPDATE confInstallation SET installationId = ?", installation);
        }
    }

    @Test
    @DisplayName("Three new databases are this instance's, each with its own seal")
    void threeNewDatabasesAreThisInstances() {
        IsolatedDatabases set = IsolatedDatabases.create();

        Map<DbStore, String> seals = InstallationIdentity.establish(set.databases, null, Map.of());

        assertEquals(T10Instance.id(), InstallationIdentity.current(set.databases).orElseThrow());
        for (DbStore store : T10Databases.STORES) {
            assertEquals(T10Instance.id(), installationOf(set.databases, store));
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
    @DisplayName("The databases of two instances are never used together")
    void twoInstancesAreRefused() throws SQLException {
        IsolatedDatabases one = IsolatedDatabases.create();
        IsolatedDatabases other = IsolatedDatabases.create();
        InstallationIdentity.establish(one.databases, null, Map.of());
        InstallationIdentity.establish(other.databases, null, Map.of());
        carry(other, "zother");
        Map<DbStore, DataSource> mixed = new HashMap<>(one.sources);
        mixed.put(T10Databases.ACCOUNTS, other.sources.get(T10Databases.ACCOUNTS));
        T10Databases databases = IsolatedDatabases.open(mixed);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> InstallationIdentity.establish(databases, null, Map.of()));

        assertTrue(refused.getMessage().contains("different instances"), refused.getMessage());
        assertFalse(InstallationIdentity.consistent(databases), "Nor swept as if they were");
    }

    @Test
    @DisplayName("Another instance's databases are refused, at a first start as at the next ones")
    void anotherInstancesDatabasesAreRefused() throws SQLException {
        IsolatedDatabases set = IsolatedDatabases.create();
        Map<DbStore, String> seals = InstallationIdentity.establish(set.databases, null, Map.of());
        carry(set, "zother");

        for (Map<DbStore, String> expected : List.of(Map.<DbStore, String>of(), seals)) {
            IllegalStateException refused = assertThrows(IllegalStateException.class,
                    () -> InstallationIdentity.establish(set.databases, null, expected));
            assertTrue(refused.getMessage().contains("instance zother"), refused.getMessage());
            assertTrue(refused.getMessage().contains("withDefaultRealm"), "It says where the instance is given");
        }
        assertEquals("zother", installationOf(set.databases, T10Databases.VAULT), "Nothing written");
        assertFalse(InstallationIdentity.consistent(set.databases), "Never swept as this instance's");
    }

    @Test
    @DisplayName("An installation from before the instances becomes this instance's, once its seals are the expected ones")
    void formerInstallationIsClaimed() throws SQLException {
        IsolatedDatabases set = IsolatedDatabases.create();
        Map<DbStore, String> seals = InstallationIdentity.establish(set.databases, null, Map.of());
        carry(set, UUID.randomUUID().toString());

        assertEquals(seals, InstallationIdentity.establish(set.databases, null, seals));

        for (DbStore store : T10Databases.STORES) {
            assertEquals(T10Instance.id(), installationOf(set.databases, store));
        }
        assertTrue(InstallationIdentity.consistent(set.databases));
    }

    @Test
    @DisplayName("An installation from before the instances with another seal is an older copy: refused")
    void formerInstallationWithAnotherSealIsRefused() throws SQLException {
        IsolatedDatabases set = IsolatedDatabases.create();
        Map<DbStore, String> seals = new HashMap<>(InstallationIdentity.establish(set.databases, null, Map.of()));
        String former = UUID.randomUUID().toString();
        carry(set, former);
        seals.put(T10Databases.ACCOUNTS, UUID.randomUUID().toString());

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> InstallationIdentity.establish(set.databases, null, seals));

        assertTrue(refused.getMessage().contains("older copy"), refused.getMessage());
        assertEquals(former, installationOf(set.databases, T10Databases.VAULT));
    }

    @Test
    @DisplayName("The three databases of another instance, taken by a move, become this instance's with their seals")
    void anotherInstanceTakenByAMove() throws SQLException {
        IsolatedDatabases set = IsolatedDatabases.create();
        Map<DbStore, String> seals = InstallationIdentity.establish(set.databases, null, Map.of());
        carry(set, "zother");

        Map<DbStore, String> after = InstallationIdentity.establish(set.databases,
                moveOfThree(DbMove.Content.KEEP, "zother", null, true), Map.of());

        assertEquals(seals, after, "Kept, not new: the same seals");
        for (DbStore store : T10Databases.STORES) {
            assertEquals(T10Instance.id(), installationOf(set.databases, store));
        }
        assertTrue(InstallationIdentity.consistent(set.databases));
    }

    @Test
    @DisplayName("A set imported over another instance's databases makes three new ones of this instance")
    void importOverAnotherInstance() throws SQLException {
        IsolatedDatabases set = IsolatedDatabases.create();
        Map<DbStore, String> seals = InstallationIdentity.establish(set.databases, null, Map.of());
        carry(set, "zother");

        Map<DbStore, String> after = InstallationIdentity.establish(set.databases,
                moveOfThree(DbMove.Content.IMPORT, T10Instance.id(), "set-1", true), seals);

        for (DbStore store : T10Databases.STORES) {
            assertNotEquals(seals.get(store), after.get(store), "Imported: a new database");
            assertEquals(T10Instance.id(), installationOf(set.databases, store));
        }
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
    @DisplayName("The databases just filled from a set are new ones: new seals, the same instance")
    void importedDatabasesAreResealed() {
        IsolatedDatabases set = IsolatedDatabases.create();
        Map<DbStore, String> seals = InstallationIdentity.establish(set.databases, null, Map.of());

        Map<DbStore, String> after = InstallationIdentity.establish(set.databases,
                moveOfThree(DbMove.Content.IMPORT, T10Instance.id(), "set-1", false), seals);

        for (DbStore store : T10Databases.STORES) {
            assertNotEquals(seals.get(store), after.get(store));
            assertEquals(T10Instance.id(), installationOf(set.databases, store));
        }
    }

    @Test
    @DisplayName("An older copy of a database of this instance is refused")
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
                .establish(set.databases, move(T10Databases.ACCOUNTS, DbMove.Content.KEEP, T10Instance.id()), Map.of()));

        assertTrue(refused.getMessage().contains("carry no instance"), refused.getMessage());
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
