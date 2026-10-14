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
 */
public record ConnectionInfo(String connectionId, long openedAt, long lastActivityAt, @Nullable String browser,
                             boolean current, @Nullable String channel) {
}
