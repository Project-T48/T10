package com.projectt48.T10.functions;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.enums.DatabaseType;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.records.AccountDbConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The database target an administrator saves from the panel: taken at the next start, its password
 * sealed on disk, refused when it carries what the panel may not save, and forgotten by "reset to
 * the host's default" — including once a start has already applied it.
 */
@Tag("platform")
class DbTargetConfigStoreTest {

    private static final String PASSWORD = "mot-de-passe-de-la-base";
    private static final String PENDING = "dbTargetConfig";

    @AfterEach
    void leaveNoTargetBehind() {
        // Any later start in this JVM would otherwise run on it.
        DbTargetConfigStore.clear();
    }

    private static AccountDbConfig target() {
        return AccountDbConfig.update(DatabaseType.POSTGRESQL_REMOTE, "db.test", 5432, "t10", PASSWORD, 2, 10, 30_000L);
    }

    private static AccountDbConfig applied() {
        return (AccountDbConfig) LocalFiles.readObjectFromModelXML(CommonDir.dbConf,
                CommonDir.dataBaseConfName.getValue(), AccountDbConfig.class);
    }

    @Test
    @DisplayName("Resetting forgets a target a previous start already applied")
    void clearForgetsAnAppliedTarget() {
        DbTargetConfigStore.saveTempo(target());

        assertTrue(DbTargetConfigStore.load().isPresent(), "La cible enregistrée doit être prise au démarrage suivant");
        assertTrue(DbTargetConfigStore.load().isPresent(), "…et le rester aux démarrages d'après");

        DbTargetConfigStore.clear();

        assertTrue(DbTargetConfigStore.load().isEmpty(),
                "Revenir à la base de l'hôte doit oublier aussi la cible déjà appliquée");
    }

    @Test
    @DisplayName("The password is sealed on disk, and comes back in clear for the connection")
    void passwordIsSealedOnDisk() {
        DbTargetConfigStore.saveTempo(target());

        AccountDbConfig pending = (AccountDbConfig) LocalFiles.readObjectFromModelXML(CommonDir.dbTargetConf, PENDING,
                AccountDbConfig.class);
        assertTrue(SecretCipher.isSealed(pending.password()), "Le mot de passe ne doit pas être écrit en clair");
        assertFalse(pending.password().contains(PASSWORD));

        assertEquals(PASSWORD, DbTargetConfigStore.load().orElseThrow().password());
        assertTrue(SecretCipher.isSealed(applied().password()), "…ni dans la cible appliquée");
    }

    @Test
    @DisplayName("A password written in clear by an earlier version is sealed at the next start")
    void clearPasswordIsSealedAtLoad() {
        LocalFiles.writeObjectFormatXML(CommonDir.dbConf, CommonDir.dataBaseConfName.getValue(), target());

        assertEquals(PASSWORD, DbTargetConfigStore.load().orElseThrow().password());
        assertTrue(SecretCipher.isSealed(applied().password()));
    }

    @Test
    @DisplayName("A target the panel may not save is refused, and nothing is written")
    void refusedTargetIsNotWritten() {
        assertThrows(IllegalArgumentException.class,
                () -> DbTargetConfigStore.saveTempo(target().withParameter("socketFactory", "org.exemple.Usine")));

        assertTrue(DbTargetConfigStore.load().isEmpty());
    }

    @Test
    @DisplayName("A stored target the rules refuse stops the start, and says why")
    void refusedStoredTargetStopsTheStart() {
        LocalFiles.writeObjectFormatXML(CommonDir.dbConf, CommonDir.dataBaseConfName.getValue(),
                target().withParameter("loggerFile", "C:/temp/pg.log"));

        IllegalStateException refused = assertThrows(IllegalStateException.class, DbTargetConfigStore::load);
        assertTrue(refused.getMessage().contains("loggerFile"), refused.getMessage());
    }
}
