package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.BlockDuration;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.interfaces.IdentityProofRefusedException;
import com.projectt48.T10.records.ConnectionInfo;
import com.projectt48.T10.security.ConnectionRegistry;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.List;

/**
 * The connections of an account to a realm, as its holder manages them (Mon compte → Connexions):
 * list them, cut one, or lock the account in an emergency.
 * <p>
 * Each cut costs a rescue key: a stolen session has none, so it can neither throw the holder out
 * nor lock the account.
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
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Liste des connexions");
        return ConnectionRegistry.of(idUser, realmId, session);
    }

    /** VaadinSession overload of {@link #list(String, HttpSession)}. */
    public static List<ConnectionInfo> list(String realmId, VaadinSession session) {
        return list(realmId, VaadinSessionBridge.toHttpSession(session));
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
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Coupure d'une connexion");
        if (ConnectionRegistry.of(idUser, realmId, session).stream()
                .noneMatch(connection -> connection.connectionId().equals(connectionId))) {
            return false;
        }
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Coupure d'une connexion");
        return ConnectionRegistry.close(idUser, realmId, connectionId, CLOSED_BY_HOLDER);
    }

    /** VaadinSession overload of {@link #close(String, String, String, HttpSession)}. */
    public static boolean close(String realmId, String connectionId, String rescueKey, VaadinSession session) {
        return close(realmId, connectionId, rescueKey, VaadinSessionBridge.toHttpSession(session));
    }

    /**
     * The emergency lock: blocks the account this session holds on this realm for the duration its
     * developer chose ({@link #emergencyLockDuration}), then cuts every one of its connections —
     * this session's too. Its holder cannot lift it: an administrator of the realm can, or the
     * duration ends it. One rescue key.
     *
     * @throws IdentityProofRefusedException the rescue key is wrong or already used
     * @throws IllegalArgumentException the session is not logged into this realm
     */
    public static void emergencyLock(String realmId, String rescueKey, HttpSession session) {
        String idUser = ApiSupport.requireOwnAccount(realmId, session, "Verrou d'urgence");
        ApiSupport.requireRescueKey(realmId, session, rescueKey, "Verrou d'urgence");
        BlockDuration duration = emergencyLockDuration(realmId);
        // The block first: a request racing the cut finds the account blocked, whichever server it
        // reaches.
        AppContext.get().getUserBlockService().setBlock(idUser, realmId, idUser, duration.getMillis());
        int closed = AppContext.get().getConnectionCutService().cutAll(idUser, realmId, null, CLOSED_BY_EMERGENCY_LOCK);
        LogAPI.warn("Connections", "[T10] Verrou d'urgence posé par " + idUser + " sur " + realmId + " ("
                + duration.name() + ") : " + closed + " connexion(s) fermée(s) sur ce serveur.");
    }

    /** VaadinSession overload of {@link #emergencyLock(String, String, HttpSession)}. */
    public static void emergencyLock(String realmId, String rescueKey, VaadinSession session) {
        emergencyLock(realmId, rescueKey, VaadinSessionBridge.toHttpSession(session));
    }

    /** How long this realm's emergency lock blocks an account — AppConfig#withEmergencyLock. */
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
