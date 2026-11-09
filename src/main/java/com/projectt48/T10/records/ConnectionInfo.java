package com.projectt48.T10.records;

import jakarta.annotation.Nullable;

/**
 * One connection of an account to a realm — a browser or device logged in there — as Mon compte
 * lists it (see api.Connections).
 *
 * @param connectionId what designates it to cut it
 * @param openedAt when it was opened, epoch milliseconds
 * @param lastActivityAt its last request to this realm, epoch milliseconds
 * @param browser "Firefox · Windows · fr-FR" (BrowserContext), the client's own description for a
 * connection through a channel, or null when nothing described it
 * @param current whether it is the session asking
 * @param channel how it reaches T10 when it is not a browser ("REST", ConnectionChannel), or null
 * @param renewableUntil until when its client may renew it by token (api.SessionRenewals), epoch
 * milliseconds — 0 when it cannot be renewed
 */
public record ConnectionInfo(String connectionId, long openedAt, long lastActivityAt, @Nullable String browser,
                             boolean current, @Nullable String channel, long renewableUntil) {

    /** A connection that cannot be renewed. */
    public ConnectionInfo(String connectionId, long openedAt, long lastActivityAt, @Nullable String browser,
                          boolean current, @Nullable String channel) {
        this(connectionId, openedAt, lastActivityAt, browser, current, channel, 0L);
    }

    /** Whether its client may renew it by token. */
    public boolean renewable() {
        return renewableUntil > 0L;
    }

    /**
     * Whether it is a renewal lineage no session holds now: its client renews it at its next call,
     * nothing is open meanwhile.
     */
    public boolean dormant() {
        return connectionId.startsWith(DORMANT_PREFIX);
    }

    /** What the connectionId of a dormant lineage starts with. */
    public static final String DORMANT_PREFIX = "renewal-";
}
