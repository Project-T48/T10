package com.projectt48.T10.service;

import com.projectt48.T10.db.ConnectionCutDataBase;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.security.ConnectionRegistry;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Cuts every connection of an account to a realm — its password changed, or its holder locked it
 * (api.Connections#emergencyLock).
 * <ul>
 *   <li>The cut is dated in the database (confUserRealm.connectionsCutAt): each session opened
 *   before it is closed at its next request (SessionRules) — on any server, after a restart
 *   too.</li>
 *   <li>The connections this server lists (ConnectionRegistry) are closed at once, their tabs
 *   reloaded on their login page.</li>
 * </ul>
 */
public class ConnectionCutService {

    private final ConnectionCutDataBase repository;
    private final AtomicLong changes = new AtomicLong();

    public ConnectionCutService(DbManager accounts) {
        this.repository = new ConnectionCutDataBase(accounts);
    }

    /**
     * Moves at each cut: the sessions' cached answer (SessionRules) is read again at their next
     * request, not a minute later.
     */
    public long changeCount() {
        return changes.get();
    }

    /** The last cut of this account's connections to this realm — 0 when there never was one. */
    public long cutAt(String idUser, String realmId) {
        return repository.cutAt(realmId, idUser);
    }

    /**
     * Cuts every connection of this account to this realm but {@code keep}'s.
     *
     * @param keep the session the cut spares — the one changing its password — or null
     * @param messageKey what the login page of a closed connection says
     * @return how many connections this server closed at once; the others close at their next
     * request
     */
    public int cutAll(String idUser, String realmId, @Nullable HttpSession keep, String messageKey) {
        long now = System.currentTimeMillis();
        if (keep != null) {
            // Dated from the cut — closed is what opened strictly before it — and done first: a request
            // of the kept session landing between the two steps must not meet a cut it is not spared.
            ConnectionRegistry.keepThrough(keep, realmId, now);
        }
        repository.setCutAt(realmId, idUser, now);
        changes.incrementAndGet();
        return ConnectionRegistry.closeAll(idUser, realmId, keep, messageKey);
    }
}
