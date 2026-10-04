package com.projectt48.T10.records;

import jakarta.annotation.Nullable;

/**
 * One connection of an account to a realm — a browser or device logged in there — as Mon compte
 * lists it (see api.Connections).
 *
 * @param connectionId what designates it to cut it; nothing else
 * @param openedAt when it was opened, epoch milliseconds — 0 when that is not known (a session
 * from before connections were listed)
 * @param lastActivityAt its last request to this realm, epoch milliseconds — 0 when none recorded
 * @param browser "Firefox · Windows · fr-FR" (BrowserContext), or null when the login came
 * without a browser
 * @param current whether it is the session asking
 */
public record ConnectionInfo(String connectionId, long openedAt, long lastActivityAt, @Nullable String browser,
                             boolean current) {
}
