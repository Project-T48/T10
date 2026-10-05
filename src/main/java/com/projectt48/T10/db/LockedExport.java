package com.projectt48.T10.db;

import com.projectt48.T10.functions.FilePermissions;
import com.projectt48.globalEncryptVector.api.file.fileLock;
import com.projectt48.globalEncryptVector.api.file.fileLockException;
import com.projectt48.globalEncryptVector.api.file.fileLockOptions;
import com.projectt48.logFacility.LogAPI;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * The data export of a database locked by a passphrase (fileLock) — how the vault leaves the
 * transfer screen: its hashes and keys, beside an export of the accounts, would open everything.
 */
public final class LockedExport {

    /** What the downloaded file is called: an export, then fileLock's extension. */
    public static String fileName(DbStore store) {
        return "t10-" + store.name() + "-export.sql" + fileLock.FILE_EXTENSION;
    }

    /** The same for the archive of a local H2 file left behind (InternalH2). */
    public static String archiveFileName(DbStore store) {
        return "t10-" + store.name() + "-archive.sql" + fileLock.FILE_EXTENSION;
    }

    private LockedExport() {
        // utility class
    }

    /**
     * This database's data export, locked by {@code passphrase}.
     *
     * @return the locked file's bytes
     */
    public static byte[] of(DatabaseTransferService transfer, char[] passphrase) {
        Path folder = null;
        try {
            folder = Files.createTempDirectory("t10-locked-export");
            FilePermissions.restrictToOwner(folder);
            Path export = folder.resolve("t10-" + transfer.store().name() + "-export.sql");
            transfer.exportPostgresData(export);
            // Replaces the clear file by its container, checked before the clear one is deleted.
            Path locked = fileLock.lockFile(export, passphrase, fileLockOptions.defaults());
            return Files.readAllBytes(locked);
        } catch (IOException | fileLockException e) {
            throw new IllegalStateException("[T10] Locked export of database '" + transfer.store().name()
                    + "' failed: " + e.getMessage(), e);
        } finally {
            deleteTree(folder);
        }
    }

    private static void deleteTree(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            LogAPI.warn("LockedExport", "[T10] Temporary folder not deleted: " + root + " — " + e.getMessage());
        }
    }
}
