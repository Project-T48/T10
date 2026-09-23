package com.projectt48.T10.records;

/**
 * An administrator's block on an account, as returned by
 * {@link com.projectt48.T10.api.Admin#getActiveBlock}.
 */
public record AccountBlock(String idRealm, String idUserOrderBlock, long timestampStart, long timestampEnd) {

    /** A block with no end date — {@code timestampEnd} is -1, never a date in the far future. */
    public boolean isPermanent() {
        return timestampEnd == -1;
    }
}
