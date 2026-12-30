package com.projectt48.T10.db;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.functions.T10Instance;
import com.projectt48.T10.projectfiles.AccessRights;
import com.projectt48.T10.projectfiles.ProjectFiles;
import com.projectt48.T10.projectfiles.ProjectFilesException;
import com.projectt48.T10.projectfiles.StoredFile;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.globalEncryptVector.api.file.fileLock;
import com.projectt48.globalEncryptVector.api.file.fileLockException;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.projectt48.T10.functions.T10Instance.getPath;

/**
 * What a move imports (docs/PLAN-STRUCTURE-BASES.md, decision 33): the three files of one set,
 * deposited when the move is validated and applied at the next start — each database then replaced
 * by its export. The vault's stays locked, by a secret T10 seals: never in clear on the disk.
 */
public final class PendingRestore {

    /** Accounts and configuration name the vault's entries: they go first, the vault last. */
    static final List<DbStore> RESTORE_ORDER = List.of(T10Databases.ACCOUNTS, T10Databases.CONFIGURATION,
            T10Databases.VAULT);

    private static final String VAULT_FILE = T10Databases.VAULT.id() + ".sql" + fileLock.FILE_EXTENSION;
    private static final String VAULT_SECRET = T10Databases.VAULT.id() + ".secret";
    private static final String REFUSED_DIR = "refused";
    private static final String REFUSED_REASON = "raison.txt";
    private static final int SECRET_BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    private PendingRestore() {
        // utility class
    }

    private static Path dir() {
        return Path.of(getPath(CommonDir.dbRestorePending, null));
    }

    /** The deposit's files: what they hold is refused if others than T10's account may reach it. */
    private static ProjectFiles files() {
        return T10Instance.files().secrets();
    }

    private static Path ensureDir() {
        Path dir = files().createFolder(CommonDir.dbRestorePending);
        // A new deposit: the refusal of an older one no longer says anything about it.
        deleteTree(dir.resolve(REFUSED_DIR));
        return dir;
    }

    private static Path fileOf(Path dir, DbStore store) {
        return dir.resolve(store.equals(T10Databases.VAULT) ? VAULT_FILE : store.id() + ".sql");
    }

    /**
     * Deposits the export of the accounts or the configuration, once read whole as that database's,
     * of a set, suiting the engine it will run on.
     *
     * @throws IllegalStateException if it is not a T10 data export of that database, or does not suit
     * {@code engine}
     * @throws IllegalArgumentException for the vault, which arrives locked ({@link #depositVault})
     */
    public static synchronized void deposit(DatabaseTransferService transfer, ExportSource source, DbEngine engine) {
        DbStore store = transfer.store();
        if (store.equals(T10Databases.VAULT)) {
            throw new IllegalArgumentException("[T10] The vault is deposited locked, with its passphrase.");
        }
        transfer.check(source, engine);
        try {
            Path target = fileOf(ensureDir(), store);
            files().file(CommonDir.dbRestorePending, target.getFileName().toString()).write(source::copyTo);
        } catch (ProjectFilesException e) {
            throw new IllegalStateException("[T10] Deposit of database '" + store.id() + "' failed: " + e.getMessage(), e);
        }
        LogAPI.infoFor("T10", "PendingRestore", "[T10] Restore: database '" + store.id() + "' deposited.");
    }

    /**
     * Deposits the vault's export, locked by {@code passphrase}: read whole as the vault's, of a set,
     * suiting {@code engine}, then locked again by a secret T10 seals — the passphrase is not kept.
     *
     * @throws IllegalStateException if the passphrase is wrong, the file altered, or it is not the
     * vault's export
     */
    public static synchronized void depositVault(DatabaseTransferService transfer, Path locked, char[] passphrase,
                                                 DbEngine engine) {
        if (!transfer.store().equals(T10Databases.VAULT)) {
            throw new IllegalArgumentException("[T10] Only the vault is deposited locked.");
        }
        Path work = null;
        char[] secret = null;
        try {
            Path dir = ensureDir();
            // Under the name fileLock expects, beside where it will stay.
            work = dir.resolve("depot-" + VAULT_FILE);
            Files.copy(locked, work, StandardCopyOption.REPLACE_EXISTING);
            transfer.check(LockedExport.unlocking(work, passphrase), engine);

            secret = newSecret();
            fileLock.changePassword(work, passphrase, secret);
            files().file(CommonDir.dbRestorePending, VAULT_SECRET).write(SecretCipher.seal(new String(secret)));
            Files.move(work, dir.resolve(VAULT_FILE), StandardCopyOption.REPLACE_EXISTING);
        } catch (fileLockException e) {
            throw new IllegalStateException("[T10] Wrong passphrase, or vault file tampered with.", e);
        } catch (IOException | ProjectFilesException e) {
            throw new IllegalStateException("[T10] Vault deposit failed: " + e.getMessage(), e);
        } finally {
            if (secret != null) {
                Arrays.fill(secret, '\0');
            }
            deleteQuietly(work);
        }
        LogAPI.infoFor("T10", "PendingRestore", "[T10] Restore: vault deposited.");
    }

    /**
     * Checks, before the structure changes, that the deposit of this database is there, of the set
     * the move was validated with, and says it suits {@code engine} — its header only: every row was
     * read when it was deposited, and is read again before anything is written.
     *
     * @throws IllegalStateException with the reason, if it is missing, of another set, or does not
     * suit {@code engine}
     */
    static synchronized void checkDeposit(DbStore store, DbEngine engine, String setId) {
        if (!deposited().contains(store)) {
            throw new IllegalStateException("[T10] Nothing deposited for database '" + store.id()
                    + "', which the move imports.");
        }
        ExportHeader header = withSource(dir(), store,
                source -> DatabaseTransferService.readHeader(source, "Deposit of database '" + store.id() + "'"));
        header.require(store, engine);
        if (!setId.equals(header.setId())) {
            throw new IllegalStateException("[T10] The deposit of database '" + store.id() + "' belongs to set "
                    + header.setId() + ", the move was validated with set " + setId + ".");
        }
    }

    /** The databases whose export waits for the next start. */
    public static synchronized Set<DbStore> deposited() {
        Path dir = dir();
        Set<DbStore> deposited = new LinkedHashSet<>();
        for (DbStore store : RESTORE_ORDER) {
            boolean there = Files.isRegularFile(fileOf(dir, store))
                    && (!store.equals(T10Databases.VAULT) || Files.isRegularFile(dir.resolve(VAULT_SECRET)));
            if (there) {
                deposited.add(store);
            }
        }
        return deposited;
    }

    /** Why the last restore was refused, at the start that tried it — empty when none was. */
    public static synchronized Optional<String> lastRefusal() {
        Path reason = dir().resolve(REFUSED_DIR).resolve(REFUSED_REASON);
        try {
            return Files.isRegularFile(reason) ? Optional.of(Files.readString(reason, StandardCharsets.UTF_8)) : Optional.empty();
        } catch (IOException e) {
            return Optional.of(e.getMessage());
        }
    }

    /** Forgets the deposit set aside by a refused restore (DbStructureStore#forgetRefusal). */
    static synchronized void forgetRefused() {
        deleteTree(dir().resolve(REFUSED_DIR));
    }

    /** Withdraws what waits, and forgets a refused restore. */
    public static synchronized void cancel() {
        deleteTree(dir());
    }

    /**
     * Replaces {@code stores} by their deposits: all read whole and checked against the engine each
     * runs on, the three of one set, then replaced in {@link #RESTORE_ORDER}. Applied, the deposit is gone.
     *
     * @throws IllegalStateException with the reason, if one is missing or refused — the caller sets
     * the deposit aside with its move
     */
    public static synchronized void apply(Set<DbStore> stores, Function<DbStore, DatabaseTransferService> transfers) {
        Set<DbStore> deposited = deposited();
        Path dir = dir();
        DbStore current = null;
        try {
            // Everything read and checked before the first database is touched.
            String setId = null;
            for (DbStore store : RESTORE_ORDER) {
                if (!stores.contains(store)) {
                    continue;
                }
                current = store;
                if (!deposited.contains(store)) {
                    throw new IllegalStateException("nothing deposited for it.");
                }
                // Against the engine of the database as it opened.
                DatabaseTransferService transfer = transfers.apply(store);
                ExportHeader header = withSource(dir, store, source -> transfer.check(source, transfer.engine()).header());
                if (setId != null && !setId.equals(header.setId())) {
                    throw new IllegalStateException("it belongs to set " + header.setId() + ", the others to set "
                            + setId + ".");
                }
                setId = header.setId();
            }
            for (DbStore store : RESTORE_ORDER) {
                if (!stores.contains(store)) {
                    continue;
                }
                current = store;
                DatabaseTransferService transfer = transfers.apply(store);
                withSource(dir, store, transfer::replaceData);
            }
        } catch (RuntimeException e) {
            throw new IllegalStateException("Restore of database '" + (current == null ? "?" : current.id())
                    + "' refused: " + e.getMessage(), e);
        }
        deleteTree(dir);
        LogAPI.infoFor("T10", "PendingRestore", "[T10] Restore applied: " + stores.stream().map(DbStore::id).toList()
                + " replaced.");
    }

    /** The deposit no longer applies: set aside in {@code refused/}, beside the reason — never retried. */
    public static synchronized void setAside(String reason) {
        Path dir = dir();
        if (!Files.isDirectory(dir)) {
            return;
        }
        Path refused = dir.resolve(REFUSED_DIR);
        try {
            deleteTree(refused);
            AccessRights.createFolder(refused);
            try (Stream<Path> files = Files.list(dir)) {
                for (Path file : files.filter(Files::isRegularFile).toList()) {
                    Files.move(file, refused.resolve(file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                }
            }
            StoredFile.at(refused.resolve(REFUSED_REASON)).write(reason);
        } catch (IOException | ProjectFilesException e) {
            // Not set aside: removed, rather than replayed at every start.
            LogAPI.errorFor("T10", "PendingRestore", "[T10] Refused deposit not set aside, deleted: " + e.getMessage(), e);
            deleteTree(dir);
        }
    }

    /**
     * Runs {@code use} with the deposit of {@code store} as a source — the vault's decrypted as it is
     * read, its secret wiped after.
     */
    private static <T> T withSource(Path dir, DbStore store, Function<ExportSource, T> use) {
        if (!store.equals(T10Databases.VAULT)) {
            return use.apply(ExportSource.of(fileOf(dir, store)));
        }
        char[] secret = null;
        try {
            String sealed = files().file(CommonDir.dbRestorePending, VAULT_SECRET).text();
            if (sealed == null) {
                throw new IllegalStateException("[T10] Deposited vault unreadable: its secret " + VAULT_SECRET + " is gone.");
            }
            secret = SecretCipher.unseal(sealed.strip()).toCharArray();
            return use.apply(LockedExport.unlocking(fileOf(dir, store), secret));
        } catch (ProjectFilesException e) {
            throw new IllegalStateException("[T10] Deposited vault unreadable: " + e.getMessage(), e);
        } finally {
            if (secret != null) {
                Arrays.fill(secret, '\0');
            }
        }
    }

    private static char[] newSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        RANDOM.nextBytes(bytes);
        char[] secret = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).toCharArray();
        Arrays.fill(bytes, (byte) 0);
        return secret;
    }

    private static void deleteTree(Path root) {
        if (!Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted((a, b) -> b.getNameCount() - a.getNameCount()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            LogAPI.warnFor("T10", "PendingRestore", "[T10] Incomplete deletion of " + root + ": " + e.getMessage());
        }
    }

    private static void deleteQuietly(@Nullable Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // A leftover of a failed deposit, still locked: nothing readable is left behind.
        }
    }
}
