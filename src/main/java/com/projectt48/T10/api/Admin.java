package com.projectt48.T10.api;

import com.projectt48.T10.context.AppContext;
import com.projectt48.T10.enums.Role;
import com.projectt48.T10.functions.AdminAccountBootstrap;
import com.projectt48.T10.functions.VaadinSessionBridge;
import com.projectt48.T10.records.AccountBlock;
import com.projectt48.T10.records.AccountRequest;
import com.projectt48.T10.records.UserSearchResult;
import com.projectt48.T10.security.KillSwitch;
import com.projectt48.logFacility.LogAPI;
import com.vaadin.flow.server.VaadinSession;
import jakarta.servlet.http.HttpSession;

import java.util.*;

// =====================================================================
public final class Admin {
    private Admin() {
        // groupe statique, non instanciable
    }

    public static void setBootstrapAdminEnabled(boolean enabled) {
        AdminAccountBootstrap.setEnabled(enabled);
    }


    public static boolean isBootstrapAdminEnabled() {
        return AdminAccountBootstrap.isEnabled();
    }


    public static Optional<String> registerAdminAccount(String realmId, String email, String username, String rawPassword) {
        if (KillSwitch.isEngaged()) {
            LogAPI.warn("Admin", "[T10] Bootstrap admin refusé sur " + realmId
                    + " : installation désactivée par l'exploitant (-D" + KillSwitch.PROPERTY + ").");
            return Optional.empty();
        }
        String idUser = AppContext.get().getUserService()
                .registerNewAccount(realmId, email, username, rawPassword, null, Role.ADMIN);
        ApiSupport.fireUserRegistered(realmId, ApiSupport.buildPublicUserInfo(realmId, idUser));
        Set<Role> after = AppContext.get().getRoleService().getRoles(realmId, idUser);
        ApiSupport.fireRoleChanged(realmId, idUser, EnumSet.noneOf(Role.class), after);
        return Optional.of(idUser);
    }


    public static List<UserSearchResult> searchUsers(String realmId, String adminIdUser, String query, int limit) {
        return AppContext.get().getUserService().searchUsers(adminIdUser, realmId, query, limit);
    }


    public static int countUsers(String realmId) {
        return AppContext.get().getUserService().countUsers(realmId);
    }

    public static Optional<AccountBlock> getActiveBlock(String realmId, String idUser) {
        return AppContext.get().getUserBlockService().getActiveBlock(idUser, realmId);
    }

    public static void blockAccount(String realmId, String idUser, String orderedBy, long durationMillis) {
        AppContext.get().getUserBlockService().setBlock(idUser, realmId, orderedBy, durationMillis);
    }


    public static void unblockAccount(String realmId, String idUser) {
        AppContext.get().getUserBlockService().clearBlock(idUser, realmId);
    }

    public static void blockAccount(String realmId, String idUser, String orderedBy, long durationMillis,
                                    HttpSession session) {
        requireBlockingRight(realmId, idUser, session);
        blockAccount(realmId, idUser, orderedBy, durationMillis);
    }

    public static void unblockAccount(String realmId, String idUser, HttpSession session) {
        requireBlockingRight(realmId, idUser, session);
        unblockAccount(realmId, idUser);
    }


    public static boolean canBlockGlobally(String idUser, HttpSession session) {
        if (idUser == null || idUser.isBlank()) {
            return false;
        }
        List<String> linked = AppContext.get().getUserService().realmIds(idUser);
        return !linked.isEmpty() && new HashSet<>(Roles.authenticatedRealmsWithRole(session, Role.ADMIN)).containsAll(linked);
    }


    private static void requireBlockingRight(String realmId, String idUser, HttpSession session) {
        boolean allowed = (realmId == null)
                ? canBlockGlobally(idUser, session)
                : Roles.authenticatedRealmsWithRole(session, Role.ADMIN).contains(realmId);
        if (!allowed) {
            LogAPI.warn("Admin", "[T10] Blocage refusé pour l'idUser [" + idUser + "] — portée "
                    + (realmId == null ? "globale" : realmId) + " : rôle ADMIN manquant.");
            throw new IllegalArgumentException(realmId == null
                    ? "[T10] Bloquer un compte sur tous les realms exige le rôle ADMIN sur chacun de ses realms."
                    : "[T10] Bloquer un compte sur ce realm exige d'y être ADMIN.");
        }
    }


    /**
     * The registrations waiting on this realm, oldest first — for an administrator of that realm.
     * <p>
     * A request waits because the realm confirms every registration
     * ({@code AppConfig#withAccountVerification}) or because the address is already somebody's on
     * another realm. An administrator settles the first kind. The second is <b>not</b> theirs to
     * settle for somebody else: see {@link #validateAccountRequest}.
     */
    public static List<AccountRequest> listAccountRequests(String realmId, HttpSession session) {
        requireRealmAdmin(realmId, session, "consulter les demandes de création de compte");
        return Accounts.listAccountRequests(realmId);
    }

    /**
     * Validates a registration waiting on this realm: the account is created, and the identity it
     * belongs to is returned.
     * <p>
     * Refused for a request on an address that already belongs to an identity elsewhere — being
     * administrator of a realm does not make somebody entitled to decide that an address is that
     * person's. Those are approved by their owner (Accounts#approveAccountRequest) and by nobody
     * else.
     *
     * @throws IllegalArgumentException the session is not ADMIN here, no such request, or one whose
     *                                  address belongs to an identity of another realm
     */
    public static Optional<String> validateAccountRequest(String realmId, String email, String idRequest,
                                                          HttpSession session) {
        requireRealmAdmin(realmId, session, "valider une demande de création de compte");
        requireRequestOnRealm(realmId, email, idRequest);
        if (AppContext.get().getUserService().idUserByEmail(email).isPresent()) {
            LogAPI.warn("Admin", "[T10] Validation administrative refusée pour la demande " + idRequest
                    + " sur " + realmId + " : l'adresse appartient déjà à une identité, seul son propriétaire peut valider.");
            throw new IllegalArgumentException("[T10] Cette adresse appartient déjà à un compte : "
                    + "seule la personne qui le détient peut valider cette demande.");
        }
        return Accounts.validateAccountRequest(realmId, email, idRequest);
    }

    /** Refuses a registration waiting on this realm — see {@link #validateAccountRequest}. */
    public static void rejectAccountRequest(String realmId, String email, String idRequest, HttpSession session) {
        requireRealmAdmin(realmId, session, "refuser une demande de création de compte");
        requireRequestOnRealm(realmId, email, idRequest);
        Accounts.rejectAccountRequest(idRequest, email);
    }

    /**
     * The request, provided it was filed on <b>this</b> realm — the one this session is administrator
     * of, and the only one it is administrator of.
     * <p>
     * Without this, the realm named by the caller would decide who may act and the request would
     * decide what is acted on, which are two different realms as soon as they disagree: an
     * administrator of one realm would settle a registration filed on another, and the callback
     * would be fired on a realm the new account is not on.
     */
    private static void requireRequestOnRealm(String realmId, String email, String idRequest) {
        AccountRequest request = Accounts.getAccountRequest(email, idRequest)
                .orElseThrow(() -> new IllegalArgumentException("[T10] Demande de création de compte introuvable."));
        if (!request.realmId().equals(realmId)) {
            LogAPI.warn("Admin", "[T10] Action refusée sur " + realmId + " : la demande " + idRequest
                    + " a été déposée sur " + request.realmId() + ".");
            throw new IllegalArgumentException("[T10] Cette demande n'a pas été déposée sur ce realm.");
        }
    }

    private static void requireRealmAdmin(String realmId, HttpSession session, String action) {
        if (!Roles.authenticatedRealmsWithRole(session, Role.ADMIN).contains(realmId)) {
            LogAPI.warn("Admin", "[T10] Action refusée sur " + realmId + " (" + action + ") : rôle ADMIN manquant.");
            throw new IllegalArgumentException("[T10] " + action + " exige le rôle ADMIN sur ce realm.");
        }
    }


    /** VaadinSession overload of {@link #listAccountRequests(String, HttpSession)}. */
    public static List<AccountRequest> listAccountRequests(String realmId, VaadinSession session) {
        return listAccountRequests(realmId, VaadinSessionBridge.toHttpSession(session));
    }


    /** VaadinSession overload of {@link #validateAccountRequest(String, String, String, HttpSession)}. */
    public static Optional<String> validateAccountRequest(String realmId, String email, String idRequest,
                                                          VaadinSession session) {
        return validateAccountRequest(realmId, email, idRequest, VaadinSessionBridge.toHttpSession(session));
    }


    /** VaadinSession overload of {@link #rejectAccountRequest(String, String, String, HttpSession)}. */
    public static void rejectAccountRequest(String realmId, String email, String idRequest, VaadinSession session) {
        rejectAccountRequest(realmId, email, idRequest, VaadinSessionBridge.toHttpSession(session));
    }


    /** VaadinSession overload of {@link #blockAccount(String, String, String, long, HttpSession)}. */
    public static void blockAccount(String realmId, String idUser, String orderedBy, long durationMillis,
                                    VaadinSession session) {
        blockAccount(realmId, idUser, orderedBy, durationMillis, VaadinSessionBridge.toHttpSession(session));
    }


    /** VaadinSession overload of {@link #unblockAccount(String, String, HttpSession)}. */
    public static void unblockAccount(String realmId, String idUser, VaadinSession session) {
        unblockAccount(realmId, idUser, VaadinSessionBridge.toHttpSession(session));
    }


    /** VaadinSession overload of {@link #canBlockGlobally(String, HttpSession)}. */
    public static boolean canBlockGlobally(String idUser, VaadinSession session) {
        return canBlockGlobally(idUser, VaadinSessionBridge.toHttpSession(session));
    }


    public static void updateRoles(String realmId, String idUser, Set<Role> roles, HttpSession session) {
        Set<Role> requested = (roles != null) ? new LinkedHashSet<>(roles) : new LinkedHashSet<>();
        Set<Role> current = Roles.getRoles(realmId, idUser);

        boolean actorIsDev = canGrantDevRole(realmId, session);
        boolean targetIsDev = current.contains(Role.DEV);

        if (!actorIsDev) {
            if (requested.contains(Role.DEV) && !targetIsDev) {
                throw new IllegalArgumentException("[T10] Seul un compte DEV de ce realm peut y accorder le rôle DEV.");
            }
            if (targetIsDev) {
                requested.add(Role.DEV);
            } else {
                requested.remove(Role.DEV);
            }
        }

        Roles.setRoles(realmId, idUser, requested);
    }

    public static boolean canGrantDevRole(String realmId, HttpSession session) {
        return realmId != null && Roles.authenticatedRealmsWithRole(session, Role.DEV).contains(realmId);
    }


    /** VaadinSession overload of {@link #updateRoles(String, String, Set, HttpSession)}. */
    public static void updateRoles(String realmId, String idUser, Set<Role> roles, VaadinSession session) {
        updateRoles(realmId, idUser, roles, VaadinSessionBridge.toHttpSession(session));
    }


    /** VaadinSession overload of {@link #canGrantDevRole(String, HttpSession)}. */
    public static boolean canGrantDevRole(String realmId, VaadinSession session) {
        return canGrantDevRole(realmId, VaadinSessionBridge.toHttpSession(session));
    }
}
