package com.projectt48.T10.db;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.functions.FilePermissions;
import com.projectt48.T10.policy.SecretCipher;
import com.projectt48.globalEncryptVector.api.file.fileLock;
import com.projectt48.globalEncryptVector.api.file.fileLockException;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

import static com.projectt48.T10.functions.I18n.getPath;

/**
 * A restore of T10's three databases, deposited from the transfer screen and applied at the next
 * start (docs/PLAN-TROIS-BASES.md, step 6): each database is then replaced by its export.
 */
public final class PendingRestore {

    /** Accounts and configuration name the vault's entries: they go first, the vault last. */
    static final List<DbStore> RESTORE_ORDER = List.of(T10Databases.ACCOUNTS, T10Databases.CONFIGURATION,
            T10Databases.VAULT);

    private static final String VAULT_FILE = T10Databases.VAULT.name() + ".sql" + fileLock.FILE_EXTENSION;
    private static final String VAULT_SECRET = T10Databases.VAULT.name() + ".secret";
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

    private static Path ensureDir() throws IOException {
        Path dir = dir();
        Files.createDirectories(dir);
        FilePermissions.restrictToOwner(dir);
        // A new deposit: the refusal of an older one no longer says anything about it.
        deleteTree(dir.resolve(REFUSED_DIR));
        return dir;
    }

    private static Path fileOf(Path dir, DbStore store) {
        return dir.resolve(store.equals(T10Databases.VAULT) ? VAULT_FILE : store.name() + ".sql");
    }

    /**
     * Deposits the export of the accounts or the configuration, once checked as that database's and as
     * suiting the engine it will run on (DatabaseTransferService#expectedEngine).
     *
     * @throws IllegalStateException if it is not a T10 data export of that database
     * @throws IllegalArgumentException for the vault, which arrives locked ({@link #depositVault})
     */
    public static synchronized void deposit(DatabaseTransferService transfer, Path file) {
        DbStore store = transfer.store();
        if (store.equals(T10Databases.VAULT)) {
            throw new IllegalArgumentException("[T10] The vault is deposited locked, with its passphrase.");
        }
        transfer.checkDataExport(DatabaseTransferService.readExport(file));
        try {
            Path target = fileOf(ensureDir(), store);
            Path temp = target.resolveSibling(target.getFileName() + ".tmp");
            Files.copy(file, temp, StandardCopyOption.REPLACE_EXISTING);
            FilePermissions.restrictToOwner(temp);
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Deposit of database '" + store.name() + "' failed: " + e.getMessage(), e);
        }
        LogAPI.info("PendingRestore", "[T10] Restore: database '" + store.name() + "' deposited.");
    }

    /**
     * Deposits the vault's export, locked by {@code passphrase}: checked as the vault's, then
     * locked again by a secret T10 seals — the passphrase is not kept.
     *
     * @throws IllegalStateException if the passphrase is wrong, the file altered, or it is not the
     * vault's export
     */
    public static synchronized void depositVault(DatabaseTransferService transfer, Path locked, char[] passphrase) {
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
            FilePermissions.restrictToOwner(work);
            transfer.checkDataExport(read(work, passphrase));

            secret = newSecret();
            fileLock.changePassword(work, passphrase, secret);
            Path secretTemp = dir.resolve(VAULT_SECRET + ".tmp");
            Files.writeString(secretTemp, SecretCipher.seal(new String(secret)), StandardCharsets.UTF_8);
            FilePermissions.restrictToOwner(secretTemp);
            Files.move(secretTemp, dir.resolve(VAULT_SECRET), StandardCopyOption.REPLACE_EXISTING);
            Files.move(work, dir.resolve(VAULT_FILE), StandardCopyOption.REPLACE_EXISTING);
        } catch (fileLockException e) {
            throw new IllegalStateException("[T10] Wrong passphrase, or vault file tampered with.", e);
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Vault deposit failed: " + e.getMessage(), e);
        } finally {
            if (secret != null) {
                Arrays.fill(secret, '\0');
            }
            deleteQuietly(work);
        }
        LogAPI.info("PendingRestore", "[T10] Restore: vault deposited.");
    }

    /**
     * Checks that what is deposited for this database suits {@code engine} — nothing is read when
     * nothing waits for it. What a new target is saved against: a restore that the new engine could
     * not apply must not be left waiting for the restart that would set it aside.
     *
     * @throws IllegalStateException with the reason, if the deposit does not suit {@code engine}
     */
    public static synchronized void requireDepositSuits(DatabaseTransferService transfer, DbEngine engine) {
        DbStore store = transfer.store();
        if (!deposited().contains(store)) {
            return;
        }
        Path dir = dir();
        String content = store.equals(T10Databases.VAULT)
                ? readVault(dir)
                : DatabaseTransferService.readExport(fileOf(dir, store));
        transfer.checkDataExport(content, engine);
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

    /** Withdraws what waits, and forgets a refused restore. */
    public static synchronized void cancel() {
        deleteTree(dir());
        LogAPI.info("PendingRestore", "[T10] Pending restore cancelled.");
    }

    /**
     * Applies a complete deposit: all three checked, then replaced in {@link #RESTORE_ORDER}.
     *
     * @return whether a restore was applied
     */
    public static synchronized boolean applyIfComplete(Function<DbStore, DatabaseTransferService> transfers) {
        Set<DbStore> deposited = deposited();
        if (deposited.isEmpty()) {
            return false;
        }
        if (deposited.size() < RESTORE_ORDER.size()) {
            List<DbStore> missing = RESTORE_ORDER.stream().filter(store -> !deposited.contains(store)).toList();
            LogAPI.warn("PendingRestore", "[T10] Incomplete restore, not applied: missing "
                    + missing.stream().map(DbStore::name).toList() + ". It waits for all three databases.");
            return false;
        }
        Path dir = dir();
        DbStore current = null;
        try {
            // Everything read and checked before the first database is touched.
            Map<DbStore, String> contents = new LinkedHashMap<>();
            for (DbStore store : RESTORE_ORDER) {
                current = store;
                String content = store.equals(T10Databases.VAULT)
                        ? readVault(dir)
                        : DatabaseTransferService.readExport(fileOf(dir, store));
                // Against the engine of the database as it opened, not the one it was expected to
                // have when the file was deposited: the set-up of the database comes first, and a
                // deposit that no longer suits it is set aside and the database starts as it is — empty
                // when it is new: better an empty database than a table that does not fit.
                DatabaseTransferService transfer = transfers.apply(store);
                transfer.checkDataExport(content, transfer.engine());
                contents.put(store, content);
            }
            for (DbStore store : RESTORE_ORDER) {
                current = store;
                transfers.apply(store).replaceData(contents.get(store));
            }
        } catch (RuntimeException e) {
            String reason = "Database '" + current.name() + "': " + e.getMessage();
            LogAPI.error("PendingRestore", "[T10] Restore refused — " + reason
                    + " The deposit is set aside, it will not be retried.", e);
            setAside(dir, reason);
            return false;
        }
        deleteTree(dir);
        LogAPI.info("PendingRestore", "[T10] Restore applied: accounts, configuration and vault replaced.");
        return true;
    }

    private static String readVault(Path dir) {
        char[] secret = null;
        try {
            secret = SecretCipher.unseal(Files.readString(dir.resolve(VAULT_SECRET), StandardCharsets.UTF_8).strip())
                    .toCharArray();
            return read(dir.resolve(VAULT_FILE), secret);
        } catch (fileLockException e) {
            throw new IllegalStateException("[T10] Deposited vault unreadable: file tampered with, or master key changed.", e);
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Deposited vault unreadable: " + e.getMessage(), e);
        } finally {
            if (secret != null) {
                Arrays.fill(secret, '\0');
            }
        }
    }

    /** A locked export's content, in memory only — bounded like any import. */
    private static String read(Path locked, char[] password) throws IOException, fileLockException {
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        fileLock.read(locked, password, new OutputStream() {
            private long written;

            @Override
            public void write(int b) throws IOException {
                write(new byte[]{(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                written += length;
                if (written > DatabaseTransferService.MAX_IMPORT_BYTES) {
                    throw new IOException("file too large, at most " + DatabaseTransferService.MAX_IMPORT_BYTES
                            + " bytes");
                }
                content.write(bytes, offset, length);
            }
        });
        return content.toString(StandardCharsets.UTF_8);
    }

    private static char[] newSecret() {
        byte[] bytes = new byte[SECRET_BYTES];
        RANDOM.nextBytes(bytes);
        char[] secret = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes).toCharArray();
        Arrays.fill(bytes, (byte) 0);
        return secret;
    }

    /** The deposit moved to {@code refused/}, beside the reason — replacing an older one. */
    private static void setAside(Path dir, String reason) {
        Path refused = dir.resolve(REFUSED_DIR);
        try {
            deleteTree(refused);
            Files.createDirectories(refused);
            FilePermissions.restrictToOwner(refused);
            try (Stream<Path> files = Files.list(dir)) {
                for (Path file : files.filter(Files::isRegularFile).toList()) {
                    Files.move(file, refused.resolve(file.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                }
            }
            Files.writeString(refused.resolve(REFUSED_REASON), reason, StandardCharsets.UTF_8);
        } catch (IOException e) {
            // Not set aside: removed, rather than replayed at every start.
            LogAPI.error("PendingRestore", "[T10] Refused deposit not set aside, deleted: " + e.getMessage(), e);
            deleteTree(dir);
        }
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
            LogAPI.warn("PendingRestore", "[T10] Incomplete deletion of " + root + ": " + e.getMessage());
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
