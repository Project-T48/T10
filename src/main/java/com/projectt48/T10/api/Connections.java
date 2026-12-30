package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.BlockDuration;
import com.projectt48.T10.exceptions.IdentityProofRefusedException;
import com.projectt48.T10.records.ConnectionInfo;
import com.projectt48.T10.security.ConnectionRegistry;
import com.projectt48.T10.service.SessionRenewalService;
import com.projectt48.logFacility.LogAPI;
import jakarta.annotation.Nullable;
import jakarta.servlet.http.HttpSession;

import java.util.ArrayList;
import java.util.List;

/**
 * The connections of an account to a realm, as its holder manages them (Mon compte → Connexions):
 * list them, cut one, or lock the account in an emergency.
 */
public final class Connections {

    /** What the login page of a connection its holder cut says. */
    public static final String CLOSED_BY_HOLDER = "T10ConnectionClosedByHolder";
    /** What the login page of a connection closed by an emergency lock says. */
    public static final String CLOSED_BY_EMERGENCY_LOCK = "T10ConnectionClosedEmergency";

    private Connections() {
        // utility class
    }

    /**
     * The connections to this realm of the account this session holds, on this server — its own
     * first.
     *
     * @throws IllegalArgumentException the session is not logged into this realm
     */
    public static List<ConnectionInfo> list(String realmId, HttpSession session) {
        return list(ApiSupport.requireOwnAccount(realmId, session, "Listing connections"), realmId, session);
    }

    /** The connections of this account to this realm, for code acting on its own authority. */
    public static List<ConnectionInfo> listFor(String realmId, String idUser) {
        return list(idUser, realmId, null);
    }

    private static List<ConnectionInfo> list(String idUser, String realmId, @Nullable HttpSession current) {
        List<ConnectionInfo> connections = new ArrayList<>(ConnectionRegistry.of(idUser, realmId, current));
        connections.addAll(dormant(idUser, realmId));
        return connections;
    }

    /**
     * The renewal lineages of this account no session holds now (api.SessionRenewals): a client
     * without a browser that renews at its next call — a connection all the same, cut the same way.
     */
    private static List<ConnectionInfo> dormant(String idUser, String realmId) {
        SessionRenewalService renewals = AppContext.get().getSessionRenewalService();
        return renewals.live(idUser, realmId).stream()
                // Spent and held by no session (a renewal left at its arrival): it renews nothing.
                .filter(row -> row.secretHash() != null && !ConnectionRegistry.holdsLineage(row.publicId()))
                .map(row -> new ConnectionInfo(ConnectionInfo.DORMANT_PREFIX + row.publicId(), row.originAt(),
                        row.lastUsedAt(), row.client(), false, "REST", renewals.renewableUntil(row)))
                .toList();
    }

    /**
     * Cuts one connection of the account this session holds — one rescue key, spent only when the
     * connection is still there to cut.
     *
     * @return false when it no longer exists: closed meanwhile, or never this account's
     * @throws IdentityProofRefusedException the rescue key is wrong or already used
     * @throws IllegalArgumentException the session is not logged into this realm
     */
    public static boolean close(String realmId, String connectionId, String rescueKey, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Closing a connection");
        if (list(realmId, session).stream()
                .noneMatch(connection -> connection.connectionId().equals(connectionId))) {
            return false;
        }
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Closing a connection");
        if (connectionId.startsWith(ConnectionInfo.DORMANT_PREFIX)) {
            String lineage = connectionId.substring(ConnectionInfo.DORMANT_PREFIX.length());
            LogAPI.warnFor("T10", "Connections", "[T10] Renewal lineage " + lineage + " revoked by " + idUser + " on "
                    + realmId + ".");
            return AppContext.get().getSessionRenewalService().revoke(lineage);
        }
        return ConnectionRegistry.close(idUser, realmId, connectionId, CLOSED_BY_HOLDER);
    }

    /**
     * The emergency lock: blocks the account this session holds on this realm for the duration its
     * developer chose ({@link #emergencyLockDuration}), then cuts every one of its connections —
     * this session's too.
     *
     * @throws IdentityProofRefusedException the rescue key is wrong or already used
     * @throws IllegalArgumentException the session is not logged into this realm
     */
    public static void emergencyLock(String realmId, String rescueKey, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Emergency lock");
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Emergency lock");
        BlockDuration duration = emergencyLockDuration(realmId);
        // The block first: a request racing the cut finds the account blocked, whichever server it
        // reaches.
        AppContext.get().getUserBlockService().setBlock(idUser, realmId, idUser, duration.getMillis());
        int closed = AppContext.get().getConnectionCutService().cutAll(idUser, realmId, null, CLOSED_BY_EMERGENCY_LOCK);
        LogAPI.warnFor("T10", "Connections", "[T10] Emergency lock set by " + idUser + " on " + realmId + " ("
                + duration.name() + "): " + closed + " connection(s) closed on this server.");
    }

    /** How long this realm's emergency lock blocks an account — RealmSettingsSupport#emergencyLock. */
    public static BlockDuration emergencyLockDuration(String realmId) {
        return AppContext.get().getConfig(realmId).getEmergencyLock();
    }

    /**
     * Whether this block is an emergency lock — set by the account's own holder rather than by an
     * administrator.
     */
    public static boolean isEmergencyLock(String idUser, com.projectt48.T10.records.AccountBlock block) {
        return block != null && idUser != null && idUser.equals(block.idUserOrderBlock());
    }
}
