package com.projectt48.T10.db;

import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An export set (docs/PLAN-STRUCTURE-BASES.md, decision 32): the three databases at one instant in
 * either container, the vault locked by the passphrase alone, each file marked with the set — and the
 * three files taken back by the « Import » view, which takes nothing else.
 */
@Tag("platform")
class T10ArchiveTest {

    private static final char[] PASSPHRASE = "Phrase-D-Archive-2026!".toCharArray();

    @TempDir
    Path tempDir;

    private IsolatedDatabases set;
    private String installation;
    private String idUser;
    private String idKey;
    private ImportSet imported;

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
        imported = ImportSet.create();
    }

    @AfterEach
    void closeTheImport() {
        imported.close();
        PendingRestore.cancel();
    }

    /** The entries of an archive, as an operator unpacks it. */
    private static Map<String, byte[]> unpack(ArchiveFormat format, byte[] archive) throws IOException {
        Map<String, byte[]> entries = new LinkedHashMap<>();
        if (format == ArchiveFormat.ZIP) {
            try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(archive))) {
                for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    entries.put(entry.getName(), zip.readAllBytes());
                }
            }
        } else {
            try (InputStream gzip = new GZIPInputStream(new ByteArrayInputStream(archive));
                 TarArchiveInputStream tar = new TarArchiveInputStream(gzip)) {
                for (TarArchiveEntry entry = tar.getNextEntry(); entry != null; entry = tar.getNextEntry()) {
                    entries.put(entry.getName(), tar.readAllBytes());
                }
            }
        }
        return entries;
    }

    /** The set exported, its files unpacked into the temporary folder — by name. */
    private Map<String, Path> exportedFiles(ArchiveFormat format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        T10Archive.write(format, set.transfers(), PASSPHRASE.clone(), out);
        Path folder = Files.createTempDirectory(tempDir, "unpacked");
        Map<String, Path> files = new LinkedHashMap<>();
        for (Map.Entry<String, byte[]> entry : unpack(format, out.toByteArray()).entrySet()) {
            files.put(entry.getKey(), Files.write(folder.resolve(entry.getKey()), entry.getValue()));
        }
        return files;
    }

    @ParameterizedTest
    @EnumSource(ArchiveFormat.class)
    @DisplayName("A set holds its manifest, the two exports in clear and the vault locked — each marked with the set")
    void setHoldsItsFourEntries(ArchiveFormat format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        ExportHeader.SetMark mark = T10Archive.write(format, set.transfers(), PASSPHRASE.clone(), out);

        Map<String, byte[]> entries = unpack(format, out.toByteArray());
        assertEquals(Set.of("manifest.txt", "accounts.sql", "configuration.sql", "vault.sql.gevf"), entries.keySet());
        assertEquals(installation, mark.installationId());
        String manifest = new String(entries.get("manifest.txt"), StandardCharsets.UTF_8);
        assertTrue(manifest.contains("set=" + mark.setId()), manifest);
        assertTrue(manifest.contains("installation=" + installation), manifest);
        String accounts = new String(entries.get("accounts.sql"), StandardCharsets.UTF_8);
        assertTrue(accounts.contains(idUser));
        assertTrue(accounts.contains("-- T10 jeu : " + mark.setId() + "\n"), "Each file names its set");
        assertTrue(new String(entries.get("configuration.sql"), StandardCharsets.UTF_8)
                .contains("-- T10 jeu : " + mark.setId() + "\n"));
        String vault = new String(entries.get("vault.sql.gevf"), StandardCharsets.ISO_8859_1);
        assertFalse(vault.contains(idKey) || vault.contains("INSERT INTO"), "The vault is never in clear");
    }

    @Test
    @DisplayName("Its name says what it is, its date in UTC, and its container")
    void fileName() {
        Instant created = Instant.parse("2026-10-06T21:04:05Z");

        assertEquals("t10-export-20261006-210405.zip",
                T10Archive.fileName(T10Archive.EXPORT_PREFIX, ArchiveFormat.ZIP, created));
        assertEquals("t10-archive-20261006-210405.tar.gz",
                T10Archive.fileName(T10Archive.BACKUP_PREFIX, ArchiveFormat.TAR_GZ, created));
    }

    @Test
    @DisplayName("Databases that do not carry one installation are not exported, and nothing is sent")
    void databasesOfTwoInstallationsAreNotExported() throws Exception {
        try (Connection connection = set.databases.configuration().getConnection();
             Statement statement = connection.createStatement()) {
            statement.executeUpdate("UPDATE confInstallation SET installationId = 'zother'");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> T10Archive.write(ArchiveFormat.ZIP, set.transfers(), PASSPHRASE.clone(), out));

        assertTrue(refused.getMessage().contains("zother"), refused.getMessage());
        assertEquals(0, out.size(), "Nothing is sent before the three are written");
    }

    // ===== The « Import » view =====

    private void give(Map<String, Path> files, DbStore store, char[] passphrase) {
        String name = T10Archive.fileOf(store);
        imported.add(store, files.get(name), name, passphrase, set.transfer(store));
    }

    @ParameterizedTest
    @EnumSource(ArchiveFormat.class)
    @DisplayName("The three files of an exported set are what the Import view takes, and it deposits them")
    void exportedFilesAreImported(ArchiveFormat format) throws IOException {
        Map<String, Path> files = exportedFiles(format);

        give(files, T10Databases.ACCOUNTS, null);
        give(files, T10Databases.CONFIGURATION, null);
        assertFalse(imported.complete(), "Two files are not an import");
        give(files, T10Databases.VAULT, PASSPHRASE.clone());

        assertTrue(imported.complete());
        assertEquals(installation, imported.mark().installationId());
        assertTrue(imported.entry(T10Databases.ACCOUNTS).orElseThrow().rows() > 0);
        imported.deposit(store -> DbEngine.H2, set.transfers());
        assertEquals(Set.copyOf(T10Databases.STORES), PendingRestore.deposited());
        for (DbStore store : T10Databases.STORES) {
            PendingRestore.checkDeposit(store, DbEngine.H2, imported.mark().setId());
        }
    }

    @Test
    @DisplayName("The vault's file opens with the passphrase only")
    void vaultOpensWithThePassphraseOnly() throws IOException {
        Map<String, Path> files = exportedFiles(ArchiveFormat.ZIP);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> give(files, T10Databases.VAULT, "Mauvaise-Phrase-2026!".toCharArray()));
        assertTrue(refused.getMessage().contains("passphrase"), refused.getMessage());
        assertThrows(IllegalStateException.class, () -> give(files, T10Databases.VAULT, null));
        assertTrue(imported.isEmpty());
    }

    @Test
    @DisplayName("The files of two sets are never one import")
    void filesOfTwoSetsAreRefused() throws IOException {
        Map<String, Path> first = exportedFiles(ArchiveFormat.ZIP);
        Map<String, Path> second = exportedFiles(ArchiveFormat.ZIP);
        give(first, T10Databases.ACCOUNTS, null);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> give(second, T10Databases.CONFIGURATION, null));

        assertTrue(refused.getMessage().contains("one set"), refused.getMessage());
        assertTrue(imported.entry(T10Databases.CONFIGURATION).isEmpty());
        give(second, T10Databases.ACCOUNTS, null);
        String secondSet = DatabaseTransferService.readHeader(ExportSource.of(second.get("accounts.sql")), "test").setId();
        assertEquals(secondSet, imported.mark().setId(), "A file given again replaces the one before");
    }

    @Test
    @DisplayName("A file given in another database's place is refused")
    void fileOfAnotherDatabaseIsRefused() throws IOException {
        Map<String, Path> files = exportedFiles(ArchiveFormat.ZIP);

        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> imported.add(
                T10Databases.ACCOUNTS, files.get("configuration.sql"), "configuration.sql", null,
                set.transfer(T10Databases.ACCOUNTS)));

        assertTrue(refused.getMessage().contains("configuration"), refused.getMessage());
        assertTrue(imported.isEmpty());
    }

    @Test
    @DisplayName("An archive is never a file the Import view takes")
    void archiveIsNotAnImportFile() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        T10Archive.write(ArchiveFormat.ZIP, set.transfers(), PASSPHRASE.clone(), out);
        Path archive = Files.write(tempDir.resolve("t10-export.zip"), out.toByteArray());

        assertThrows(IllegalStateException.class, () -> imported.add(T10Databases.ACCOUNTS, archive, "t10-export.zip",
                null, set.transfer(T10Databases.ACCOUNTS)));
        assertTrue(imported.isEmpty());
    }
}
