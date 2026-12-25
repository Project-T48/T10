package com.projectt48.T10.db;

import com.projectt48.T10.testing.T10TestInstance;
import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.T10.records.DbTarget;
import com.projectt48.globalEncryptVector.api.file.fileLock;
import com.projectt48.globalEncryptVector.api.file.fileLockException;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import static com.projectt48.T10.functions.T10Instance.getPath;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What a move imports from a set: deposited when the move is validated, the vault locked by a
 * passphrase T10 does not keep, applied at the next start — the three files of one set,
 * all checked before the first one is written.
 */
@Tag("platform")
class PendingRestoreTest {

    private static final char[] PASSPHRASE = "Phrase-De-Passe-2026!".toCharArray();

    @TempDir
    Path tempDir;

    /** The installation the exports come from. */
    private Map<DbStore, DatabaseTransferService> source;
    /** The installation they restore into — what is there before must be gone after. */
    private Map<DbStore, DatabaseTransferService> target;
    /** The set the source's exports belong to. */
    private ExportHeader.SetMark mark;
    private String sourceUser;
    private String sourceKey;
    private String sourceRealm;
    private String targetUser;
    private String targetKey;

    @BeforeEach
    void twoInstallations() throws SQLException {
        PendingRestore.cancel();
        source = isolatedSet();
        target = isolatedSet();
        sourceUser = "source-" + UUID.randomUUID();
        sourceKey = "key-" + UUID.randomUUID();
        sourceRealm = "realm-" + UUID.randomUUID();
        targetUser = "cible-" + UUID.randomUUID();
        targetKey = "key-" + UUID.randomUUID();
        seed(source, sourceUser, sourceKey, sourceRealm);
        seed(target, targetUser, targetKey, "realm-" + UUID.randomUUID());
        mark = new ExportHeader.SetMark("set-" + UUID.randomUUID(),
                InstallationIdentity.read(manager(source, T10Databases.ACCOUNTS)).orElseThrow().installationId(), Instant.now());
    }

    @AfterEach
    void leaveNothingDeposited() {
        PendingRestore.cancel();
    }

    /** Three databases of their own, each in its own memory H2 — kept apart as in production. */
    private static Map<DbStore, DatabaseTransferService> isolatedSet() {
        T10Databases databases = T10Databases.decidedAtFirstUse(store -> {
            JdbcDataSource dataSource = new JdbcDataSource();
            dataSource.setURL(T10TestInstance.h2MemoryUrl("t10-restore-" + store.name() + "-" + UUID.randomUUID(), store.name()));
            dataSource.setUser("sa_" + store.name());
            return DbTarget.of(dataSource);
        });
        // As a start does: the three carry the instance, which their exports name.
        InstallationIdentity.establish(databases, null, Map.of());
        Map<DbStore, DatabaseTransferService> transfers = new HashMap<>();
        for (DbStore store : T10Databases.STORES) {
            transfers.put(store, new DatabaseTransferService(databases.get(store)));
        }
        return transfers;
    }

    private static void seed(Map<DbStore, DatabaseTransferService> set, String idUser, String idKey, String realmId)
            throws SQLException {
        execute(set, T10Databases.ACCOUNTS, "INSERT INTO confUser (idUser, email) VALUES (?, ?)", idUser, idUser + "@example.com");
        execute(set, T10Databases.VAULT, "INSERT INTO confEncryptKeyVault (idTransaction, keySymmetric, createdAt) VALUES (?, ?, 1)",
                idKey, "cle");
        execute(set, T10Databases.CONFIGURATION, "INSERT INTO confRealmSetting (realmId, settingName, settingJson) VALUES (?, ?, ?)",
                realmId, "realmConfig", "{}");
    }

    private static void execute(Map<DbStore, DatabaseTransferService> set, DbStore store, String sql, String... values)
            throws SQLException {
        try (Connection connection = manager(set, store).getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            for (int i = 0; i < values.length; i++) {
                statement.setString(i + 1, values[i]);
            }
            statement.executeUpdate();
        }
    }

    private static boolean has(Map<DbStore, DatabaseTransferService> set, DbStore store, String sql, String value)
            throws SQLException {
        try (Connection connection = manager(set, store).getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, value);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static DbManager manager(Map<DbStore, DatabaseTransferService> set, DbStore store) {
        return set.get(store).dbManager();
    }

    private boolean hasUser(Map<DbStore, DatabaseTransferService> set, String idUser) throws SQLException {
        return has(set, T10Databases.ACCOUNTS, "SELECT 1 FROM confUser WHERE idUser = ?", idUser);
    }

    private boolean hasKey(Map<DbStore, DatabaseTransferService> set, String idKey) throws SQLException {
        return has(set, T10Databases.VAULT, "SELECT 1 FROM confEncryptKeyVault WHERE idTransaction = ?", idKey);
    }

    /** The export of {@code store} in the source's set — a file, as the Import view receives it. */
    private Path export(DbStore store) {
        Path file = tempDir.resolve(store.name() + "-" + UUID.randomUUID() + ".sql");
        source.get(store).exportPostgresData(file, mark);
        return file;
    }

    private String exportText(DbStore store) throws IOException {
        return Files.readString(export(store), StandardCharsets.UTF_8);
    }

    /** The vault's export of the set, locked by the passphrase. */
    private Path lockedVault() throws IOException {
        Path folder = Files.createTempDirectory(tempDir, "locked");
        return LockedExport.lock(source.get(T10Databases.VAULT), mark, PASSPHRASE.clone(), folder);
    }

    private void depositAll() throws IOException {
        PendingRestore.deposit(target.get(T10Databases.ACCOUNTS), ExportSource.of(export(T10Databases.ACCOUNTS)), DbEngine.H2);
        PendingRestore.deposit(target.get(T10Databases.CONFIGURATION), ExportSource.of(export(T10Databases.CONFIGURATION)),
                DbEngine.H2);
        PendingRestore.depositVault(target.get(T10Databases.VAULT), lockedVault(), PASSPHRASE.clone(), DbEngine.H2);
    }

    private static Path depositDir() {
        return Path.of(getPath(CommonDir.dbRestorePending, null));
    }

    private static Function<DbStore, DatabaseTransferService> of(Map<DbStore, DatabaseTransferService> set) {
        return set::get;
    }

    @Test
    @DisplayName("The three deposited exports replace the three databases at the next start")
    void threeDepositsAreApplied() throws IOException, SQLException {
        depositAll();
        assertEquals(Set.copyOf(T10Databases.STORES), PendingRestore.deposited());

        PendingRestore.apply(Set.copyOf(T10Databases.STORES), of(target));

        assertTrue(hasUser(target, sourceUser));
        assertFalse(hasUser(target, targetUser), "Each database is replaced, not completed");
        assertTrue(hasKey(target, sourceKey));
        assertTrue(has(target, T10Databases.CONFIGURATION, "SELECT 1 FROM confRealmSetting WHERE realmId = ?", sourceRealm));
        assertTrue(PendingRestore.deposited().isEmpty(), "An applied restore is applied only once");
    }

    @Test
    @DisplayName("Deposits of two sets are refused at the start, before anything is written")
    void depositsOfTwoSetsAreRefused() throws IOException, SQLException {
        depositAll();
        mark = new ExportHeader.SetMark("set-" + UUID.randomUUID(), mark.installationId(), Instant.now());
        PendingRestore.deposit(target.get(T10Databases.CONFIGURATION), ExportSource.of(export(T10Databases.CONFIGURATION)),
                DbEngine.H2);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> PendingRestore.apply(Set.copyOf(T10Databases.STORES), of(target)));

        assertTrue(refused.getMessage().contains(mark.setId()), refused.getMessage());
        assertTrue(hasUser(target, targetUser), "Everything is checked before the first write");
    }

    @Test
    @DisplayName("A database the move fills without a deposit refuses the restore before anything is written")
    void missingDepositRefusesEverything() throws SQLException {
        PendingRestore.deposit(target.get(T10Databases.ACCOUNTS), ExportSource.of(export(T10Databases.ACCOUNTS)), DbEngine.H2);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> PendingRestore.apply(Set.of(T10Databases.ACCOUNTS, T10Databases.VAULT), of(target)));

        assertTrue(refused.getMessage().contains("vault"), refused.getMessage());
        assertTrue(hasUser(target, targetUser), "Everything is checked before the first write");
    }

    @Test
    @DisplayName("An export deposited in another database's place is refused")
    void wrongDatabaseIsRefused() {
        Path configuration = export(T10Databases.CONFIGURATION);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> PendingRestore.deposit(target.get(T10Databases.ACCOUNTS), ExportSource.of(configuration), DbEngine.H2));

        assertTrue(refused.getMessage().contains("configuration"), refused.getMessage());
        assertTrue(PendingRestore.deposited().isEmpty());
    }

    @Test
    @DisplayName("A wrong passphrase deposits nothing")
    void wrongPassphraseIsRefused() throws IOException {
        Path locked = lockedVault();

        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> PendingRestore.depositVault(
                target.get(T10Databases.VAULT), locked, "Mauvaise-Phrase-2026!".toCharArray(), DbEngine.H2));

        assertTrue(refused.getMessage().contains("passphrase"), refused.getMessage());
        assertTrue(PendingRestore.deposited().isEmpty());
    }

    @Test
    @DisplayName("The deposited vault is locked by T10's own secret: the passphrase no longer opens it, and it is never in clear")
    void passphraseIsNotKept() throws IOException {
        PendingRestore.depositVault(target.get(T10Databases.VAULT), lockedVault(), PASSPHRASE.clone(), DbEngine.H2);
        Path deposited = depositDir().resolve(T10Databases.VAULT.name() + ".sql" + fileLock.FILE_EXTENSION);

        assertThrows(fileLockException.class, () -> fileLock.read(deposited, PASSPHRASE.clone(), OutputStream.nullOutputStream()));
        try (var files = Files.list(depositDir())) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String content = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
                assertFalse(content.contains("INSERT INTO") || content.contains(sourceKey), "In clear on disk: " + file);
            }
        }
    }

    @Test
    @DisplayName("A restore refused at startup writes nothing, and once set aside it keeps its reason and is not retried")
    void refusedRestoreIsSetAside() throws IOException, SQLException {
        depositAll();
        // The vault no longer opens: the master key changed, or the secret was tampered with.
        Files.writeString(depositDir().resolve(T10Databases.VAULT.name() + ".secret"), SecretCipher.seal("faux"),
                StandardCharsets.UTF_8);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> PendingRestore.apply(Set.copyOf(T10Databases.STORES), of(target)));
        PendingRestore.setAside(refused.getMessage());

        assertTrue(hasUser(target, targetUser), "Everything is checked before the first write");
        assertTrue(PendingRestore.lastRefusal().orElseThrow().contains("vault"));
        assertTrue(PendingRestore.deposited().isEmpty(), "Set aside, never replayed at every startup");
    }

    // ===== Engines =====

    /** Makes a deposited export say it suits {@code engines} — what an export made for them carries. */
    private static void declareEngines(DbStore store, String engines) throws IOException {
        Path deposited = depositDir().resolve(store.name() + ".sql");
        Files.writeString(deposited, Files.readString(deposited, StandardCharsets.UTF_8)
                .replace("-- T10 moteurs : h2-postgres", "-- T10 moteurs : " + engines), StandardCharsets.UTF_8);
    }

    @Test
    @DisplayName("A deposit that does not suit the engine the database opened on refuses the restore, and nothing is replaced")
    void depositForAnotherEngineIsRefusedAtStart() throws IOException, SQLException {
        depositAll();
        declareEngines(T10Databases.ACCOUNTS, "postgres");

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> PendingRestore.apply(Set.copyOf(T10Databases.STORES), of(target)));

        assertTrue(refused.getMessage().contains("suits postgres only"), refused.getMessage());
        assertTrue(hasUser(target, targetUser), "Everything is checked before the first write");
        assertFalse(hasUser(target, sourceUser));
    }

    @Test
    @DisplayName("Before the structure changes, each deposit is checked: there, of the move's set, suiting its engine")
    void depositIsCheckedAgainstTheMove() throws IOException {
        depositAll();

        for (DbStore store : T10Databases.STORES) {
            assertDoesNotThrow(() -> PendingRestore.checkDeposit(store, DbEngine.H2, mark.setId()), store.name());
            assertDoesNotThrow(() -> PendingRestore.checkDeposit(store, DbEngine.POSTGRES, mark.setId()), store.name());
        }
        IllegalStateException otherSet = assertThrows(IllegalStateException.class,
                () -> PendingRestore.checkDeposit(T10Databases.ACCOUNTS, DbEngine.H2, "set-other"));
        assertTrue(otherSet.getMessage().contains("set-other"), otherSet.getMessage());
        declareEngines(T10Databases.ACCOUNTS, "h2");
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> PendingRestore.checkDeposit(T10Databases.ACCOUNTS, DbEngine.POSTGRES, mark.setId()));
        assertTrue(refused.getMessage().contains("suits h2 only"), refused.getMessage());
    }

    @Test
    @DisplayName("A database the move fills, with nothing deposited for it, fails the check")
    void checkWithoutDepositFails() {
        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> PendingRestore.checkDeposit(T10Databases.ACCOUNTS, DbEngine.H2, mark.setId()));

        assertTrue(refused.getMessage().contains("Nothing deposited"), refused.getMessage());
    }

    @Test
    @DisplayName("A deposit is held to the engine of the database it will be restored into")
    void depositIsHeldToItsTargetEngine() throws IOException {
        String h2Only = exportText(T10Databases.ACCOUNTS).replace("-- T10 moteurs : h2-postgres", "-- T10 moteurs : h2");
        DatabaseTransferService accounts = target.get(T10Databases.ACCOUNTS);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> PendingRestore.deposit(accounts, ExportSource.of(h2Only), DbEngine.POSTGRES));
        assertTrue(refused.getMessage().contains("suits h2 only"), refused.getMessage());
        assertTrue(PendingRestore.deposited().isEmpty());

        PendingRestore.deposit(accounts, ExportSource.of(h2Only), DbEngine.H2);
        assertEquals(Set.of(T10Databases.ACCOUNTS), PendingRestore.deposited());
        PendingRestore.deposit(accounts, ExportSource.of(export(T10Databases.ACCOUNTS)), DbEngine.POSTGRES);
        assertEquals(Set.of(T10Databases.ACCOUNTS), PendingRestore.deposited(), "The data export suits PostgreSQL too");
    }

    @Test
    @DisplayName("An export made before the header existed is refused at the deposit, with the reason")
    void exportWithoutEngineIsNotDeposited() {
        String old = "-- T10 base : accounts\nBEGIN;\nCOMMIT;\n";

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> PendingRestore.deposit(target.get(T10Databases.ACCOUNTS), ExportSource.of(old), DbEngine.H2));

        assertTrue(refused.getMessage().contains("does not say which engines it suits"), refused.getMessage());
        assertTrue(PendingRestore.deposited().isEmpty());
    }
}
