package com.projectt48.T10.db;

import com.projectt48.globalEncryptVector.api.file.fileLock;
import com.projectt48.globalEncryptVector.api.file.fileLockException;
import com.projectt48.globalEncryptVector.api.file.fileLockOptions;

import java.io.IOException;
import java.nio.file.Path;

/**
 * The data export of a database locked by a passphrase (fileLock) — how the vault leaves T10, in a
 * set or a backup archive: its hashes and keys, beside an export of the accounts, would open everything.
 * File to file: the export in clear exists only an instant, in a private folder of its writer's.
 */
public final class LockedExport {

    /** A locked file that does not open: a wrong passphrase, or a file tampered with. */
    public static final class LockedFileException extends IOException {
        LockedFileException(fileLockException cause) {
            super(cause.getMessage(), cause);
        }
    }

    private LockedExport() {
        // utility class
    }

    /**
     * This database's data export, in the set {@code mark}, locked by {@code passphrase} into
     * {@code folder} — a private folder the caller deletes.
     *
     * @return the locked file
     * @throws IllegalStateException if the export or the lock fails
     */
    static Path lock(DatabaseTransferService transfer, ExportHeader.SetMark mark, char[] passphrase, Path folder) {
        Path export = folder.resolve(transfer.store().name() + ".sql");
        transfer.exportPostgresData(export, mark);
        try {
            // Replaces the clear file by its container, checked before the clear one is deleted.
            return fileLock.lockFile(export, passphrase, fileLockOptions.defaults());
        } catch (IOException | fileLockException e) {
            throw new IllegalStateException("[T10] Locked export of database '" + transfer.store().name()
                    + "' failed: " + e.getMessage(), e);
        }
    }

    /** A locked export, decrypted as it is read — never in clear on the disk. */
    static ExportSource unlocking(Path locked, char[] password) {
        return out -> {
            try {
                fileLock.read(locked, password, out);
            } catch (fileLockException e) {
                throw new LockedFileException(e);
            }
        };
    }
}
