package com.projectt48.T10.db;

import com.projectt48.T10.projectfiles.FilePermissions;
import com.projectt48.T10.functions.T10Version;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;

/**
 * A set of T10's three databases (docs/PLAN-STRUCTURE-BASES.md, decisions 32 and 35): exported at one
 * instant, under one mark — the set exported from the DevCenter, and the backup archive every move
 * downloads first. A manifest, the data exports of the accounts and the configuration, and the
 * vault's locked by a passphrase — the only part encrypted: the vault beside the accounts would open
 * everything. Its three files are what an import takes; the archive itself is never imported.
 */
public final class T10Archive {

    static final String MANIFEST = "manifest.txt";
    static final String ACCOUNTS = "accounts.sql";
    static final String CONFIGURATION = "configuration.sql";
    static final String VAULT = "vault.sql.gevf";
    /** A set exported from the DevCenter. */
    public static final String EXPORT_PREFIX = "t10-export-";
    /** The backup a move downloads before it is validated. */
    public static final String BACKUP_PREFIX = "t10-archive-";

    private static final String HEADER = "T10 archive";
    private static final int FORMAT = 2;
    private static final DateTimeFormatter FILE_DATE = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
            .withZone(ZoneOffset.UTC);

    private T10Archive() {
        // utility class
    }

    /** The name of each database's file in a set. */
    public static String fileOf(DbStore store) {
        if (store.equals(T10Databases.ACCOUNTS)) {
            return ACCOUNTS;
        }
        if (store.equals(T10Databases.CONFIGURATION)) {
            return CONFIGURATION;
        }
        if (store.equals(T10Databases.VAULT)) {
            return VAULT;
        }
        throw new IllegalArgumentException("[T10] Unknown database: " + store.name());
    }

    /**
     * Writes the set of the three open databases into {@code out}, in {@code format}, its vault locked
     * by {@code passphrase}: each export written to a private temporary file, checked against the
     * transfer limit, then streamed — nothing is sent before the three are written.
     *
     * @return the mark the three files carry
     * @throws IllegalStateException if the databases do not carry one installation, an export fails or
     * is larger than the transfer limit — nothing is sent then
     */
    public static ExportHeader.SetMark write(ArchiveFormat format, Function<DbStore, DatabaseTransferService> transfers,
                                             char[] passphrase, OutputStream out) {
        String installation = null;
        for (DbStore store : T10Databases.STORES) {
            String carried = InstallationIdentity.read(transfers.apply(store).dbManager())
                    .map(InstallationIdentity.Row::installationId).orElse(null);
            if (carried == null || (installation != null && !installation.equals(carried))) {
                throw new IllegalStateException("[T10] Nothing exported: the three databases do not carry one "
                        + "installation (database '" + store.name() + "' carries " + carried + ").");
            }
            installation = carried;
        }
        ExportHeader.SetMark mark = new ExportHeader.SetMark(UUID.randomUUID().toString(), installation,
                Instant.now().truncatedTo(ChronoUnit.SECONDS));
        Path folder = null;
        try {
            folder = Files.createTempDirectory("t10-set");
            FilePermissions.restrictToOwner(folder);
            Map<String, Path> entries = new LinkedHashMap<>();
            Path manifest = folder.resolve(MANIFEST);
            Files.writeString(manifest, manifest(mark), StandardCharsets.UTF_8);
            entries.put(MANIFEST, manifest);
            for (DbStore store : T10Databases.STORES) {
                DatabaseTransferService transfer = transfers.apply(store);
                Path file = store.equals(T10Databases.VAULT)
                        ? LockedExport.lock(transfer, mark, passphrase, folder)
                        : export(transfer, mark, folder);
                long size = Files.size(file);
                long max = TransferLimit.maxBytes();
                if (size > max) {
                    throw TransferLimit.tooLarge("Export of database '" + store.name() + "'", size, max);
                }
                entries.put(fileOf(store), file);
            }
            format.write(entries, mark.created(), out);
            return mark;
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Set not written: " + e.getMessage(), e);
        } finally {
            deleteTree(folder);
        }
    }

    /** What the downloaded file is called: its kind ({@link #EXPORT_PREFIX}, {@link #BACKUP_PREFIX}) and its date, in UTC. */
    public static String fileName(String prefix, ArchiveFormat format, Instant created) {
        return Objects.requireNonNull(prefix, "prefix") + FILE_DATE.format(created) + format.extension();
    }

    private static Path export(DatabaseTransferService transfer, ExportHeader.SetMark mark, Path folder) {
        Path file = folder.resolve(fileOf(transfer.store()));
        transfer.exportPostgresData(file, mark);
        return file;
    }

    private static String manifest(ExportHeader.SetMark mark) {
        return HEADER + "\n"
                + "format=" + FORMAT + "\n"
                + "t10=" + T10Version.version() + "\n"
                + "created=" + mark.created() + "\n"
                + "installation=" + mark.installationId() + "\n"
                + "set=" + mark.setId() + "\n"
                + "engines=" + DbEngine.names(EnumSet.allOf(DbEngine.class)) + "\n"
                + "databases=accounts,configuration,vault\n";
    }

    private static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException ignored) {
            // A private temporary folder: the system's own cleanup takes it.
        }
    }
}
