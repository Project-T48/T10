package com.projectt48.T10.functions;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.records.DbCredentials;
import com.projectt48.T10.records.RealmConfigOverride;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The local-file persistence layer used for everything that must survive the database being
 * repointed elsewhere: realm overrides, the DB target itself, and the admin audit trail. Writes
 * land under target/t10-test-data via the T10_DATA_DIR surefire variable (see DatabaseTestBase's
 * note) — no AccountDbManager needed here, this layer is pure file IO.
 */
class UtilSaveTest {

    private String name;

    @BeforeEach
    void setUp() {
        // Files persist in target/ between runs, so each test works on its own file.
        name = "test-" + UUID.randomUUID();
    }

    @Test
    @DisplayName("An XML round-trip returns an equal object")
    void xmlRoundTrip() {
        RealmConfigOverride original = new RealmConfigOverride(
                "realm-x", "Mon Application", true, false, true, false, 15);

        utilSave.writeObjectFormatXML(CommonDir.realmConfigConf, name, original);
        Object reread = utilSave.readObjectFromModelXML(CommonDir.realmConfigConf, name, RealmConfigOverride.class);

        assertNotNull(reread, "Le modèle doit être relisible");
        assertEquals(original, reread, "Le round-trip XML doit préserver tous les champs");
    }

    @Test
    @DisplayName("Reading a file that does not exist yields null, not an exception")
    void readingAbsentFileYieldsNull() {
        // The seeding path in AppContext depends on this: "no override file yet" must be an
        // ordinary answer, not an error.
        assertNull(utilSave.readObjectFromModelXML(CommonDir.realmConfigConf,
                "inexistant-" + UUID.randomUUID(), RealmConfigOverride.class));
    }

    @Test
    @DisplayName("Deleting removes the file")
    void deleteRemovesTheFile() {
        RealmConfigOverride original = new RealmConfigOverride(
                "realm-x", "App", false, true, false, false, 30);
        utilSave.writeObjectFormatXML(CommonDir.realmConfigConf, name, original);
        assertNotNull(utilSave.readObjectFromModelXML(CommonDir.realmConfigConf, name, RealmConfigOverride.class));

        utilSave.deleteXML(CommonDir.realmConfigConf, name);

        assertNull(utilSave.readObjectFromModelXML(CommonDir.realmConfigConf, name, RealmConfigOverride.class));
    }

    @Test
    @DisplayName("Deleting an absent file is harmless")
    void deletingAbsentFileIsHarmless() {
        utilSave.deleteXML(CommonDir.realmConfigConf, "jamais-ecrit-" + UUID.randomUUID());
    }

    @Test
    @DisplayName("A rewrite replaces the previous content instead of appending to it")
    void rewriteReplacesContent() {
        utilSave.writeObjectFormatXML(CommonDir.realmConfigConf, name,
                new RealmConfigOverride("realm-x", "Premier", false, true, false, false, 30));
        utilSave.writeObjectFormatXML(CommonDir.realmConfigConf, name,
                new RealmConfigOverride("realm-x", "Second", true, false, true, true, 60));

        RealmConfigOverride reread = (RealmConfigOverride) utilSave.readObjectFromModelXML(
                CommonDir.realmConfigConf, name, RealmConfigOverride.class);

        assertEquals("Second", reread.appName(), "La réécriture doit remplacer, pas fusionner");
        assertTrue(reread.darkTheme());
    }

    @Test
    @DisplayName("appendLine accumulates lines in order")
    void appendLineAccumulatesInOrder() {
        // The audit trail is append-only by design: it must survive the DB being unreachable, so
        // it never goes through the database at all.
        utilSave.appendLine(CommonDir.adminAuditLog, name, "premiere");
        utilSave.appendLine(CommonDir.adminAuditLog, name, "deuxieme");
        utilSave.appendLine(CommonDir.adminAuditLog, name, "troisieme");

        List<String> lines = utilSave.readLines(CommonDir.adminAuditLog, name);

        assertEquals(List.of("premiere", "deuxieme", "troisieme"), lines,
                "L'ordre chronologique doit être préservé");
    }

    @Test
    @DisplayName("Reading an audit file that does not exist yields an empty list")
    void readingAbsentLogYieldsEmptyList() {
        assertTrue(utilSave.readLines(CommonDir.adminAuditLog, "jamais-ecrit-" + UUID.randomUUID()).isEmpty());
    }

    @Test
    @DisplayName("Appended lines preserve accented characters")
    void appendedLinesPreserveAccents() {
        // Audit details are French free text; a wrong charset would corrupt the trail silently.
        utilSave.appendLine(CommonDir.adminAuditLog, name, "réalm modifié — clé générée à 15h");

        assertEquals("réalm modifié — clé générée à 15h",
                utilSave.readLines(CommonDir.adminAuditLog, name).getFirst());
    }

    @Test
    @DisplayName("Database credentials are generated once, then read back unchanged")
    void credentialsAreGeneratedOnce() {
        DbCredentials first = utilSave.generatePasswordBase(CommonDir.configurationT10, name, null);
        DbCredentials second = utilSave.generatePasswordBase(CommonDir.configurationT10, name, null);

        assertEquals(first, second, "Les identifiants d'une base ne doivent jamais changer d'un démarrage à l'autre");
    }

    @Test
    @DisplayName("Credentials that are there but cannot be read are never generated over")
    void unreadableCredentialsAreNotGeneratedOver() throws IOException {
        // A read failure used to look like "no file": new credentials were written over the old ones,
        // and the database encrypted with them could never be opened again.
        String damaged = "ceci n'est pas un fichier d'identifiants";
        Path file = Path.of(i18n.getPath(CommonDir.configurationT10, "credential-" + name + ".xml"));
        Files.createDirectories(file.getParent());
        Files.writeString(file, damaged, StandardCharsets.UTF_8);

        assertThrows(RuntimeException.class,
                () -> utilSave.generatePasswordBase(CommonDir.configurationT10, name, null));
        assertEquals(damaged, Files.readString(file, StandardCharsets.UTF_8),
                "Le fichier existant ne doit pas être remplacé");
    }
}
