package com.projectt48.T10.functions;

import com.projectt48.T10.db.DbStore;
import com.projectt48.T10.db.T10Databases;
import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.records.DbConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The database target an administrator saves from the panel, one per database: taken at the next
 * start, its password sealed on disk, refused when it carries what the panel may not save, and
 * forgotten by "reset to the host's default" — including once a start has already applied it.
 */
@Tag("platform")
class DbTargetConfigStoreTest {

    private static final String PASSWORD = "mot-de-passe-de-la-base";
    private static final DbStore STORE = T10Databases.ACCOUNTS;
    private static final String FILE = "target-accounts";

    @AfterEach
    void leaveNoTargetBehind() {
        // Any later start in this JVM would otherwise run on it.
        T10Databases.STORES.forEach(DbTargetConfigStore::clear);
    }

    private static DbConfig target() {
        return DbConfig.update(DatabaseType.POSTGRESQL_REMOTE, "db.test", 5432, "t10", PASSWORD, 2, 10, 30_000L);
    }

    private static DbConfig applied() {
        return (DbConfig) LocalFiles.readObjectFromModelXML(CommonDir.dbConf, FILE, DbConfig.class);
    }

    @Test
    @DisplayName("Resetting forgets a target a previous start already applied")
    void clearForgetsAnAppliedTarget() {
        DbTargetConfigStore.saveTempo(STORE, target());

        assertTrue(DbTargetConfigStore.load(STORE).isPresent(), "La cible enregistrée doit être prise au démarrage suivant");
        assertTrue(DbTargetConfigStore.load(STORE).isPresent(), "…et le rester aux démarrages d'après");

        DbTargetConfigStore.clear(STORE);

        assertTrue(DbTargetConfigStore.load(STORE).isEmpty(),
                "Revenir à la base de l'hôte doit oublier aussi la cible déjà appliquée");
    }

    @Test
    @DisplayName("Each database has its own target")
    void eachDatabaseHasItsOwnTarget() {
        DbTargetConfigStore.saveTempo(STORE, target().withSchema("accounts_t10"));

        assertTrue(DbTargetConfigStore.load(T10Databases.VAULT).isEmpty(),
                "La cible d'une base ne doit pas devenir celle d'une autre");
        assertEquals("accounts_t10", DbTargetConfigStore.load(STORE).orElseThrow().schema());
    }

    @Test
    @DisplayName("Reading the next target applies nothing")
    void nextAppliesNothing() {
        DbTargetConfigStore.saveTempo(STORE, target());

        assertEquals(PASSWORD, DbTargetConfigStore.next(STORE).orElseThrow().password());
        assertNull(applied(), "Lire la cible à venir ne doit pas l'appliquer");
    }

    @Test
    @DisplayName("The password is sealed on disk, and comes back in clear for the connection")
    void passwordIsSealedOnDisk() {
        DbTargetConfigStore.saveTempo(STORE, target());

        DbConfig pending = (DbConfig) LocalFiles.readObjectFromModelXML(CommonDir.dbTargetConf, FILE,
                DbConfig.class);
        assertTrue(SecretCipher.isSealed(pending.password()), "Le mot de passe ne doit pas être écrit en clair");
        assertFalse(pending.password().contains(PASSWORD));

        assertEquals(PASSWORD, DbTargetConfigStore.load(STORE).orElseThrow().password());
        assertTrue(SecretCipher.isSealed(applied().password()), "…ni dans la cible appliquée");
    }

    @Test
    @DisplayName("A password written in clear by hand is sealed at the next start")
    void clearPasswordIsSealedAtLoad() {
        LocalFiles.writeObjectFormatXML(CommonDir.dbConf, FILE, target());

        assertEquals(PASSWORD, DbTargetConfigStore.load(STORE).orElseThrow().password());
        assertTrue(SecretCipher.isSealed(applied().password()));
    }

    @Test
    @DisplayName("A target the panel may not save is refused, and nothing is written")
    void refusedTargetIsNotWritten() {
        assertThrows(IllegalArgumentException.class,
                () -> DbTargetConfigStore.saveTempo(STORE, target().withParameter("socketFactory", "org.exemple.Usine")));
        assertThrows(IllegalArgumentException.class,
                () -> DbTargetConfigStore.saveTempo(STORE, target().withSchema("Accounts; DROP")));

        assertTrue(DbTargetConfigStore.load(STORE).isEmpty());
    }

    @Test
    @DisplayName("A stored target the rules refuse stops the start, and says why")
    void refusedStoredTargetStopsTheStart() {
        LocalFiles.writeObjectFormatXML(CommonDir.dbConf, FILE, target().withParameter("loggerFile", "C:/temp/pg.log"));

        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> DbTargetConfigStore.load(STORE));
        assertTrue(refused.getMessage().contains("loggerFile"), refused.getMessage());
    }
}
