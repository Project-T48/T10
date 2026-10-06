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
 * What a move imports from an archive (docs/PLAN-STRUCTURE-BASES.md), deposited when the move is
 * validated and applied at the next start, into the databases the move filled from the archive
 * only: each is then replaced by its export.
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
     * suiting the engine it will run on.
     *
     * @throws IllegalStateException if it is not a T10 data export of that database, or does not suit
     * {@code engine}
     * @throws IllegalArgumentException for the vault, which arrives locked ({@link #depositVault})
     */
    public static synchronized void deposit(DatabaseTransferService transfer, String content, DbEngine engine) {
        DbStore store = transfer.store();
        if (store.equals(T10Databases.VAULT)) {
            throw new IllegalArgumentException("[T10] The vault is deposited locked, with its passphrase.");
        }
        transfer.checkDataExport(content, engine);
        try {
            Path target = fileOf(ensureDir(), store);
            Path temp = target.resolveSibling(target.getFileName() + ".tmp");
            Files.writeString(temp, content, StandardCharsets.UTF_8);
            FilePermissions.restrictToOwner(temp);
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Deposit of database '" + store.name() + "' failed: " + e.getMessage(), e);
        }
        LogAPI.info("PendingRestore", "[T10] Restore: database '" + store.name() + "' deposited.");
    }

    /**
     * Deposits the vault's export, locked by {@code passphrase}: checked as the vault's and as suiting
     * {@code engine}, then locked again by a secret T10 seals — the passphrase is not kept.
     *
     * @throws IllegalStateException if the passphrase is wrong, the file altered, or it is not the
     * vault's export
     */
    public static synchronized void depositVault(DatabaseTransferService transfer, byte[] locked, char[] passphrase,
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
            Files.write(work, locked);
            FilePermissions.restrictToOwner(work);
            transfer.checkDataExport(read(work, passphrase), engine);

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
     * Checks, before the structure changes, that the deposit of this database is there and says it
     * suits {@code engine} — its header only: every row was read when it was deposited, and is read
     * again before anything is written.
     *
     * @throws IllegalStateException with the reason, if it is missing or does not suit {@code engine}
     */
    static synchronized void checkDeposit(DbStore store, DbEngine engine) {
        if (!deposited().contains(store)) {
            throw new IllegalStateException("[T10] Nothing deposited for database '" + store.name()
                    + "', which the move fills from the archive.");
        }
        Path dir = dir();
        String content = store.equals(T10Databases.VAULT)
                ? readVault(dir)
                : DatabaseTransferService.readExport(fileOf(dir, store));
        DatabaseTransferService.checkHeader(content, store, engine);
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
    }

    /**
     * Replaces {@code stores} by their deposits: all read and checked against the engine each runs
     * on, then replaced in {@link #RESTORE_ORDER}. Applied, the deposit is gone.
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
            Map<DbStore, String> contents = new LinkedHashMap<>();
            for (DbStore store : RESTORE_ORDER) {
                if (!stores.contains(store)) {
                    continue;
                }
                current = store;
                if (!deposited.contains(store)) {
                    throw new IllegalStateException("nothing deposited for it.");
                }
                String content = store.equals(T10Databases.VAULT)
                        ? readVault(dir)
                        : DatabaseTransferService.readExport(fileOf(dir, store));
                // Against the engine of the database as it opened.
                DatabaseTransferService transfer = transfers.apply(store);
                transfer.checkDataExport(content, transfer.engine());
                contents.put(store, content);
            }
            for (Map.Entry<DbStore, String> entry : contents.entrySet()) {
                current = entry.getKey();
                transfers.apply(entry.getKey()).replaceData(entry.getValue());
            }
        } catch (RuntimeException e) {
            throw new IllegalStateException("Restore of database '" + (current == null ? "?" : current.name())
                    + "' refused: " + e.getMessage(), e);
        }
        deleteTree(dir);
        LogAPI.info("PendingRestore", "[T10] Restore applied: " + stores.stream().map(DbStore::name).toList()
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
    static String read(Path locked, char[] password) throws IOException, fileLockException {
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
