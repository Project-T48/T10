package com.projectt48.T10.db;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.records.DbConfig;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static com.projectt48.T10.functions.I18n.getPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * T10's own H2 file of a database that runs elsewhere: found, read for an archive, then deleted.
 * It works on a database of its own — the three real ones are open in this JVM for the other tests.
 */
@Tag("platform")
class InternalH2Test {

    private static final DbStore SCRATCH = new DbStore("internalh2test", "classpath:db/migration/T10/vault",
            T10Databases.VAULT.tables());

    @TempDir
    Path tempDir;

    private String key;

    @BeforeEach
    void startFromNothing() {
        InternalH2.remove(SCRATCH);
        key = "key-" + UUID.randomUUID();
    }

    @AfterEach
    void leaveNothingOnDisk() {
        InternalH2.remove(SCRATCH);
    }

    /** What an installation leaves behind: a local file with a row in it, closed. */
    private void leaveALocalFile() throws SQLException {
        DbManager local = new DbManager(SCRATCH, DbConfig.h2Local());
        try (Connection connection = local.getConnection();
             PreparedStatement insert = connection.prepareStatement(
                     "INSERT INTO confEncryptKeyVault (idTransaction, keySymmetric, createdAt) VALUES (?, 'cle', 1)")) {
            insert.setString(1, key);
            insert.executeUpdate();
            assertFalse(InternalH2.isLeftOver(local), "A database that runs on the file has nothing left over");
        }
        InternalH2.release(local);
    }

    private static DbManager elsewhere() {
        JdbcDataSource dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:t10-elsewhere-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
        dataSource.setUser("sa");
        return new DbManager(SCRATCH, dataSource);
    }

    @Test
    @DisplayName("A file nobody opened is not there, and has no size")
    void nothingOnDisk() {
        assertFalse(InternalH2.exists(SCRATCH));
        assertEquals(0, InternalH2.size(SCRATCH));
        assertFalse(InternalH2.isLeftOver(elsewhere()));
    }

    @Test
    @DisplayName("A database that runs elsewhere while its local file is on disk has a file left over")
    void leftOver() throws SQLException {
        leaveALocalFile();

        assertTrue(InternalH2.exists(SCRATCH));
        assertTrue(InternalH2.size(SCRATCH) > 0);
        assertTrue(InternalH2.isLeftOver(elsewhere()));
    }

    @Test
    @DisplayName("The archive is the file's data export, and reading it leaves the file free to delete")
    void archiveThenRemove() throws SQLException, IOException {
        leaveALocalFile();
        Path export = tempDir.resolve("archive.sql");

        InternalH2.read(SCRATCH, transfer -> {
            transfer.exportPostgresData(export);
            return null;
        });
        String content = Files.readString(export, StandardCharsets.UTF_8);

        assertTrue(content.contains(key), "What the file held is in the archive");
        assertEquals(Optional.of(EnumSet.allOf(DbEngine.class)), DbEngine.declaredBy(content));
        // A file H2 still holds cannot be deleted on Windows: reading must have let go of it.
        InternalH2.remove(SCRATCH);
        assertFalse(InternalH2.exists(SCRATCH));
        assertEquals(List.of(), whatIsLeft());
    }

    @Test
    @DisplayName("Reading a file that is not there is refused, not created")
    void readingNothingIsRefused() {
        assertThrows(IllegalStateException.class, () -> InternalH2.read(SCRATCH, transfer -> null));

        assertFalse(InternalH2.exists(SCRATCH), "Looking must not make the file");
    }

    @Test
    @DisplayName("Removing what is not there is not an error")
    void removingNothing() {
        InternalH2.remove(SCRATCH);
        InternalH2.remove(SCRATCH);
    }

    private static List<String> whatIsLeft() throws IOException {
        try (var files = Files.list(Path.of(getPath(CommonDir.dbConf, null)))) {
            return files.map(file -> file.getFileName().toString())
                    .filter(name -> name.startsWith(SCRATCH.name() + "."))
                    .toList();
        }
    }
}
