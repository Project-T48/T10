package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.TransferLimit;
import com.projectt48.T10.functions.AdminAuditLogger;

// =====================================================================
/**
 * The largest file a realm accepts, chosen on the realm's configuration screen — for every upload
 * of its pages: T10 refuses a larger upload request before it reaches the page, and a page states it
 * to its upload component (Upload#setMaxFileSize(Uploads.maxBytes(realmId))) so the visitor is told
 * before sending. The default realm's bound is also the one of the database imports and exports.
 */
public final class Uploads {

    /** What T10 allows until the realm's screen says otherwise: 64 MiB. */
    public static final long DEFAULT_BYTES = TransferLimit.DEFAULT_BYTES;
    /** The smallest bound a realm may choose: 1 MiB. */
    public static final long MIN_BYTES = TransferLimit.MIN_BYTES;
    /** The largest bound a realm may choose: 16 GiB. */
    public static final long MAX_BYTES = TransferLimit.MAX_BYTES;

    private Uploads() {
    }

    /** The largest file this realm accepts, in bytes — the default realm's for a null realm. */
    public static long maxBytes(String realmId) {
        return TransferLimit.maxBytes(realmId);
    }

    /**
     * The same as an int, for the upload components that take one (Upload#setMaxFileSize):
     * Integer.MAX_VALUE beyond.
     */
    public static int maxBytesAsInt(String realmId) {
        return (int) Math.min(Integer.MAX_VALUE, maxBytes(realmId));
    }

    /**
     * Chooses the largest file this realm accepts — at once. Erased at the next start when the
     * realm is withDeleteOldConfig() (Realms#isResetAtStart).
     *
     * @throws IllegalArgumentException if it is outside [{@link #MIN_BYTES}, {@link #MAX_BYTES}], or
     *         the realm is not registered
     * @throws IllegalStateException if it cannot be written
     */
    public static void setMaxBytes(String realmId, long bytes) {
        if (AppContext.get().findConfig(realmId).isEmpty()) {
            throw new IllegalArgumentException("[T10] Unknown realm [" + realmId + "]: no upload bound to set.");
        }
        TransferLimit.set(realmId, bytes);
        AdminAuditLogger.record(realmId, "realm.uploadMax", "bytes=" + bytes);
    }
}
