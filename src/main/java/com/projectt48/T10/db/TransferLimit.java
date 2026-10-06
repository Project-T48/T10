package com.projectt48.T10.db;

import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.functions.FilePermissions;
import com.projectt48.logFacility.LogAPI;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import static com.projectt48.T10.functions.I18n.getPath;

/**
 * The largest file a database import or export may be (docs/PLAN-STRUCTURE-BASES.md, decision 40):
 * one bound for all of them — files deposited, sets exported, the backup archive — chosen from the
 * DevCenter. Imports and exports run as streams, so the bound is a choice, not a memory to fit.
 *
 * <p>Kept in T10's data folder, beside the structure: an import replaces the databases, never the
 * bound it was checked against.
 */
public final class TransferLimit {

    /** What T10 allows until the DevCenter says otherwise. */
    public static final long DEFAULT_BYTES = 64L * 1024 * 1024;
    /** The smallest bound the DevCenter may choose: an installation's export never fits in less. */
    public static final long MIN_BYTES = 1024L * 1024;
    /** The largest: beyond it, a database's tools are the way, not a screen. */
    public static final long MAX_BYTES = 16L * 1024 * 1024 * 1024;

    private static final String FILE = "transfer-limit.txt";

    private TransferLimit() {
        // utility class
    }

    private static Path file() {
        return Path.of(getPath(CommonDir.dbConf, null)).resolve(FILE);
    }

    /** The bound in force, in bytes — the default when none was chosen, or the file does not read. */
    public static synchronized long maxBytes() {
        Path file = file();
        if (!Files.isRegularFile(file)) {
            return DEFAULT_BYTES;
        }
        try {
            long bytes = Long.parseLong(Files.readString(file, StandardCharsets.UTF_8).strip());
            if (bytes < MIN_BYTES || bytes > MAX_BYTES) {
                LogAPI.warn("TransferLimit", "[T10] Transfer limit out of range in " + file + " (" + bytes
                        + "): the default applies.");
                return DEFAULT_BYTES;
            }
            return bytes;
        } catch (IOException | NumberFormatException e) {
            LogAPI.warn("TransferLimit", "[T10] Transfer limit unreadable in " + file + " (" + e.getMessage()
                    + "): the default applies.");
            return DEFAULT_BYTES;
        }
    }

    /**
     * Chooses the bound — at once, for every import and export that starts after.
     *
     * @throws IllegalArgumentException if it is outside [{@link #MIN_BYTES}, {@link #MAX_BYTES}]
     * @throws IllegalStateException if it cannot be written
     */
    public static synchronized void set(long bytes) {
        if (bytes < MIN_BYTES || bytes > MAX_BYTES) {
            throw new IllegalArgumentException("[T10] Transfer limit out of range: " + bytes + " bytes, from "
                    + MIN_BYTES + " to " + MAX_BYTES + ".");
        }
        Path file = file();
        try {
            Files.createDirectories(file.getParent());
            Path temp = file.resolveSibling(FILE + ".tmp");
            Files.writeString(temp, Long.toString(bytes), StandardCharsets.UTF_8);
            FilePermissions.restrictToOwner(temp);
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new IllegalStateException("[T10] Transfer limit not saved: " + e.getMessage(), e);
        }
        LogAPI.info("TransferLimit", "[T10] Transfer limit set to " + bytes + " bytes.");
    }

    /** The refusal of a file larger than the bound — what it is, and where the bound is chosen. */
    static IllegalStateException tooLarge(String what, long bytes, long max) {
        return new IllegalStateException("[T10] " + what + " too large: " + bytes + " bytes, at most " + max
                + " — the bound is chosen in the DevCenter's « Current database system » screen.");
    }
}
