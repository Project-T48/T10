package com.projectt48.T10.service;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.db.ConnectionCutDataBase;
import com.projectt48.T10.db.DbManager;
import com.projectt48.T10.security.ConnectionRegistry;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.util.Collection;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Cuts every connection of an account to a realm — its password changed, or its holder locked it
 * (api.Connections#emergencyLock).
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
     * @param keep the session the cut spares
     * @param messageKey what the login page of a closed connection says
     * @return how many connections this server closed at once
     */
    public int cutAll(String idUser, String realmId, @Nullable HttpSession keep, String messageKey) {
        long now = System.currentTimeMillis();
        if (keep != null) {
            // Dated from the cut and done first, so that a request of the kept session landing
            // between the two steps is not closed by it.
            ConnectionRegistry.keepThrough(keep, realmId, now);
        }
        repository.setCutAt(realmId, idUser, now);
        changes.incrementAndGet();
        // What renews a connection is cut with it — the kept session's lineage aside — on every
        // server: the lineages are in the database.
        if (AppContext.isInitialized()) {
            AppContext.get().getSessionRenewalService().revokeAll(idUser, realmId, lineageOf(keep));
        }
        return ConnectionRegistry.closeAll(idUser, realmId, keep, messageKey);
    }

    /** Cuts every connection of these accounts to this realm: one transaction, whatever their number. */
    public void cutAccounts(Collection<String> idUsers, String realmId, String messageKey) {
        long now = System.currentTimeMillis();
        repository.setCutAt(realmId, idUsers, now);
        changes.incrementAndGet();
        if (AppContext.isInitialized()) {
            AppContext.get().getSessionRenewalService().revokeAccounts(idUsers, realmId);
        }
        ConnectionRegistry.closeAll(idUsers, realmId, messageKey);
    }

    private static @Nullable String lineageOf(@Nullable HttpSession session) {
        try {
            return session != null && session.getAttribute(SessionRenewalService.SESSION_ATTRIBUTE) instanceof String lineage
                    ? lineage : null;
        } catch (IllegalStateException invalidated) {
            return null;
        }
    }
}
