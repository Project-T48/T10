package com.projectt48.T10.db;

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
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import static com.projectt48.T10.functions.I18n.getPath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A restore deposited for the next start: the three databases together, the coffre locked by a
 * passphrase T10 does not keep, each replaced at startup — or nothing, and the reason kept.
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
    private String sourceUser;
    private String sourceKey;
    private String sourceRealm;
    private String targetUser;

    @BeforeEach
    void twoInstallations() throws SQLException {
        PendingRestore.cancel();
        source = isolatedSet();
        target = isolatedSet();
        sourceUser = "source-" + UUID.randomUUID();
        sourceKey = "cle-" + UUID.randomUUID();
        sourceRealm = "realm-" + UUID.randomUUID();
        targetUser = "cible-" + UUID.randomUUID();
        seed(source, sourceUser, sourceKey, sourceRealm);
        seed(target, targetUser, "cle-" + UUID.randomUUID(), "realm-" + UUID.randomUUID());
    }

    @AfterEach
    void leaveNothingDeposited() {
        PendingRestore.cancel();
    }

    /** Three databases of their own, each in its own memory H2 — kept apart as in production. */
    private static Map<DbStore, DatabaseTransferService> isolatedSet() {
        T10Databases databases = T10Databases.decidedAtFirstUse(store -> {
            JdbcDataSource dataSource = new JdbcDataSource();
            dataSource.setURL("jdbc:h2:mem:t10-restore-" + store.name() + "-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
            dataSource.setUser("sa_" + store.name());
            return DbTarget.of(dataSource);
        });
        Map<DbStore, DatabaseTransferService> transfers = new HashMap<>();
        for (DbStore store : T10Databases.STORES) {
            transfers.put(store, new DatabaseTransferService(databases.get(store)));
        }
        return transfers;
    }

    private static void seed(Map<DbStore, DatabaseTransferService> set, String idUser, String idKey, String realmId)
            throws SQLException {
        execute(set, T10Databases.COMPTES, "INSERT INTO confUser (idUser, email) VALUES (?, ?)", idUser, idUser + "@example.com");
        execute(set, T10Databases.COFFRE, "INSERT INTO confEncryptKeyVault (idTransaction, keySymmetric, createdAt) VALUES (?, ?, 1)",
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
        return has(set, T10Databases.COMPTES, "SELECT 1 FROM confUser WHERE idUser = ?", idUser);
    }

    private Path export(DbStore store) {
        Path file = tempDir.resolve(store.name() + "-" + UUID.randomUUID() + ".sql");
        source.get(store).exportPostgresData(file);
        return file;
    }

    private Path lockedVault() throws IOException {
        Path file = tempDir.resolve(UUID.randomUUID() + ".gevf");
        Files.write(file, LockedExport.of(source.get(T10Databases.COFFRE), PASSPHRASE));
        return file;
    }

    private void depositAll() throws IOException {
        PendingRestore.deposit(target.get(T10Databases.COMPTES), export(T10Databases.COMPTES));
        PendingRestore.deposit(target.get(T10Databases.CONFIGURATION), export(T10Databases.CONFIGURATION));
        PendingRestore.depositVault(target.get(T10Databases.COFFRE), lockedVault(), PASSPHRASE.clone());
    }

    private static Path depositDir() {
        return Path.of(getPath(CommonDir.dbRestorePending, null));
    }

    private static Function<DbStore, DatabaseTransferService> of(Map<DbStore, DatabaseTransferService> set) {
        return set::get;
    }

    @Test
    @DisplayName("The three deposited exports replace the three databases at the next start")
    void completeDepositIsApplied() throws IOException, SQLException {
        depositAll();
        assertEquals(Set.copyOf(T10Databases.STORES), PendingRestore.deposited());

        assertTrue(PendingRestore.applyIfComplete(of(target)));

        assertTrue(hasUser(target, sourceUser));
        assertFalse(hasUser(target, targetUser), "Chaque base est remplacée, pas complétée");
        assertTrue(has(target, T10Databases.COFFRE, "SELECT 1 FROM confEncryptKeyVault WHERE idTransaction = ?", sourceKey));
        assertTrue(has(target, T10Databases.CONFIGURATION, "SELECT 1 FROM confRealmSetting WHERE realmId = ?", sourceRealm));
        assertTrue(PendingRestore.deposited().isEmpty(), "Une restauration appliquée ne l'est qu'une fois");
    }

    @Test
    @DisplayName("An incomplete deposit is not applied, and waits for the rest")
    void incompleteDepositWaits() throws SQLException {
        PendingRestore.deposit(target.get(T10Databases.COMPTES), export(T10Databases.COMPTES));

        assertFalse(PendingRestore.applyIfComplete(of(target)));

        assertTrue(hasUser(target, targetUser), "Les comptes sans leur coffre perdraient leurs mots de passe");
        assertEquals(Set.of(T10Databases.COMPTES), PendingRestore.deposited());
    }

    @Test
    @DisplayName("An export deposited in another database's place is refused")
    void wrongDatabaseIsRefused() {
        Path configuration = export(T10Databases.CONFIGURATION);

        IllegalStateException refused = assertThrows(IllegalStateException.class,
                () -> PendingRestore.deposit(target.get(T10Databases.COMPTES), configuration));

        assertTrue(refused.getMessage().contains("configuration"), refused.getMessage());
        assertTrue(PendingRestore.deposited().isEmpty());
    }

    @Test
    @DisplayName("A wrong passphrase deposits nothing")
    void wrongPassphraseIsRefused() throws IOException {
        Path locked = lockedVault();

        assertThrows(IllegalStateException.class, () -> PendingRestore.depositVault(target.get(T10Databases.COFFRE),
                locked, "Mauvaise-Phrase-2026!".toCharArray()));

        assertTrue(PendingRestore.deposited().isEmpty());
    }

    @Test
    @DisplayName("The deposited coffre is locked by T10's own secret: the passphrase no longer opens it, and it is never in clear")
    void passphraseIsNotKept() throws IOException {
        PendingRestore.depositVault(target.get(T10Databases.COFFRE), lockedVault(), PASSPHRASE.clone());
        Path deposited = depositDir().resolve(T10Databases.COFFRE.name() + ".sql" + fileLock.FILE_EXTENSION);

        assertThrows(fileLockException.class, () -> fileLock.read(deposited, PASSPHRASE.clone(), OutputStream.nullOutputStream()));
        try (var files = Files.list(depositDir())) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String content = new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1);
                assertFalse(content.contains("INSERT INTO") || content.contains(sourceKey), "En clair sur le disque : " + file);
            }
        }
    }

    @Test
    @DisplayName("A restore refused at startup changes nothing, is set aside with its reason, and is not retried")
    void refusedRestoreIsSetAside() throws IOException, SQLException {
        depositAll();
        // The coffre no longer opens: the master key changed, or the secret was tampered with.
        Files.writeString(depositDir().resolve(T10Databases.COFFRE.name() + ".secret"), SecretCipher.seal("faux"),
                StandardCharsets.UTF_8);

        assertFalse(PendingRestore.applyIfComplete(of(target)));

        assertTrue(hasUser(target, targetUser), "Tout est vérifié avant la première écriture");
        assertTrue(PendingRestore.lastRefusal().orElseThrow().contains("coffre"));
        assertTrue(PendingRestore.deposited().isEmpty(), "Mis de côté, jamais rejoué à chaque démarrage");
        assertFalse(PendingRestore.applyIfComplete(of(target)));
    }
}
