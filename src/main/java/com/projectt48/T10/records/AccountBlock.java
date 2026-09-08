package com.projectt48.T10.records;

/**
 * An administrator's block on an account, as returned by
 * {@link com.projectt48.T10.api.Admin#getActiveBlock}.
 * <p>
 * {@code idRealm} is null for a block that spans every realm — a global block outranks a
 * realm-specific one when both exist, so a caller reading this cannot assume the realm it asked
 * about is the realm that answered.
 * <p>
 * {@code idUserOrderBlock} is the administrator who ordered it, kept so the decision stays
 * attributable after the fact.
 * <p>
 * Lives here rather than nested in UserBlockService because it appears in a public signature: a
 * type a host receives has to sit in an exported package, or it cannot be named from the module
 * path.
 */
public record AccountBlock(String idRealm, String idUserOrderBlock, long timestampStart, long timestampEnd) {

    /** A block with no end date — {@code timestampEnd} is -1, never a date in the far future. */
    public boolean isPermanent() {
        return timestampEnd == -1;
    }
}
