package com.projectt48.T10.db;

import com.projectt48.T10.projectfiles.FilePermissions;
import jakarta.annotation.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * The three files the structure screen's « Import » view is given (docs/PLAN-STRUCTURE-BASES.md,
 * decision 33): the accounts' and the configuration's exports, and the vault's locked one with its
 * passphrase — each checked whole when given, the three of one set, kept in a private folder until
 * the move is validated or abandoned. An archive is never one of them.
 */
public final class ImportSet implements AutoCloseable {

    /** One file given, as it read. */
    public record Entry(DbStore store, String fileName, ExportHeader header, int rows) {
    }

    private final Path folder;
    private final Map<DbStore, Entry> entries = new LinkedHashMap<>();
    private char[] vaultPassphrase;

    private ImportSet(Path folder) {
        this.folder = folder;
    }

    /** An empty set, its private folder made. */
    public static ImportSet create() {
        try {
            Path folder = Files.createTempDirectory("t10-import");
            FilePermissions.restrictToOwner(folder);
            return new ImportSet(folder);
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Import folder not created: " + e.getMessage(), e);
        }
    }

    /**
     * Gives the file of {@code store}: copied into the private folder, then read whole — this
     * database's export, of a set, every statement one of its rows; the vault opened with
     * {@code passphrase}. Replaces the file given before for it.
     *
     * @param passphrase the vault's passphrase, null for the two others
     * @throws IllegalStateException with the reason, if it is refused — of another set than the files
     * already given, among others
     */
    public synchronized Entry add(DbStore store, Path uploaded, String fileName, @Nullable char[] passphrase,
                                  DatabaseTransferService transfer) {
        if (!transfer.store().equals(store)) {
            throw new IllegalArgumentException("[T10] The transfer service of database '" + transfer.store().name()
                    + "' for database '" + store.name() + "'.");
        }
        boolean vault = store.equals(T10Databases.VAULT);
        if (vault && (passphrase == null || passphrase.length == 0)) {
            throw new IllegalStateException("[T10] The vault's file is opened with its passphrase.");
        }
        Path file = folder.resolve(T10Archive.fileOf(store));
        // Its extension last: the name fileLock expects of a locked file.
        Path temp = folder.resolve("incoming-" + T10Archive.fileOf(store));
        try {
            long size = Files.size(uploaded);
            long max = TransferLimit.maxBytes();
            if (size > max) {
                throw TransferLimit.tooLarge("Import file", size, max);
            }
            Files.copy(uploaded, temp, StandardCopyOption.REPLACE_EXISTING);
            FilePermissions.restrictToOwner(temp);
            ExportSource source = vault ? LockedExport.unlocking(temp, passphrase) : ExportSource.of(temp);
            DatabaseTransferService.Checked checked = transfer.check(source, null);
            for (Entry other : entries.values()) {
                if (!other.store().equals(store) && !other.header().setId().equals(checked.header().setId())) {
                    throw new IllegalStateException("[T10] File refused: it belongs to set " + checked.header().setId()
                            + ", the files already given to set " + other.header().setId()
                            + ". The three files of an import come from one set.");
                }
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            Entry entry = new Entry(store, fileName, checked.header(), checked.rows());
            entries.put(store, entry);
            if (vault) {
                wipeVaultPassphrase();
                vaultPassphrase = passphrase.clone();
            }
            return entry;
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Import file unreadable: " + e.getMessage(), e);
        } finally {
            deleteQuietly(temp);
        }
    }

    /** Withdraws the file given for {@code store}. */
    public synchronized void remove(DbStore store) {
        entries.remove(store);
        deleteQuietly(folder.resolve(T10Archive.fileOf(store)));
        if (store.equals(T10Databases.VAULT)) {
            wipeVaultPassphrase();
        }
    }

    /** The file given for {@code store}, as it read — empty when none. */
    public synchronized Optional<Entry> entry(DbStore store) {
        return Optional.ofNullable(entries.get(store));
    }

    /** Whether no file is given. */
    public synchronized boolean isEmpty() {
        return entries.isEmpty();
    }

    /** Whether the three are given — an import takes the three, or none. */
    public synchronized boolean complete() {
        return entries.keySet().containsAll(T10Databases.STORES);
    }

    /** The set the files given belong to — null when none is given. */
    public synchronized @Nullable ExportHeader.SetMark mark() {
        return entries.values().stream().findFirst().map(entry -> entry.header().mark()).orElse(null);
    }

    /**
     * Checks that the file of {@code store} suits the engine its target runs on.
     *
     * @throws IllegalStateException if none is given, or it does not suit
     */
    public synchronized void requireEngine(DbStore store, DbEngine engine) {
        Entry entry = entries.get(store);
        if (entry == null) {
            throw new IllegalStateException("[T10] No file given for database '" + store.name() + "'.");
        }
        entry.header().require(store, engine);
    }

    /**
     * Deposits the three for the next start, each read again against the engine its target runs on.
     *
     * @throws IllegalStateException if the three are not given, or one is refused — nothing is left
     * deposited then
     */
    synchronized void deposit(Function<DbStore, DbEngine> engines, Function<DbStore, DatabaseTransferService> transfers) {
        if (!complete()) {
            throw new IllegalStateException("[T10] An import takes the three databases' files: "
                    + (3 - entries.size()) + " missing.");
        }
        try {
            for (DbStore store : PendingRestore.RESTORE_ORDER) {
                Path file = folder.resolve(T10Archive.fileOf(store));
                if (store.equals(T10Databases.VAULT)) {
                    PendingRestore.depositVault(transfers.apply(store), file, vaultPassphrase, engines.apply(store));
                } else {
                    PendingRestore.deposit(transfers.apply(store), ExportSource.of(file), engines.apply(store));
                }
            }
        } catch (RuntimeException e) {
            PendingRestore.cancel();
            throw e;
        }
    }

    /** The files and the passphrase go: the set is abandoned, or deposited. */
    @Override
    public synchronized void close() {
        entries.clear();
        wipeVaultPassphrase();
        if (!Files.exists(folder)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(folder)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException ignored) {
            // A private temporary folder: the system's own cleanup takes it.
        }
    }

    private void wipeVaultPassphrase() {
        if (vaultPassphrase != null) {
            Arrays.fill(vaultPassphrase, '\0');
            vaultPassphrase = null;
        }
    }

    private static void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // In the private folder: deleted with it.
        }
    }
}
