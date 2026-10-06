package com.projectt48.T10.db;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The archive of the three databases: written in either container and read back whatever its name
 * says, its vault locked by the passphrase alone, and nothing in it but the four entries T10 writes.
 */
@Tag("platform")
class T10ArchiveTest {

    private static final char[] PASSPHRASE = "Phrase-D-Archive-2026!".toCharArray();

    private IsolatedDatabases set;
    private String installation;
    private String idUser;
    private String idKey;

    @BeforeEach
    void anInstallation() throws Exception {
        set = IsolatedDatabases.create();
        InstallationIdentity.establish(set.databases, null, Map.of());
        installation = InstallationIdentity.current(set.databases).orElseThrow();
        idUser = "archive-" + UUID.randomUUID();
        idKey = "key-" + UUID.randomUUID();
        set.execute(T10Databases.ACCOUNTS, "INSERT INTO confUser (idUser, email) VALUES (?, ?)", idUser, idUser + "@example.com");
        set.execute(T10Databases.VAULT, "INSERT INTO confEncryptKeyVault (idTransaction, keySymmetric, createdAt) VALUES (?, ?, 1)",
                idKey, "cle");
    }

    @ParameterizedTest
    @EnumSource(ArchiveFormat.class)
    @DisplayName("An archive reads back whole: its manifest, the two exports in clear, the vault locked")
    void archiveReadsBack(ArchiveFormat format) {
        byte[] bytes = T10Archive.write(format, set.transfers(), installation, PASSPHRASE);

        assertEquals(Optional.of(format), ArchiveFormat.detect(bytes));
        T10Archive archive = T10Archive.read(bytes);
        assertEquals(installation, archive.installationId());
        assertEquals(com.projectt48.T10.functions.T10Version.version(), archive.t10Version());
        assertTrue(archive.accounts().contains(idUser));
        assertTrue(archive.accounts().contains(installation), "The installation's row travels with its database");
        assertTrue(archive.configuration().contains("-- T10 base : configuration\n"));
        String vault = new String(archive.vaultLocked(), StandardCharsets.ISO_8859_1);
        assertFalse(vault.contains(idKey) || vault.contains("INSERT INTO"), "The vault is never in clear");
    }

    @Test
    @DisplayName("The vault opens with the passphrase only, and is checked as the vault's export")
    void vaultOpensWithThePassphraseOnly() {
        T10Archive archive = T10Archive.read(T10Archive.write(ArchiveFormat.ZIP, set.transfers(), installation, PASSPHRASE));
        DatabaseTransferService vault = set.transfer(T10Databases.VAULT);

        assertDoesNotThrow(() -> StructureMoves.checkVault(archive, PASSPHRASE.clone(), vault, DbEngine.H2));
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> StructureMoves.checkVault(archive, "Mauvaise-Phrase-2026!".toCharArray(), vault, DbEngine.H2));
        assertTrue(refused.getMessage().contains("Wrong passphrase"), refused.getMessage());
    }

    @Test
    @DisplayName("Its name says its date, in UTC, and its container")
    void fileName() {
        Instant created = Instant.parse("2026-10-06T21:04:05Z");

        assertEquals("t10-archive-20261006-210405.zip", T10Archive.fileName(ArchiveFormat.ZIP, created));
        assertEquals("t10-archive-20261006-210405.tar.gz", T10Archive.fileName(ArchiveFormat.TAR_GZ, created));
    }

    // ===== What is refused =====

    private static byte[] zip(Map<String, String> entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                zip.putNextEntry(new ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static Map<String, String> validEntries(String manifest) {
        Map<String, String> entries = new LinkedHashMap<>();
        entries.put("manifest.txt", manifest);
        entries.put("accounts.sql", "-- T10 base : accounts\n");
        entries.put("configuration.sql", "-- T10 base : configuration\n");
        entries.put("vault.sql.gevf", "verrouillé");
        return entries;
    }

    private static final String MANIFEST = "T10 archive\nformat=1\nt10=0.0.144\ncreated=2026-10-06T21:04:05Z\n"
            + "installation=abc\n";

    @Test
    @DisplayName("A hand-made archive of the same four entries reads — the container is not what is trusted")
    void handMadeArchiveReads() throws IOException {
        assertEquals("abc", T10Archive.read(zip(validEntries(MANIFEST))).installationId());
    }

    @Test
    @DisplayName("An entry T10 does not write is refused: nothing is ever unpacked where the archive says")
    void unexpectedEntryIsRefused() throws IOException {
        for (String name : new String[]{"../evil.sql", "autre.txt", "dossier/accounts.sql"}) {
            Map<String, String> entries = validEntries(MANIFEST);
            entries.put(name, "x");

            IllegalStateException refused = assertThrows(IllegalStateException.class, () -> T10Archive.read(zip(entries)));
            assertTrue(refused.getMessage().contains("unexpected entry"), refused.getMessage());
        }
    }

    @Test
    @DisplayName("A missing entry, a foreign manifest or a newer format is refused with the reason")
    void incompleteOrForeignArchiveIsRefused() throws IOException {
        Map<String, String> missing = validEntries(MANIFEST);
        missing.remove("vault.sql.gevf");
        assertTrue(assertThrows(IllegalStateException.class, () -> T10Archive.read(zip(missing)))
                .getMessage().contains("no vault.sql.gevf"));

        assertTrue(assertThrows(IllegalStateException.class,
                () -> T10Archive.read(zip(validEntries("Autre chose\nformat=1\n")))).getMessage().contains("manifest"));

        assertTrue(assertThrows(IllegalStateException.class,
                () -> T10Archive.read(zip(validEntries(MANIFEST.replace("format=1", "format=2"))))).getMessage()
                .contains("newer version"));

        assertTrue(assertThrows(IllegalStateException.class,
                () -> T10Archive.read(zip(validEntries(MANIFEST.replace("installation=abc\n", ""))))).getMessage()
                .contains("no installation"));
    }

    @Test
    @DisplayName("A file that is neither zip nor tar.gz is refused before anything is read")
    void unknownContainerIsRefused() {
        byte[] text = "-- T10 base : accounts\n".getBytes(StandardCharsets.UTF_8);

        assertEquals(Optional.empty(), ArchiveFormat.detect(text));
        assertThrows(IllegalStateException.class, () -> T10Archive.read(text));
    }

    @Test
    @DisplayName("An entry present twice is refused")
    void duplicateEntryIsRefused() throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        validEntries(MANIFEST).forEach((name, content) -> entries.put(name, content.getBytes(StandardCharsets.UTF_8)));
        ByteArrayOutputStream once = new ByteArrayOutputStream();
        ArchiveFormat.TAR_GZ.write(entries, Instant.now(), once);
        // A tar is a sequence of entries: the same one again after the first.
        Map<String, byte[]> twice = new LinkedHashMap<>(entries);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeTarTwice(twice, out);

        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> T10Archive.read(out.toByteArray()));
        assertTrue(refused.getMessage().contains("twice"), refused.getMessage());
        assertEquals("abc", T10Archive.read(once.toByteArray()).installationId(), "Written once, it reads");
    }

    private static void writeTarTwice(Map<String, byte[]> entries, ByteArrayOutputStream out) throws IOException {
        java.util.zip.GZIPOutputStream gzip = new java.util.zip.GZIPOutputStream(out);
        org.apache.commons.compress.archivers.tar.TarArchiveOutputStream tar =
                new org.apache.commons.compress.archivers.tar.TarArchiveOutputStream(gzip);
        for (int round = 0; round < 2; round++) {
            for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
                if (round == 1 && !entry.getKey().equals("accounts.sql")) {
                    continue;
                }
                org.apache.commons.compress.archivers.tar.TarArchiveEntry tarEntry =
                        new org.apache.commons.compress.archivers.tar.TarArchiveEntry(entry.getKey());
                tarEntry.setSize(entry.getValue().length);
                tar.putArchiveEntry(tarEntry);
                tar.write(entry.getValue());
                tar.closeArchiveEntry();
            }
        }
        tar.finish();
        gzip.finish();
    }
}
