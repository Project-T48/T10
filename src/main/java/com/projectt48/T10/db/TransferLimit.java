package com.projectt48.T10.db;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.CommonDir;
import com.projectt48.T10.projectfiles.ProjectFilesException;
import com.projectt48.T10.projectfiles.StoredFile;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.TreeMap;

import static com.projectt48.T10.functions.T10Instance.getPath;

/**
 * The largest file a realm accepts (api.Uploads): every upload a page of the realm receives, and —
 * for the default realm, which owns the databases — every database import or export (files
 * deposited, sets exported, the backup archive; docs/PLAN-STRUCTURE-BASES.md, decision 40). Imports
 * and exports run as streams, so the bound is a choice, not a memory to fit.
 *
 * <p>Kept in T10's data folder, beside the structure, one line per realm: an import replaces the
 * databases, never the bound it was checked against.
 */
public final class TransferLimit {

    /** What T10 allows until the realm's screen says otherwise. */
    public static final long DEFAULT_BYTES = 64L * 1024 * 1024;
    /** The smallest bound a realm may choose: an installation's export never fits in less. */
    public static final long MIN_BYTES = 1024L * 1024;
    /** The largest: beyond it, a database's tools are the way, not a screen. */
    public static final long MAX_BYTES = 16L * 1024 * 1024 * 1024;

    private static final String FILE = "upload-limits.txt";
    /** Before 0.0.161: the one bound of the database transfers, now the default realm's. */
    private static final String LEGACY_FILE = "transfer-limit.txt";

    private TransferLimit() {
        // utility class
    }

    private static Path folder() {
        return Path.of(getPath(CommonDir.dbConf, null));
    }

    /** The bound of the database imports and exports: the default realm's, in bytes. */
    public static long maxBytes() {
        return maxBytes(defaultRealmId());
    }

    /**
     * The bound of this realm, in bytes — the default when none was chosen, or the file does not
     * read.
     */
    public static synchronized long maxBytes(@Nullable String realmId) {
        Long chosen = read().get(key(realmId));
        if (chosen == null && isDefaultRealm(realmId)) {
            chosen = legacy();
        }
        return chosen != null ? chosen : DEFAULT_BYTES;
    }

    /**
     * Chooses this realm's bound — at once, for every upload, import and export that starts after.
     *
     * @throws IllegalArgumentException if it is outside [{@link #MIN_BYTES}, {@link #MAX_BYTES}]
     * @throws IllegalStateException if it cannot be written
     */
    public static synchronized void set(@Nullable String realmId, long bytes) {
        if (bytes < MIN_BYTES || bytes > MAX_BYTES) {
            throw new IllegalArgumentException("[T10] Transfer limit out of range: " + bytes + " bytes, from "
                    + MIN_BYTES + " to " + MAX_BYTES + ".");
        }
        Map<String, Long> limits = read();
        limits.put(key(realmId), bytes);
        write(limits);
        LogAPI.infoFor("T10", "TransferLimit", "[T10] Transfer limit of realm [" + key(realmId) + "] set to " + bytes
                + " bytes.");
    }

    /** Sets the bound of the database imports and exports: the default realm's. */
    public static void set(long bytes) {
        set(defaultRealmId(), bytes);
    }

    /** Forgets this realm's bound (a configId applied, or the realm reset): the default applies again. */
    public static synchronized void forget(@Nullable String realmId) {
        Map<String, Long> limits = read();
        boolean legacy = isDefaultRealm(realmId) && Files.isRegularFile(folder().resolve(LEGACY_FILE));
        if (limits.remove(key(realmId)) == null && !legacy) {
            return;
        }
        write(limits);
        if (legacy) {
            try {
                Files.deleteIfExists(folder().resolve(LEGACY_FILE));
            } catch (IOException e) {
                LogAPI.warnFor("T10", "TransferLimit", "[T10] Former transfer limit not erased: " + e.getMessage());
            }
        }
    }

    /** The refusal of a file larger than the bound — what it is, and where the bound is chosen. */
    static IllegalStateException tooLarge(String what, long bytes, long max) {
        return new IllegalStateException("[T10] " + what + " too large: " + bytes + " bytes, at most " + max
                + " — the bound is chosen on the default realm's configuration screen.");
    }

    /** The realm key: the default realm's when none is given. */
    private static String key(@Nullable String realmId) {
        if (realmId != null && !realmId.isBlank()) {
            return realmId;
        }
        String defaultRealm = defaultRealmId();
        return defaultRealm != null ? defaultRealm : "*";
    }

    private static @Nullable String defaultRealmId() {
        if (!AppContext.isInitialized()) {
            return null;
        }
        try {
            return AppContext.get().getDefaultRealmId();
        } catch (IllegalStateException twoDefaults) {
            return null;
        }
    }

    private static boolean isDefaultRealm(@Nullable String realmId) {
        return key(realmId).equals(key(null));
    }

    private static Map<String, Long> read() {
        Map<String, Long> limits = new TreeMap<>();
        Path file = folder().resolve(FILE);
        if (!Files.isRegularFile(file)) {
            return limits;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                int at = line.lastIndexOf('=');
                if (line.isBlank() || at <= 0) {
                    continue;
                }
                String realmId = line.substring(0, at).strip();
                Long bytes = inRange(line.substring(at + 1).strip(), file);
                if (bytes != null) {
                    limits.put(realmId, bytes);
                }
            }
        } catch (IOException e) {
            LogAPI.warnFor("T10", "TransferLimit", "[T10] Transfer limits unreadable in " + file + " (" + e.getMessage()
                    + "): the default applies.");
        }
        return limits;
    }

    private static @Nullable Long legacy() {
        Path file = folder().resolve(LEGACY_FILE);
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            return inRange(Files.readString(file, StandardCharsets.UTF_8).strip(), file);
        } catch (IOException e) {
            return null;
        }
    }

    private static @Nullable Long inRange(String text, Path file) {
        try {
            long bytes = Long.parseLong(text);
            if (bytes >= MIN_BYTES && bytes <= MAX_BYTES) {
                return bytes;
            }
        } catch (NumberFormatException ignored) {
            // said below
        }
        LogAPI.warnFor("T10", "TransferLimit", "[T10] Transfer limit out of range or unreadable in " + file + " (" + text
                + "): the default applies.");
        return null;
    }

    private static void write(Map<String, Long> limits) {
        StringBuilder text = new StringBuilder();
        limits.forEach((realmId, bytes) -> text.append(realmId).append('=').append(bytes).append('\n'));
        try {
            StoredFile.at(folder().resolve(FILE)).write(text.toString());
        } catch (ProjectFilesException e) {
            throw new IllegalStateException("[T10] Transfer limit not saved: " + e.getMessage(), e);
        }
    }
}
