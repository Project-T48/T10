package com.projectt48.T10.functions;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.records.DbCredentials;
import com.projectt48.T10.records.RealmConfigOverride;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;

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
 * repointed elsewhere: realm overrides, the DB target itself, and the admin audit trail.
 */
@Tag("platform")
class LocalFilesTest {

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

        LocalFiles.writeObjectFormatXML(CommonDir.configurationT10, name, original);
        Object reread = LocalFiles.readObjectFromModelXML(CommonDir.configurationT10, name, RealmConfigOverride.class);

        assertNotNull(reread, "Le modèle doit être relisible");
        assertEquals(original, reread, "Le round-trip XML doit préserver tous les champs");
    }

    @Test
    @DisplayName("Reading a file that does not exist yields null, not an exception")
    void readingAbsentFileYieldsNull() {
        // The seeding path in AppContext depends on this: "no override file yet" must be an
        // ordinary answer, not an error.
        assertNull(LocalFiles.readObjectFromModelXML(CommonDir.configurationT10,
                "inexistant-" + UUID.randomUUID(), RealmConfigOverride.class));
    }

    @Test
    @DisplayName("Deleting removes the file")
    void deleteRemovesTheFile() {
        RealmConfigOverride original = new RealmConfigOverride(
                "realm-x", "App", false, true, false, false, 30);
        LocalFiles.writeObjectFormatXML(CommonDir.configurationT10, name, original);
        assertNotNull(LocalFiles.readObjectFromModelXML(CommonDir.configurationT10, name, RealmConfigOverride.class));

        LocalFiles.deleteXML(CommonDir.configurationT10, name);

        assertNull(LocalFiles.readObjectFromModelXML(CommonDir.configurationT10, name, RealmConfigOverride.class));
    }

    @Test
    @DisplayName("Deleting an absent file is harmless")
    void deletingAbsentFileIsHarmless() {
        LocalFiles.deleteXML(CommonDir.configurationT10, "jamais-ecrit-" + UUID.randomUUID());
    }

    @Test
    @DisplayName("A rewrite replaces the previous content instead of appending to it")
    void rewriteReplacesContent() {
        LocalFiles.writeObjectFormatXML(CommonDir.configurationT10, name,
                new RealmConfigOverride("realm-x", "Premier", false, true, false, false, 30));
        LocalFiles.writeObjectFormatXML(CommonDir.configurationT10, name,
                new RealmConfigOverride("realm-x", "Second", true, false, true, true, 60));

        RealmConfigOverride reread = (RealmConfigOverride) LocalFiles.readObjectFromModelXML(
                CommonDir.configurationT10, name, RealmConfigOverride.class);

        assertEquals("Second", reread.appName(), "La réécriture doit remplacer, pas fusionner");
        assertTrue(reread.darkTheme());
    }

    @Test
    @DisplayName("appendLine accumulates lines in order")
    void appendLineAccumulatesInOrder() {
        // The audit trail is append-only by design: it must survive the DB being unreachable, so it
        // never goes through the database at all.
        LocalFiles.appendLine(CommonDir.adminAuditLog, name, "premiere");
        LocalFiles.appendLine(CommonDir.adminAuditLog, name, "deuxieme");
        LocalFiles.appendLine(CommonDir.adminAuditLog, name, "troisieme");

        List<String> lines = LocalFiles.readLines(CommonDir.adminAuditLog, name);

        assertEquals(List.of("premiere", "deuxieme", "troisieme"), lines,
                "L'ordre chronologique doit être préservé");
    }

    @Test
    @DisplayName("Reading an audit file that does not exist yields an empty list")
    void readingAbsentLogYieldsEmptyList() {
        assertTrue(LocalFiles.readLines(CommonDir.adminAuditLog, "jamais-ecrit-" + UUID.randomUUID()).isEmpty());
    }

    @Test
    @DisplayName("Appended lines preserve accented characters")
    void appendedLinesPreserveAccents() {
        // Audit details are French free text
        LocalFiles.appendLine(CommonDir.adminAuditLog, name, "réalm modifié — clé générée à 15h");

        assertEquals("réalm modifié — clé générée à 15h",
                LocalFiles.readLines(CommonDir.adminAuditLog, name).getFirst());
    }

    @Test
    @DisplayName("Database credentials are generated once, then read back unchanged")
    void credentialsAreGeneratedOnce() {
        DbCredentials first = LocalFiles.generatePasswordBase(CommonDir.configurationT10, name, null);
        DbCredentials second = LocalFiles.generatePasswordBase(CommonDir.configurationT10, name, null);

        assertEquals(first, second, "Les identifiants d'une base ne doivent jamais changer d'un démarrage à l'autre");
    }

    @Test
    @DisplayName("Credentials that are there but cannot be read are never generated over")
    void unreadableCredentialsAreNotGeneratedOver() throws IOException {
        String damaged = "ceci n'est pas un fichier d'identifiants";
        Path file = Path.of(I18n.getPath(CommonDir.configurationT10, "credential-" + name + ".xml"));
        Files.createDirectories(file.getParent());
        Files.writeString(file, damaged, StandardCharsets.UTF_8);

        assertThrows(RuntimeException.class,
                () -> LocalFiles.generatePasswordBase(CommonDir.configurationT10, name, null));
        assertEquals(damaged, Files.readString(file, StandardCharsets.UTF_8),
                "Le fichier existant ne doit pas être remplacé");
    }
}
